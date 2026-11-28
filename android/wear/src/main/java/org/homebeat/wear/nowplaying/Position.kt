package org.homebeat.wear.nowplaying

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import org.homebeat.wear.WearContainer

/**
 * Playback position that moves on its own, here or on another device (from the Connect state's
 * positionAt), refreshed every [tickMs]. Lyrics need more than the 1 s the progress ring gets.
 */
@Composable
fun rememberPositionMs(c: WearContainer, tickMs: Long = 250): Long {
    var pos by remember { mutableLongStateOf(0L) }
    LaunchedEffect(tickMs) {
        c.player.connectLocal()
        while (true) {
            val ui = c.player.ui.value
            pos = if (ui.isRemote) {
                c.connect.state.value?.positionAt(System.currentTimeMillis()) ?: ui.positionMs
            } else {
                c.player.refreshLocal()
                c.player.ui.value.positionMs
            }
            delay(tickMs)
        }
    }
    return pos
}
