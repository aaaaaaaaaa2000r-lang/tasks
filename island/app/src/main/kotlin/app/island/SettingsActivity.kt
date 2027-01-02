package app.island

import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private val liveAlerts by lazy { resources.getBoolean(R.bool.live_alerts) }
    private val listener by lazy { ComponentName(this, LiveListener::class.java) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(R.layout.settings)
        findViewById<View>(R.id.content).setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        permission(R.id.perm_overlay, R.string.perm_overlay) {
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri())
        }
        permission(R.id.perm_listener, R.string.perm_listener) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString())
        }
        permission(R.id.perm_battery, R.string.perm_battery) {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri())
        }

        toggle(R.id.enabled, R.string.enabled, Prefs.ENABLED, prefs.enabled) { on ->
            if (on && !Settings.canDrawOverlays(this)) {
                open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri()))
            }
            IslandService.sync(this)
        }
        toggle(R.id.hide_live, R.string.hide_live, Prefs.HIDE_LIVE, prefs.hideLive)
        toggle(R.id.hide_fullscreen, R.string.hide_fullscreen, Prefs.HIDE_FULLSCREEN, prefs.hideFullscreen)
        toggle(R.id.hide_landscape, R.string.hide_landscape, Prefs.HIDE_LANDSCAPE, prefs.hideLandscape)

        slider(R.id.width, R.string.width, Prefs.WIDTH, prefs.width, 30f, 180f, 1f, R.string.dp)
        slider(R.id.height, R.string.height, Prefs.HEIGHT, prefs.height, 16f, 50f, 0.5f, R.string.dp)
        slider(R.id.offset, R.string.offset, Prefs.OFFSET, prefs.offset, -15f, 15f, 0.5f, R.string.dp)
        slider(R.id.radius, R.string.radius, Prefs.RADIUS, prefs.radius, 0f, 25f, 0.5f, R.string.dp)
        slider(R.id.hold, R.string.hold, Prefs.HOLD, prefs.hold, 0f, 2000f, 50f, R.string.ms)

        if (!liveAlerts) {
            for (id in intArrayOf(R.id.perm_listener, R.id.hide_live, R.id.hold)) {
                findViewById<View>(id).visibility = View.GONE
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Signals.preview = true
        IslandService.sync(this)
        findViewById<View>(R.id.enabled).findViewById<Switch>(R.id.toggle).isChecked = prefs.enabled
        val overlay = Settings.canDrawOverlays(this)
        val notifications = !liveAlerts || getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(listener)
        val battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        granted(R.id.perm_overlay, overlay)
        granted(R.id.perm_listener, notifications)
        granted(R.id.perm_battery, battery)
        findViewById<View>(R.id.setup).visibility =
            if (overlay && notifications && battery) View.GONE else View.VISIBLE
    }

    override fun onPause() {
        Signals.preview = false
        super.onPause()
    }

    private fun packageUri() = Uri.fromParts("package", packageName, null)

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: RuntimeException) { // screen missing or locked down on this ROM
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
        }
    }

    private fun permission(id: Int, label: Int, intent: () -> Intent) {
        val row = findViewById<View>(id)
        row.findViewById<TextView>(R.id.label).setText(label)
        row.setOnClickListener { open(intent()) }
    }

    private fun granted(id: Int, ok: Boolean) {
        findViewById<View>(id).findViewById<TextView>(R.id.value).apply {
            setText(if (ok) R.string.granted else R.string.grant)
            isActivated = !ok
        }
    }

    private fun toggle(id: Int, label: Int, key: String, value: Boolean, after: (Boolean) -> Unit = {}) {
        val row = findViewById<ViewGroup>(id)
        val switch = row.findViewById<Switch>(R.id.toggle)
        row.findViewById<TextView>(R.id.label).setText(label)
        // Rows share view ids, so each one is restored from the prefs instead.
        switch.isSaveEnabled = false
        switch.isChecked = value
        switch.contentDescription = getString(label)
        row.setOnClickListener {
            switch.toggle()
            prefs.sp.edit().putBoolean(key, switch.isChecked).apply()
            after(switch.isChecked)
        }
    }

    private fun slider(
        id: Int, label: Int, key: String, value: Float,
        min: Float, max: Float, step: Float, unit: Int,
    ) {
        val row = findViewById<View>(id)
        val text = row.findViewById<TextView>(R.id.value)
        fun show(v: Float) {
            text.text = getString(unit, if (v % 1f == 0f) v.toInt().toString() else v.toString())
        }
        row.findViewById<TextView>(R.id.label).setText(label)
        show(value)
        row.findViewById<SeekBar>(R.id.seek).apply {
            isSaveEnabled = false
            contentDescription = getString(label)
            this.max = ((max - min) / step).roundToInt()
            progress = ((value - min) / step).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = min + p * step
                    show(v)
                    prefs.sp.edit().putFloat(key, v).apply()
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
    }
}
