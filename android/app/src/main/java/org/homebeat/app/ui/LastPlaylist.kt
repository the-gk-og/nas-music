package org.homebeat.app.ui

import android.content.Context

/**
 * "Add to last playlist" (API 0.13.0 batch): the playlist this phone last added songs to, so the song menu can
 * offer it as one tap. Per device, like the web player. Forgotten when adding to it fails with 403/404.
 */
object LastPlaylist {
    private const val PREFS = "last_playlist"

    data class Entry(val id: String, val name: String)

    fun get(context: Context): Entry? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = p.getString("id", null) ?: return null
        return Entry(id, p.getString("name", null).orEmpty())
    }

    fun set(context: Context, id: String, name: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("id", id).putString("name", name).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
