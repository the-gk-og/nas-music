package org.homebeat.wear.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import kotlinx.coroutines.delay
import org.homebeat.app.lyrics.LyricsTimeline
import org.homebeat.wear.WearContainer
import org.homebeat.wear.nowplaying.WearLyrics
import org.homebeat.wear.nowplaying.rememberLyrics
import org.homebeat.wear.nowplaying.rememberPositionMs

/**
 * Full lyrics for whatever is playing, here or on another device. Synced lyrics follow the song: the line
 * being sung is highlighted and kept in the middle, until you scroll yourself (it picks up again 4 s
 * after you stop). Tapping a synced line jumps there. Plain lyrics just scroll.
 */
@Composable
fun LyricsScreen(c: WearContainer) {
    val ui by c.player.ui.collectAsState()
    val trackId = ui.track?.id
    val load = rememberLyrics(c.api, trackId)
    val lyrics = load.lyrics
    val positionMs = rememberPositionMs(c)
    val state = rememberScalingLazyListState(initialCenterItemIndex = 0)

    // 0 = header item; lines start at index 1.
    val synced = lyrics?.synced == true && lyrics.lines.isNotEmpty()
    val current = if (synced) LyricsTimeline.currentIndex(lyrics?.lines.orEmpty(), positionMs) else -1

    // Follow the song unless the user scrolled in the last few seconds.
    val userScrolledAt = remember { mutableLongStateOf(0L) }
    val autoScrolling = remember { mutableLongStateOf(0L) }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.collect { scrolling ->
            if (scrolling && System.currentTimeMillis() - autoScrolling.longValue > 600) {
                userScrolledAt.longValue = System.currentTimeMillis()
            }
        }
    }
    LaunchedEffect(current, synced) {
        if (!synced || current < 0) return@LaunchedEffect
        while (System.currentTimeMillis() - userScrolledAt.longValue < FOLLOW_PAUSE_MS) delay(500)
        autoScrolling.longValue = System.currentTimeMillis()
        state.animateScrollToItem(current + 1)
    }
    // New song: back to the top.
    LaunchedEffect(trackId) { state.scrollToItem(0) }

    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = state) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Text(
                    ui.track?.title ?: "Nothing playing",
                    style = MaterialTheme.typography.caption1,
                    color = MaterialTheme.colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                )
            }
            when {
                trackId == null -> Unit
                !load.loaded -> item { CircularProgressIndicator(modifier = Modifier.padding(8.dp)) }
                lyrics == null -> item {
                    Text(
                        "No lyrics for this song",
                        style = MaterialTheme.typography.caption2,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                lyrics != null && synced -> itemsIndexed(lyrics.lines) { i, line ->
                    val isNow = i == current
                    val text = line.text.ifBlank { "♪" }
                    Text(
                        text,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = line.timeMs != null) { line.timeMs?.let(c.player::seekTo) }
                            .padding(vertical = 2.dp),
                        style = if (isNow) MaterialTheme.typography.title3 else MaterialTheme.typography.body2,
                        fontWeight = if (isNow) FontWeight.Bold else FontWeight.Normal,
                        color = when {
                            isNow -> MaterialTheme.colors.primary
                            i < current -> MaterialTheme.colors.onSurfaceVariant
                            else -> MaterialTheme.colors.onSurface
                        },
                        textAlign = TextAlign.Center,
                    )
                }
                lyrics != null -> itemsIndexed(WearLyrics.plainLines(lyrics)) { _, text ->
                    Text(
                        text.ifBlank { " " },
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                    )
                }
                else -> Unit
            }
        }
    }
}

private const val FOLLOW_PAUSE_MS = 4_000L
