package org.homebeat.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.homebeat.app.AppContainer
import org.homebeat.app.data.api.HistoryItem
import org.homebeat.app.data.api.Track
import org.homebeat.app.feedback.EventType
import org.homebeat.app.playback.PlaySource
import org.homebeat.app.ui.Loading
import org.homebeat.app.ui.LocalUi
import org.homebeat.app.ui.Message
import org.homebeat.app.ui.ScreenTitle
import org.homebeat.app.ui.SongRow
import org.homebeat.app.ui.UiController
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// api 0.13 quality-of-life batch: listening history, hidden songs, random album / shuffle albums.

/** Listening history (GET /me/history), grouped by day. ✕ forgets a play (taste, counts and Wrapped). */
@Composable
fun HistoryScreen(c: AppContainer) {
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<HistoryItem>?>(null) }
    var next by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    fun load(cursor: String?) = scope.launch {
        loading = true
        runCatching { c.api.history(cursor) }
            .onSuccess { p -> items = if (cursor == null) p.items else items.orEmpty() + p.items; next = p.next }
            .onFailure { if (cursor == null) failed = true else ui.toast = "Couldn't load more" }
        loading = false
    }
    LaunchedEffect(Unit) { load(null) }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Listening history")
        Text("Forget a play and it stops counting towards your mixes, play counts and Wrapped.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp))
        val list = items
        when {
            failed -> Message("Listening history needs a connection to the server.")
            list == null -> Loading()
            list.isEmpty() -> Message("Nothing played yet.")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                val tracks = list.map { it.track }
                var lastDay: String? = null
                list.forEachIndexed { i, h ->
                    val day = dayLabel(h.at)
                    if (day != lastDay) {
                        lastDay = day
                        item(key = "day:$day:$i") {
                            Text(day, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
                        }
                    }
                    item(key = h.id) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                SongRow(c, h.track, onClick = { c.player.play(tracks, i, PlaySource.LIBRARY, "Listening history") })
                                Text(listOfNotNull(timeLabel(h.at), h.imported?.let { "imported from $it" } ?: h.deviceName?.let { "on $it" }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 74.dp, bottom = 4.dp))
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    val ok = runCatching { c.api.forgetPlay(h.id).isSuccessful }.getOrDefault(false)
                                    if (ok) { items = items.orEmpty().filterNot { it.id == h.id }; ui.toast = "Forgot one play of ${h.track.title}" }
                                    else ui.toast = "Couldn't forget that play"
                                }
                            }) { Icon(Icons.Default.Close, "Forget this play") }
                        }
                    }
                }
                if (next != null) item(key = "more") {
                    TextButton(enabled = !loading, onClick = { load(next) }, modifier = Modifier.padding(16.dp)) { Text(if (loading) "Loading…" else "Show more") }
                }
            }
        }
    }
}

/** Hidden songs (GET /me/hidden): everything thumbed down. "Show again" un-hides one. */
@Composable
fun HiddenSongsScreen(c: AppContainer) {
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    var tracks by remember { mutableStateOf<List<Track>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { tracks = runCatching { c.api.hidden().tracks }.onFailure { failed = true }.getOrNull() }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Hidden songs")
        Text("These never come up in mixes or radio. You can still play them yourself.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp))
        val list = tracks
        when {
            failed -> Message("Hidden songs need a connection to the server.")
            list == null -> Loading()
            list.isEmpty() -> Message("No hidden songs. Use \"Hide from mixes and radio\" in a song's menu.")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.id }) { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SongRow(c, t, onClick = { c.player.play(list, list.indexOf(t), PlaySource.LIBRARY, "Hidden songs") }, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            scope.launch {
                                val ok = runCatching { c.api.unhide(t.id).isSuccessful }.getOrDefault(false)
                                if (ok) {
                                    tracks = tracks.orEmpty().filterNot { it.id == t.id }
                                    ui.toast = "${t.title} can come up in mixes again"
                                } else ui.toast = "Couldn't reach the server"
                            }
                        }) { Icon(Icons.Default.Visibility, null); Text(" Show again") }
                    }
                }
            }
        }
    }
}

/** "Random album" and "Shuffle albums" chips above the Albums grid. */
@Composable
fun AlbumShuffleRow(c: AppContainer) {
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = { scope.launch { randomAlbum(c, ui) } }, label = { Text("Random album") },
            leadingIcon = { Icon(Icons.Default.Casino, null) })
        AssistChip(onClick = { scope.launch { shuffleAlbums(c, ui) } }, label = { Text("Shuffle albums") },
            leadingIcon = { Icon(Icons.Default.Shuffle, null) })
    }
}

suspend fun randomAlbum(c: AppContainer, ui: UiController) {
    runCatching { c.api.randomAlbums(1).firstOrNull() }
        .onSuccess { a -> if (a != null) ui.go("album/${a.id}") else ui.toast = "No albums yet" }
        .onFailure { ui.toast = "Albums need a connection to the server." }
}

/** Whole albums back to back in random album order, each album in track order (so shuffle is turned off). */
suspend fun shuffleAlbums(c: AppContainer, ui: UiController, count: Int = 10) {
    val tracks = runCatching { c.api.randomAlbums(count, tracks = true).flatMap { it.tracks } }
        .getOrElse { ui.toast = "Albums need a connection to the server."; return }
        .filterNot { it.familyHidden }
    if (tracks.isEmpty()) { ui.toast = "No albums to shuffle yet"; return }
    if (c.player.state.value.shuffle) c.player.setShuffle(false)
    c.player.play(tracks, 0, PlaySource.LIBRARY, "Shuffle albums")
}

/** "Hide from mixes and radio" for any song: a thumbs-down event (the server's hidden list). */
fun hideSong(c: AppContainer, t: Track) {
    c.events.record(EventType.THUMB_DOWN, t.id, context = c.contextCollector.snapshot())
}

private fun dayLabel(iso: String): String {
    val d = runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull() ?: return ""
    val today = LocalDate.now()
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
    }
}

private fun timeLabel(iso: String): String? =
    runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()).toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)) }.getOrNull()

/** User setting `seasonal.filter` (synced, default on): Christmas music only in December. */
@Composable
fun SeasonalSwitch(c: AppContainer) {
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        on = runCatching {
            (c.api.mySettings().settings[SEASONAL_KEY] as? kotlinx.serialization.json.JsonPrimitive)?.content != "false"
        }.getOrDefault(true)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Christmas music only in December", style = MaterialTheme.typography.titleSmall)
            Text("Outside December, mixes and radio leave out Christmas songs. A radio you start from a Christmas song or album still plays them.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(on, { v ->
            on = v
            scope.launch {
                runCatching { c.api.putMySettings(org.homebeat.app.data.api.UserSettings(mapOf(SEASONAL_KEY to kotlinx.serialization.json.JsonPrimitive(v)))) }
            }
        })
    }
}

private const val SEASONAL_KEY = "seasonal.filter"
