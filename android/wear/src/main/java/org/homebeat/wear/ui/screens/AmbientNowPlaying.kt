package org.homebeat.wear.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import coil3.compose.AsyncImage
import org.homebeat.wear.WearContainer
import org.homebeat.wear.playback.WearMediaItems

/** What the always-on screen needs from the system: burn-in protection, and a tick about once a minute. */
data class AmbientInfo(val burnInProtection: Boolean, val lowBit: Boolean, val tick: Int = 0)

/**
 * Always-on (ambient) now playing, shown over whatever screen was open when the watch dimmed, so a
 * playing watch keeps showing the song like a watch face: the time, a dimmed cover, title and artist.
 * No controls, no progress ring (the screen only refreshes about once a minute).
 *
 * Burn-in protection (OLED): the cover is grey, smaller and fainter, and everything shifts a few pixels
 * each minute so no pixel stays lit in the same place.
 */
@Composable
fun AmbientNowPlaying(c: WearContainer, info: AmbientInfo) {
    val ui by c.player.ui.collectAsState()
    val track = ui.track
    // Nudge by up to ±4 px each minute (burn-in protection only).
    val shift = if (info.burnInProtection) ((info.tick % 5) - 2) * 2 else 0
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        TimeText()
        if (track == null || !ui.playing) return@Box
        val albumId = track.albumId
        if (!albumId.isNullOrBlank() && !info.lowBit) {
            AsyncImage(
                model = WearMediaItems.artUrl(albumId, 384),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = if (info.burnInProtection) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null,
                modifier = Modifier
                    .offset(shift.dp, shift.dp)
                    .then(if (info.burnInProtection) Modifier.size(110.dp).clip(CircleShape) else Modifier.fillMaxSize())
                    .alpha(if (info.burnInProtection) 0.30f else 0.45f),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom,
            modifier = Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 30.dp).offset(shift.dp, (-shift).dp),
        ) {
            Text(
                track.title,
                style = MaterialTheme.typography.title3,
                color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
            Text(
                listOfNotNull(track.artist.takeIf { it.isNotBlank() }, ui.remoteDevice?.name?.let { "on $it" }).joinToString(" · "),
                style = MaterialTheme.typography.caption2,
                color = Color(0xFFBDBDBD),
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
        }
    }
}
