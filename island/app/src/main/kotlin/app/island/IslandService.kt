package app.island

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import kotlin.math.roundToInt

/** Owns the pill window. Everything here runs in response to an event; nothing polls. */
class IslandService : Service() {

    /** SOFT waits for the system capsule to grow over the pill, then fades. */
    private enum class Mode { SHOWN, HIDDEN_SOFT, HIDDEN_NOW }

    private val handler = Handler(Looper.getMainLooper())
    private val applyTask = Runnable { apply() }
    private val fadeOutTask = Runnable { fadeOut(FADE_MS) }

    private lateinit var prefs: Prefs
    private lateinit var display: Display
    private lateinit var wm: WindowManager
    private lateinit var params: LayoutParams
    private var window: FrameLayout? = null
    private lateinit var pill: View
    private val shape = GradientDrawable().apply { setColor(Color.BLACK) }

    private var mode: Mode? = null
    private var fullscreen = false
    private var screenOn = true

    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> schedule() }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action == Intent.ACTION_SCREEN_ON
            if (screenOn) window?.requestApplyInsets()
            schedule()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        if (!Settings.canDrawOverlays(this)) return stopSelf()

        prefs = Prefs(this)
        display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val windowContext = createWindowContext(display, LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        wm = windowContext.getSystemService(WindowManager::class.java)
        params = LayoutParams(
            0, 0, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or
                LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            fitInsetsTypes = 0
            title = "Island"
        }
        pill = View(windowContext).apply { background = shape; alpha = 0f }
        val root = FrameLayout(windowContext).apply {
            addView(pill)
            // The window stays attached while hidden, so this still reports when
            // an app enters or leaves fullscreen.
            setOnApplyWindowInsetsListener { _, insets ->
                fullscreen = !insets.isVisible(WindowInsets.Type.statusBars())
                schedule()
                insets
            }
            // No part of the window takes touches, with or without FLAG_NOT_TOUCHABLE.
            if (Build.VERSION.SDK_INT >= 33) addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.rootSurfaceControl?.setTouchableRegion(Region())
                }
                override fun onViewDetachedFromWindow(v: View) {}
            })
        }
        place()
        try {
            wm.addView(root, params)
        } catch (e: RuntimeException) { // permission revoked in the meantime
            Log.w(TAG, "Cannot add overlay", e)
            return stopSelf()
        }
        window = root

        prefs.sp.registerOnSharedPreferenceChangeListener(prefsListener)
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        Signals.onChange = ::schedule
        schedule()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        return if (window == null) START_NOT_STICKY else START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        schedule()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        window?.let {
            Signals.onChange = null
            prefs.sp.unregisterOnSharedPreferenceChangeListener(prefsListener)
            unregisterReceiver(screenReceiver)
            wm.removeViewImmediate(it)
        }
        window = null
        super.onDestroy()
    }

    private fun schedule() {
        handler.removeCallbacks(applyTask)
        handler.post(applyTask)
    }

    private fun apply() {
        if (window == null) return
        val next = when {
            !screenOn -> Mode.HIDDEN_NOW
            fullscreen && prefs.hideFullscreen -> Mode.HIDDEN_NOW
            isLandscape() && prefs.hideLandscape -> Mode.HIDDEN_NOW
            Signals.live && prefs.hideLive && !Signals.preview -> Mode.HIDDEN_SOFT
            else -> Mode.SHOWN
        }
        val changed = next != mode
        mode = next
        if (next == Mode.SHOWN) place()
        if (!changed) return

        handler.removeCallbacks(fadeOutTask)
        when (next) {
            Mode.SHOWN -> pill.animate().alpha(1f).setDuration(FADE_MS).withEndAction(null)
            Mode.HIDDEN_SOFT -> handler.postDelayed(fadeOutTask, prefs.hold.toLong())
            Mode.HIDDEN_NOW -> {
                passTouches(maxTouchOpacity)
                update()
                fadeOut(FAST_FADE_MS)
            }
        }
    }

    private fun fadeOut(duration: Long) {
        pill.animate().alpha(0f).setDuration(duration).withEndAction {
            // A fully transparent window is ignored by the untrusted-touch check.
            passTouches(0f)
            update()
        }
    }

    /** Sizes the window to exactly the pill and centres it on the camera. */
    private fun place() {
        val dp = resources.displayMetrics.density
        val landscape = isLandscape()
        val camera = cameraCenter()
        val statusBar = wm.maximumWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top

        val long = (prefs.width * dp).roundToInt()
        var short = (prefs.height * dp).roundToInt()
        val offset = (prefs.offset * dp).roundToInt()
        if (landscape) {
            // The pill keeps its physical position, so it stands upright.
            val inward = if (display.rotation == Surface.ROTATION_90) offset else -offset
            params.width = short
            params.height = long
            params.x = camera.first + inward - short / 2
            params.y = camera.second - long / 2
        } else {
            // Staying inside the status bar keeps touches safe, see opacity().
            if (statusBar > 0) short = short.coerceAtMost(statusBar)
            params.width = long
            params.height = short
            params.x = camera.first - long / 2
            params.y = camera.second + offset - short / 2
            if (statusBar > 0) params.y = params.y.coerceIn(0, statusBar - short)
        }
        shape.cornerRadius = (prefs.radius * dp).coerceAtMost(short / 2f)
        if (statusBar > 0 && !landscape && !fullscreen) solid() else passTouches(maxTouchOpacity)
        update()
    }

    // Android 12+ drops a touch that passes through another app's overlay if that
    // overlay is more than 80% opaque, and it caps FLAG_NOT_TOUCHABLE overlays at
    // 80%, which looks grey on a light screen. Hence two states:

    /**
     * Real black, for under a visible status bar only. The bar's window is above
     * the pill and takes every touch there, so none ever passes through the pill.
     */
    private fun solid() {
        params.alpha = 1f
        params.flags = params.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv()
    }

    /** For anywhere an app could be underneath: within the limit, so taps go through. */
    private fun passTouches(alpha: Float) {
        params.alpha = alpha
        params.flags = params.flags or LayoutParams.FLAG_NOT_TOUCHABLE
    }

    private val maxTouchOpacity
        get() = getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch

    private fun update() {
        window?.let { wm.updateViewLayout(it, params) }
    }

    private fun isLandscape() =
        display.rotation == Surface.ROTATION_90 || display.rotation == Surface.ROTATION_270

    private fun cameraCenter(): Pair<Int, Int> {
        val bounds = wm.maximumWindowMetrics.bounds
        val r: Rect = display.cutout?.boundingRects?.firstOrNull { !it.isEmpty }
            ?: return bounds.centerX() to (15 * resources.displayMetrics.density).roundToInt()
        // Some phones report the area from the screen edge to the far side of the
        // hole. The hole is round, so its radius is half the shorter side.
        val radius = minOf(r.width(), r.height()) / 2
        return when {
            r.top <= bounds.top -> r.centerX() to r.bottom - radius
            r.left <= bounds.left -> r.right - radius to r.centerY()
            r.right >= bounds.right -> r.left + radius to r.centerY()
            r.bottom >= bounds.bottom -> r.centerX() to r.top + radius
            else -> r.centerX() to r.centerY()
        }
    }

    private fun goForeground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_pill)
            .setContentTitle(getString(R.string.channel))
            .build()
        try {
            startForeground(1, notification)
        } catch (e: RuntimeException) {
            // A background restart may not be allowed to go foreground. The pill
            // still works; the next start tries again.
            Log.w(TAG, "Not foreground", e)
        }
    }

    companion object {
        private const val TAG = "Island"
        private const val CHANNEL = "service"
        private const val FADE_MS = 350L
        private const val FAST_FADE_MS = 120L

        /** Starts or stops the service to match the saved setting. */
        fun sync(context: Context) {
            val intent = Intent(context, IslandService::class.java)
            if (Prefs(context).enabled && Settings.canDrawOverlays(context)) {
                try {
                    context.startForegroundService(intent)
                } catch (e: IllegalStateException) { // background start refused
                    Log.w(TAG, "Cannot start", e)
                }
            } else {
                context.stopService(intent)
            }
        }
    }
}
