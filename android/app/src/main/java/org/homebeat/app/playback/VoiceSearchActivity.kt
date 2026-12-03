package org.homebeat.app.playback

import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import org.homebeat.app.MainActivity
import org.homebeat.app.container

/**
 * "Hey Google, play Radiohead on Homebeat" on the phone (outside Android Auto): Assistant sends
 * MEDIA_PLAY_FROM_SEARCH here. Invisible: it hands the search to the playback service as a Media3 search request,
 * exactly like Android Auto's voice search (see PlaybackService.onSetMediaItems and [AutoLibrary.voice]), stays
 * until playback starts (so the service may go foreground) and closes.
 */
class VoiceSearchActivity : ComponentActivity() {
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return finish()
        if (container.secureStore.config.value?.isPaired != true) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return finish()
        }
        val item = searchItem(intent.getStringExtra(SearchManager.QUERY).orEmpty(), intent.extras)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener finish()
            if (isDestroyed) return@addListener c.release()
            controller = c
            c.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) finish() }
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) = finish()
            })
            c.setMediaItem(item)
            c.prepare()
            c.play()
        }, ContextCompat.getMainExecutor(this))
        // Nothing found or the server is slow: don't hang around invisibly.
        main.postDelayed({ if (!isFinishing) finish() }, TIMEOUT_MS)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        controller?.release()
        controller = null
        super.onDestroy()
    }

    companion object {
        private const val TIMEOUT_MS = 20_000L

        /** A Media3 search request (no media id), as Android Auto's voice search arrives in the session. */
        fun searchItem(query: String, extras: Bundle?): MediaItem = MediaItem.Builder()
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(query).setExtras(extras).build())
            .build()
    }
}
