package org.homebeat.wear.nowplaying

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.homebeat.wear.R
import org.homebeat.wear.WearApp
import org.homebeat.wear.playback.NowPlayingUi
import org.homebeat.wear.ui.MainActivity

/**
 * Follows music playing on your other devices (phone, web, a speaker), without Play Services or the
 * Wear Data Layer: it keeps the Connect socket open and watches the shared playback state.
 *
 * - While something plays elsewhere it shows an ongoing activity: the Homebeat icon on the watch face
 *   (tap it to get back to now playing) and the song with cover, play/pause and skip in the notification.
 *   It also keeps the app on screen for longer instead of falling back to the watch face.
 * - With "Open when music starts" (Settings, on by default) it keeps running in the background, opens the
 *   app on Now Playing when music starts elsewhere, and starts again after a reboot. Off, it only runs while
 *   music plays elsewhere and stops 10 minutes after it stops.
 *
 * Music playing on the watch itself is the playback service's job (Media3 posts that ongoing activity).
 */
class FollowPlaybackService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val c by lazy { (application as WearApp).container }
    private var idleJob: Job? = null
    private var shown: Shown? = null
    private var art: Pair<String, Bitmap?>? = null
    private var holding = false

    /** What the notification shows, so it is only rebuilt when that changes. */
    private data class Shown(val title: String, val artist: String, val albumId: String, val device: String?, val playing: Boolean, val hasArt: Boolean)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        channels()
        // A restart from the background (e.g. START_STICKY after the process was killed) may not be allowed
        // to go foreground on Android 12+; then just stop until the app or the next boot starts it again.
        if (runCatching { goForeground(idleNotification()) }.onFailure { Log.w(TAG, "not allowed to run", it) }.isFailure) {
            stopSelf()
            return
        }
        c.connect.acquire(HOLDER)
        holding = true
        scope.launch { follow() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { c.settings.update { it.copy(autoOpen = false) }; stopSelf(); return START_NOT_STICKY }
            ACTION_PLAY_PAUSE -> c.player.playPause()
            ACTION_NEXT -> c.player.next()
            ACTION_PREV -> c.player.prev()
        }
        return START_STICKY
    }

    private suspend fun follow() {
        val startedAt = System.currentTimeMillis()
        var wasPlaying = false
        var stoppedAt = 0L
        combine(c.player.ui, c.settings.state, c.secureStore.config) { ui, p, cfg -> Triple(ui, p.autoOpen, cfg?.isPaired == true) }
            .distinctUntilChanged()
            .collect { (ui, autoOpen, paired) ->
                if (!paired) { stopSelf(); return@collect }
                val now = System.currentTimeMillis()
                val playing = ui.isRemote && ui.track != null && ui.playing
                // Music just started on another device. Not in the first seconds (the state that arrives with
                // the first connection, e.g. at boot, is not "starting"), and not after a quick pause.
                if (playing && !wasPlaying && now - startedAt > BASELINE_MS && now - stoppedAt > REOPEN_AFTER_PAUSE_MS) {
                    if (autoOpen && !MainActivity.visible) openApp()
                }
                if (!playing && wasPlaying) stoppedAt = now
                wasPlaying = playing
                // Paused elsewhere: keep showing the song (with play) for a while, then go quiet.
                if (playing) {
                    idleJob?.cancel(); idleJob = null
                    show(ui)
                } else {
                    if (ui.isRemote && ui.track != null && shown != null) show(ui) else hide()
                    whenIdle()
                }
            }
    }

    /** Nothing has played elsewhere for [IDLE_STOP_MS]: drop the song, and stop unless it should keep listening. */
    private fun whenIdle() {
        if (idleJob != null) return
        idleJob = scope.launch {
            delay(IDLE_STOP_MS)
            hide()
            idleJob = null
            if (!c.settings.current.autoOpen) stopSelf()
        }
    }

    private fun hide() {
        if (shown != null) { shown = null; notify(idleNotification()) }
    }

    // ---- notification / ongoing activity ----

    private suspend fun show(ui: NowPlayingUi) {
        val t = ui.track ?: return
        val bmp = cover(t.albumId)
        val next = Shown(t.title, t.artist, t.albumId, ui.remoteDevice?.name, ui.playing, bmp != null)
        if (next == shown) return
        shown = next
        notify(playingNotification(next, bmp))
    }

    private suspend fun cover(albumId: String): Bitmap? {
        if (albumId.isBlank()) return null
        art?.let { (id, b) -> if (id == albumId) return b }
        val bytes = NowPlayingRefresher(c).art(albumId, 256)
        val b = bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
        art = albumId to b
        return b
    }

    private fun playingNotification(s: Shown, cover: Bitmap?): Notification {
        val sub = listOfNotNull(s.artist.takeIf { it.isNotBlank() }, s.device?.let { "on $it" }).joinToString(" · ")
        val b = NotificationCompat.Builder(this, CHANNEL_PLAYING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(s.title)
            .setContentText(sub)
            .setLargeIcon(cover)
            .setContentIntent(openNowPlaying())
            .addAction(R.drawable.ic_prev, "Previous", action(ACTION_PREV, 11))
            .addAction(if (s.playing) R.drawable.ic_pause else R.drawable.ic_play, if (s.playing) "Pause" else "Play", action(ACTION_PLAY_PAUSE, 12))
            .addAction(R.drawable.ic_next, "Next", action(ACTION_NEXT, 13))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        // The watch-face icon and recents entry ("ongoing activity"); tapping it opens now playing.
        OngoingActivity.Builder(applicationContext, NOTIF_ID, b)
            .setStaticIcon(R.drawable.ic_music)
            .setTouchIntent(openNowPlaying())
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setStatus(Status.Builder().addTemplate(if (s.playing) "#t#" else "Paused · #t#").addPart("t", Status.TextPart(s.title)).build())
            .build()
            .apply(applicationContext)
        return b.build()
    }

    /** While nothing plays elsewhere: the quiet notification Android needs for a background service. */
    private fun idleNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_IDLE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Homebeat")
            .setContentText("Opens when music starts on your other devices")
            .setContentIntent(openNowPlaying())
            .addAction(0, "Turn off", PendingIntent.getService(this, 14, Intent(this, javaClass).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    /**
     * Bring the app up on Now Playing. Android doesn't let a background app start an activity, so this
     * goes through a full-screen notification (as alarms do): with the screen off it opens the app, with
     * the screen on it may only peek in. It is cancelled again after a few seconds.
     */
    private fun openApp() {
        val nm = getSystemService(NotificationManager::class.java)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) {
            Log.i(TAG, "full-screen intents not allowed; only the watch-face icon shows")
            return
        }
        val title = c.player.ui.value.track?.title.orEmpty()
        val n = NotificationCompat.Builder(this, CHANNEL_OPEN)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title.ifBlank { "Now playing" })
            .setContentText(c.player.ui.value.remoteDevice?.name?.let { "Playing on $it" })
            .setContentIntent(openNowPlaying())
            .setFullScreenIntent(openNowPlaying(), true)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .build()
        nm.notify(OPEN_NOTIF_ID, n)
        scope.launch { delay(8_000); nm.cancel(OPEN_NOTIF_ID) }
    }

    private fun openNowPlaying() = PendingIntent.getActivity(
        this, 10, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_NOW_PLAYING)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(a: String, code: Int) =
        PendingIntent.getService(this, code, Intent(this, javaClass).setAction(a), PendingIntent.FLAG_IMMUTABLE)

    private fun channels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_IDLE, "Waiting for music", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_PLAYING, "Playing on another device", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_OPEN, "Open when music starts", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    private fun goForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            ServiceCompat.startForeground(this, NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun notify(n: Notification) {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        if (holding) c.connect.release(HOLDER)
        running = false
        super.onDestroy()
    }

    /** Starts it again after a reboot or an app update, when "Open when music starts" is on. */
    class BootReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            val c = (context.applicationContext as WearApp).container
            if (c.settings.current.autoOpen && c.secureStore.config.value?.isPaired == true) start(context)
        }
    }

    companion object {
        private const val TAG = "FollowPlayback"
        private const val HOLDER = "follow" // see WearConnect.LIGHT_HOLDERS
        private const val CHANNEL_IDLE = "follow_idle"
        private const val CHANNEL_PLAYING = "follow_playing"
        private const val CHANNEL_OPEN = "follow_open"
        private const val NOTIF_ID = 61
        private const val OPEN_NOTIF_ID = 62
        private const val ACTION_STOP = "org.homebeat.wear.follow.STOP"
        private const val ACTION_PLAY_PAUSE = "org.homebeat.wear.follow.PLAY_PAUSE"
        private const val ACTION_NEXT = "org.homebeat.wear.follow.NEXT"
        private const val ACTION_PREV = "org.homebeat.wear.follow.PREV"
        private const val IDLE_STOP_MS = 10 * 60_000L
        /** Music that stopped for less than this and starts again doesn't reopen the app. */
        private const val REOPEN_AFTER_PAUSE_MS = 2 * 60_000L
        private const val BASELINE_MS = 5_000L

        @Volatile private var running = false

        /** Call from the foreground (open activity), at boot, or after an update. Safe to call repeatedly. */
        fun start(context: Context) {
            if (running) return
            running = runCatching {
                ContextCompat.startForegroundService(context, Intent(context, FollowPlaybackService::class.java))
            }.onFailure { Log.w(TAG, "could not start", it) }.isSuccess
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FollowPlaybackService::class.java))
        }
    }
}
