package org.homebeat.wear

import org.homebeat.app.data.api.LyricLine
import org.homebeat.app.data.api.Lyrics
import org.homebeat.wear.nowplaying.WearLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearLyricsTest {
    private val synced = Lyrics(
        trackId = "t", synced = true, source = "lrc",
        lines = listOf(LyricLine(1_000, "one"), LyricLine(3_000, ""), LyricLine(5_000, "three")),
    )
    private val plain = Lyrics(trackId = "t", synced = false, source = "tag", text = "first\nsecond")

    @Test fun lineAtFollowsSyncedLyrics() {
        assertNull(WearLyrics.lineAt(synced, 500))
        assertEquals("one", WearLyrics.lineAt(synced, 2_000))
        assertNull(WearLyrics.lineAt(synced, 4_000)) // instrumental gap
        assertEquals("three", WearLyrics.lineAt(synced, 9_000))
    }

    @Test fun plainLyricsHaveNoCurrentLineButShowInFull() {
        assertNull(WearLyrics.lineAt(plain, 2_000))
        assertEquals(listOf("first", "second"), WearLyrics.plainLines(plain))
        assertTrue(WearLyrics.hasAny(plain))
    }

    @Test fun emptyLyricsCountAsNone() {
        assertFalse(WearLyrics.hasAny(Lyrics(trackId = "t", synced = false, source = "none")))
        assertFalse(WearLyrics.hasAny(Lyrics(trackId = "t", synced = true, source = "lrc", lines = listOf(LyricLine(0, " ")))))
    }
}
