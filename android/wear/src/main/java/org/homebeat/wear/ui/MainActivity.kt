package org.homebeat.wear.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.homebeat.wear.WearApp
import org.homebeat.wear.nowplaying.FollowPlaybackService
import org.homebeat.wear.sleep.SleepWatch
import org.homebeat.wear.sleep.SleepWatchService
import org.homebeat.wear.ui.screens.AlbumsScreen
import org.homebeat.wear.ui.screens.AmbientInfo
import org.homebeat.wear.ui.screens.AmbientNowPlaying
import org.homebeat.wear.ui.screens.DevicesScreen
import org.homebeat.wear.ui.screens.DownloadsScreen
import org.homebeat.wear.ui.screens.FeedScreen
import org.homebeat.wear.ui.screens.HomeMenu
import org.homebeat.wear.ui.screens.LyricsScreen
import org.homebeat.wear.ui.screens.NowPlayingScreen
import org.homebeat.wear.ui.screens.PlaylistsScreen
import org.homebeat.wear.ui.screens.QueueScreen
import org.homebeat.wear.ui.screens.SettingsScreen
import org.homebeat.wear.ui.screens.SignInScreen
import org.homebeat.wear.ui.screens.TrackListScreen

class MainActivity : ComponentActivity() {
    private var nav: NavHostController? = null

    /** Non-null while the screen is in always-on (ambient) mode. */
    private val ambient = mutableStateOf<AmbientInfo?>(null)
    private val ambientCallback = object : AmbientLifecycleObserver.AmbientLifecycleCallback {
        override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
            ambient.value = AmbientInfo(ambientDetails.burnInProtectionRequired, ambientDetails.deviceHasLowBitAmbient)
        }
        override fun onUpdateAmbient() { ambient.value = ambient.value?.let { it.copy(tick = it.tick + 1) } }
        override fun onExitAmbient() { ambient.value = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = (application as WearApp).container
        // Stay on screen while the watch dims (if the user has always-on screen switched on), like a watch face.
        lifecycle.addObserver(AmbientLifecycleObserver(this, ambientCallback))
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                c.ui.messages.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_SHORT).show() }
            }
        }
        // Sleep detection, "start by itself at night": only while the app is open, because Android won't let
        // a health foreground service start from the background.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(c.player.ui, c.connect.state, c.settings.state) { ui, s, p -> Triple(ui, s, p) }.collect { (ui, s, p) ->
                    if (!p.sleepEnabled || !p.sleepAutoAtNight || c.sleep.watching) return@collect
                    if (System.currentTimeMillis() < c.sleep.noAutoUntilMs || !SleepWatch.isNight(java.time.LocalTime.now())) return@collect
                    val kind = if (ui.isRemote) s?.media?.kind else null
                    if (SleepWatch.eligible(ui.playing, kind, p.sleepSpokenOnly)) SleepWatchService.start(this@MainActivity)
                }
            }
        }
        // Music playing elsewhere while the app is open: show it on the watch face too (and, if "Open when
        // music starts" is on, keep listening after the app closes). Started from here because Android only
        // lets a foreground service start while the app is on screen (or at boot).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(c.player.ui, c.settings.state) { ui, p -> (ui.isRemote && ui.playing) || p.autoOpen }.collect { want ->
                    if (want && c.secureStore.config.value?.isPaired == true) FollowPlaybackService.start(this@MainActivity)
                }
            }
        }
        val startAt = intent?.getStringExtra(EXTRA_OPEN)
        setContent {
            NasTheme {
                val cfg by c.secureStore.config.collectAsState()
                if (cfg?.isPaired != true) {
                    SignInScreen(c)
                    return@NasTheme
                }
                // The Connect socket only runs while the app is on screen (or playback/tile need it).
                DisposableEffect(Unit) {
                    c.connect.acquire(HOLDER)
                    onDispose { c.connect.release(HOLDER) }
                }
                val navController = rememberSwipeDismissableNavController()
                nav = navController
                LaunchedEffect(startAt) { openFromIntent(navController, startAt) }
                val openList: (String, String) -> Unit = { kind, id -> navController.navigate("list/$kind/$id") }
                val toNow: () -> Unit = { navController.navigate("now") { launchSingleTop = true } }
                Box(Modifier.fillMaxSize()) {
                    SwipeDismissableNavHost(navController = navController, startDestination = "menu") {
                        composable("menu") { HomeMenu(c) { navController.navigate(it) } }
                        composable("now") {
                            NowPlayingScreen(
                                c,
                                openQueue = { navController.navigate("queue") },
                                openDevices = { navController.navigate("devices") },
                                openLyrics = { navController.navigate("lyrics") { launchSingleTop = true } },
                            )
                        }
                        composable("lyrics") { LyricsScreen(c) }
                        composable("queue") { QueueScreen(c) { navController.popBackStack() } }
                        composable("devices") { DevicesScreen(c) { navController.popBackStack() } }
                        composable("feed") { FeedScreen(c, openList, toNow) }
                        composable("playlists") { PlaylistsScreen(c, openList) }
                        composable("albums") { AlbumsScreen(c, openList) }
                        composable("downloads") { DownloadsScreen(c, openList) }
                        composable("settings") { SettingsScreen(c) }
                        composable("list/{kind}/{id}") { entry ->
                            TrackListScreen(
                                c,
                                entry.arguments?.getString("kind").orEmpty(),
                                entry.arguments?.getString("id").orEmpty(),
                                toNow,
                            )
                        }
                    }
                    // Always-on: cover and title over everything, until the wrist comes up again.
                    ambient.value?.let { AmbientNowPlaying(c, it) }
                }
            }
        }
    }

    override fun onResume() { super.onResume(); visible = true }
    override fun onPause() { visible = false; super.onPause() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        nav?.let { openFromIntent(it, intent.getStringExtra(EXTRA_OPEN)) }
    }

    private fun openFromIntent(nav: NavHostController, open: String?) {
        when (open) {
            OPEN_NOW_PLAYING -> nav.navigate("now") { launchSingleTop = true }
            OPEN_LYRICS -> { nav.navigate("now") { launchSingleTop = true }; nav.navigate("lyrics") { launchSingleTop = true } }
        }
    }

    companion object {
        const val EXTRA_OPEN = "open"
        const val OPEN_NOW_PLAYING = "now_playing"
        const val OPEN_LYRICS = "lyrics"
        private const val HOLDER = "ui"

        /** The app is on screen (so "open when music starts" has nothing to do). */
        @Volatile var visible = false
            private set
    }
}
