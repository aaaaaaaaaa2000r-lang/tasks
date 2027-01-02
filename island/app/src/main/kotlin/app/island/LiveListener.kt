package app.island

import android.app.Notification
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Works out whether a live activity is likely showing. Notification content is never read or stored. */
class LiveListener : NotificationListenerService() {

    private class Media(val token: MediaSession.Token, val controller: MediaController, val callback: MediaController.Callback)

    private val live = HashSet<String>()
    private val media = HashMap<String, Media>()

    override fun onListenerConnected() {
        // The system rebinds this service by itself, so it doubles as a way back
        // after ColorOS has killed the app.
        IslandService.sync(this)
        clear()
        activeNotifications?.forEach(::track)
        publish()
    }

    override fun onListenerDisconnected() {
        clear()
        publish()
    }

    override fun onDestroy() {
        clear()
        publish()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        track(sbn)
        publish()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        live -= sbn.key
        media.remove(sbn.key)?.release()
        publish()
    }

    private fun track(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        @Suppress("DEPRECATION") // the typed version needs Android 13
        val token = n.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
        if (token != media[sbn.key]?.token) {
            media.remove(sbn.key)?.release()
            if (token != null) media[sbn.key] = watch(token)
        }
        if (token == null && isLive(sbn)) live += sbn.key else live -= sbn.key
    }

    private fun isLive(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        if (Build.VERSION.SDK_INT >= 36 && n.flags and Notification.FLAG_PROMOTED_ONGOING != 0) return true
        if (!sbn.isOngoing) return false
        return n.category in LIVE_CATEGORIES ||
            n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) ||
            LIVE_PACKAGES.containsMatchIn(sbn.packageName)
    }

    /** A paused player often keeps its notification, so follow the playback state itself. */
    private fun watch(token: MediaSession.Token): Media {
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
            override fun onSessionDestroyed() = publish()
        }
        val controller = MediaController(this, token)
        controller.registerCallback(callback)
        return Media(token, controller, callback)
    }

    private fun Media.release() = controller.unregisterCallback(callback)

    private fun clear() {
        live.clear()
        media.values.forEach { it.release() }
        media.clear()
    }

    private fun publish() {
        Signals.live = live.isNotEmpty() || media.values.any { it.controller.playbackState?.isActive == true }
    }

    private companion object {
        val LIVE_CATEGORIES = setOf(
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_STOPWATCH,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_WORKOUT,
        )

        // Clock and recorder apps often set no category at all.
        val LIVE_PACKAGES = Regex("clock|recorder|screenrecord")
    }
}
