package app.island

import android.content.Context
import android.content.SharedPreferences

/** All settings. Sizes are in dp, [hold] in milliseconds. */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.getSharedPreferences("island", Context.MODE_PRIVATE)

    // 16.5% of the screen width fits between the notification icons and the status
    // icons of a busy OnePlus 15 status bar. An iPhone's pill is about 126 dp.
    private val defaultWidth =
        (context.resources.configuration.run { minOf(screenWidthDp, screenHeightDp) } * 0.165f).toInt().toFloat()

    val enabled get() = sp.getBoolean(ENABLED, false)
    val hideLive get() = sp.getBoolean(HIDE_LIVE, true)
    val hideFullscreen get() = sp.getBoolean(HIDE_FULLSCREEN, true)
    val hideLandscape get() = sp.getBoolean(HIDE_LANDSCAPE, true)

    val width get() = sp.getFloat(WIDTH, defaultWidth)
    val height get() = sp.getFloat(HEIGHT, 30f)
    val offset get() = sp.getFloat(OFFSET, 0f)
    val radius get() = sp.getFloat(RADIUS, 25f)
    val hold get() = sp.getFloat(HOLD, 600f)

    fun setEnabled(on: Boolean) = sp.edit().putBoolean(ENABLED, on).apply()

    companion object {
        const val ENABLED = "enabled"
        const val HIDE_LIVE = "hideLive"
        const val HIDE_FULLSCREEN = "hideFullscreen"
        const val HIDE_LANDSCAPE = "hideLandscape"
        const val WIDTH = "width"
        const val HEIGHT = "height"
        const val OFFSET = "offset"
        const val RADIUS = "radius"
        const val HOLD = "hold"
    }
}

/** In-process signals for the overlay. Main thread only. */
object Signals {
    var onChange: (() -> Unit)? = null

    /** A live activity is probably using the camera area. */
    var live = false
        set(value) { if (field != value) { field = value; onChange?.invoke() } }

    /** The settings screen is open, so show the pill even during a live activity. */
    var preview = false
        set(value) { if (field != value) { field = value; onChange?.invoke() } }
}
