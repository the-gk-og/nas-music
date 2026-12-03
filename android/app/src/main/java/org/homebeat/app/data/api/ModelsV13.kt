package org.homebeat.app.data.api

import kotlinx.serialization.Serializable

// ---------- api 0.13 (no schema change): quality-of-life batch ----------

/** One play (or skip) in GET /me/history. `id` is the event id for DELETE /me/history/{id}. */
@Serializable
data class HistoryItem(
    val id: String,
    val type: String = "play",
    val at: String,
    val positionS: Double? = null,
    val source: String? = null,
    /** Import source (listenbrainz, spotify, lastfm) or null for plays recorded by an app. */
    val imported: String? = null,
    val deviceName: String? = null,
    val deviceKind: String? = null,
    val track: Track,
)

@Serializable
data class HistoryPage(val items: List<HistoryItem> = emptyList(), val next: String? = null)

/** GET /me/hidden: thumbed-down songs (the track fields plus hiddenAt). */
@Serializable
data class HiddenTracks(val tracks: List<Track> = emptyList())
