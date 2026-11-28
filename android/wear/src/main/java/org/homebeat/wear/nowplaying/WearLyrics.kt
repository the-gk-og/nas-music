package org.homebeat.wear.nowplaying

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.homebeat.app.data.api.Lyrics
import org.homebeat.app.data.api.HomebeatApi
import org.homebeat.app.lyrics.LyricsTimeline

/**
 * Lyrics for the watch: the one-line view on Now Playing (synced only) and the full lyrics screen
 * (synced or plain). Kept in a small in-memory cache (a "none" answer too, so a song without lyrics isn't
 * asked for again). Network failures aren't cached, so the next song change retries.
 */
object WearLyrics {
    private val cache = object : LinkedHashMap<String, Lyrics?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics?>?) = size > 16
    }

    suspend fun get(api: HomebeatApi, trackId: String): Lyrics? {
        synchronized(cache) { if (cache.containsKey(trackId)) return cache[trackId] }
        val resp = try { api.lyrics(trackId) } catch (e: Exception) { return null }
        val found = resp.body()?.takeIf { resp.isSuccessful && hasAny(it) }
        if (resp.isSuccessful || resp.code() == 404) synchronized(cache) { cache[trackId] = found }
        return found
    }

    fun hasAny(l: Lyrics): Boolean = l.lines.any { it.text.isNotBlank() } || l.text.isNotBlank()

    /** The line being sung at [positionMs], or null (unsynced, before the first line, or a gap). */
    fun lineAt(lyrics: Lyrics?, positionMs: Long): String? {
        val lines = lyrics?.takeIf { it.synced }?.lines ?: return null
        val i = LyricsTimeline.currentIndex(lines, positionMs)
        return lines.getOrNull(i)?.text?.takeIf { it.isNotBlank() }
    }

    /** Plain lyrics as lines to show (from [Lyrics.lines] when present, else [Lyrics.text] split). */
    fun plainLines(l: Lyrics): List<String> =
        if (l.lines.isNotEmpty()) l.lines.map { it.text } else l.text.lines()
}

/** [lyrics] for a track once [loaded]; lyrics null + loaded = the song has none (or the server is unreachable). */
data class LyricsLoad(val loaded: Boolean = false, val lyrics: Lyrics? = null)

/** Lyrics for [trackId] (synced or plain). */
@Composable
fun rememberLyrics(api: HomebeatApi, trackId: String?): LyricsLoad {
    var load by remember(trackId) { mutableStateOf(LyricsLoad()) }
    LaunchedEffect(trackId) { load = LyricsLoad(true, trackId?.let { WearLyrics.get(api, it) }) }
    return load
}

/** Current lyric line for [trackId] at [positionMs]; null while loading or when there is none. */
@Composable
fun rememberLyricLine(api: HomebeatApi, trackId: String?, positionMs: Long): String? =
    WearLyrics.lineAt(rememberLyrics(api, trackId).lyrics, positionMs)
