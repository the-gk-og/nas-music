package org.homebeat.app.auto

import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.homebeat.app.data.api.Album
import org.homebeat.app.data.api.AlbumDetail
import org.homebeat.app.data.api.AppVoiceCommand
import org.homebeat.app.data.api.HomebeatApi
import org.homebeat.app.data.api.PodcastList
import org.homebeat.app.data.api.EpisodeList
import org.homebeat.app.data.api.SpokenApi
import org.homebeat.app.data.api.PlaylistFolder
import org.homebeat.app.data.api.Genre
import org.homebeat.app.data.api.Playlist
import org.homebeat.app.data.api.Queue
import org.homebeat.app.data.api.SearchResult
import org.homebeat.app.data.api.Track
import org.homebeat.app.data.api.VoiceItem
import org.homebeat.app.data.api.VoiceResult
import org.homebeat.app.playback.ArtProvider
import org.homebeat.app.playback.AutoLibrary
import org.homebeat.app.playback.MediaItems
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AutoLibraryTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val auth = "org.homebeat.app.art"

    @Before fun setUp() { MediaItems.artAuthority = auth }
    @After fun tearDown() { MediaItems.artAuthority = null }

    private fun t(id: String, album: String = "al1") = Track(id = id, title = "Song $id", artist = "Artist", albumId = album, album = "Album")

    /** A HomebeatApi answering from [answers] by method name; anything else throws IOException (server down). */
    private fun api(answers: Map<String, (Array<Any?>) -> Any?>): HomebeatApi =
        Proxy.newProxyInstance(HomebeatApi::class.java.classLoader, arrayOf(HomebeatApi::class.java)) { _, m, args ->
            answers[m.name]?.invoke(args ?: emptyArray()) ?: throw IOException("offline: ${m.name}")
        } as HomebeatApi

    private fun MediaItem.browsable() = mediaMetadata.isBrowsable == true
    private fun MediaItem.playable() = mediaMetadata.isPlayable == true
    private fun MediaItem.extra(k: String) = mediaMetadata.extras?.get(k)

    private fun hints(limit: Int): LibraryParams =
        LibraryParams.Builder().setExtras(Bundle().apply { putInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, limit) }).build()

    @Test fun `root children are all browsable and respect Android Auto's limit`() = runBlocking {
        val lib = AutoLibrary({ api(emptyMap()) })
        val out = lib.onRoot("com.google.android.projection.gearhead", hints(4))
        assertEquals(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, out.extras.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE))
        val auto = lib.children(AutoLibrary.ROOT, "com.google.android.projection.gearhead")
        assertEquals(listOf("foryou", "library", "playlists", "podcasts"), auto.map { it.mediaId })
        assertTrue(auto.all { it.browsable() && !it.playable() })

        // A browser without a limit (Wear, AAOS media centre, tests) gets every section at the top.
        lib.onRoot("other", null)
        val flat = lib.children(AutoLibrary.ROOT, "other").map { it.mediaId }
        assertEquals(listOf("foryou", "continue", "library", "playlists", "albums", "artists", "radio", "podcasts", "downloads"), flat)
        // Room for 6 but not all 9: the compact tabs plus Radio and Downloads.
        assertEquals(listOf("foryou", "library", "playlists", "podcasts", "radio", "downloads"),
            AutoLibrary.rootChildren(6).map { it.mediaId })
        assertEquals(2, AutoLibrary.rootChildren(2).size)
        assertTrue(lib.root().browsable())
    }

    @Test fun `library folder and albums use grid hints`() = runBlocking {
        val lib = AutoLibrary({ api(emptyMap()) })
        val kids = lib.children(AutoLibrary.LIBRARY)
        assertEquals(listOf("list:favourites", "songs", "artists", "albums", "genres", "list:recently_added", "playlists", "downloads"),
            kids.map { it.mediaId })
        assertEquals(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM, kids[3].extra(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE))
        assertTrue(kids.all { it.browsable() })
    }

    @Test fun `for you starts with the smart shuffle, then queues, then mixes`() = runBlocking {
        val lib = AutoLibrary({
            api(mapOf(
                "queues" to { _ -> listOf(
                    Queue("q-old", "Old", trackCount = 3, updatedAt = "2026-01-01"),
                    Queue("q-new", "Road trip", trackCount = 2, currentIndex = 1, updatedAt = "2026-11-01", tracks = listOf(t("a"), t("b", "al2"))),
                    Queue("q-empty", "Empty", trackCount = 0, updatedAt = "2026-12-01"),
                ) },
                "mixesToday" to { _ -> emptyList<Any>() },
            ))
        })
        val items = lib.children(AutoLibrary.FOR_YOU)
        assertEquals(listOf("radio:moment", "radio:random", "queue:q-new", "queue:q-old", "list:recently_played", "list:most_played"),
            items.map { it.mediaId })
        assertTrue(items.take(4).all { it.playable() })
        assertTrue(items.drop(4).all { it.browsable() })
        assertEquals("Continue listening", items[2].extra(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE))
        assertEquals("Song b · Artist", items[2].mediaMetadata.subtitle)
        assertEquals(ArtProvider.uri(auth, "al2", 256), items[2].mediaMetadata.artworkUri)
    }

    @Test fun `playlists tab shows folders, then the playlists outside any folder`() = runBlocking {
        val lists = listOf(
            Playlist("p1", "Gym", trackCount = 3), Playlist("p2", "Road", trackCount = 1, folderId = "f1"),
            Playlist("p3", "Lost", folderId = "gone"),
        )
        val folders = listOf(PlaylistFolder("f1", "Trips", playlistCount = 1), PlaylistFolder("f2", "Old", parentId = "f1"))
        val lib = AutoLibrary({ api(mapOf("playlists" to { _ -> lists }, "playlistFolders" to { _ -> folders })) })
        assertEquals(listOf("pfolder:f1", "playlist:p1", "playlist:p3"), lib.children(AutoLibrary.PLAYLISTS).map { it.mediaId })
        assertEquals(listOf("pfolder:f2", "playlist:p2"), lib.children("pfolder:f1").map { it.mediaId })
        // Servers without folders: every playlist at the top.
        val old = AutoLibrary({ api(mapOf("playlists" to { _ -> lists })) })
        assertEquals(3, old.children(AutoLibrary.PLAYLISTS).size)
    }

    @Test fun `smart lists, genres and songs play as one queue`() = runBlocking {
        val lib = AutoLibrary({
            api(mapOf(
                "smartList" to { a -> assertEquals("favourites", a[0]); listOf(t("l1"), t("l2")) },
                "genres" to { _ -> listOf(Genre("Rock", 2), Genre("Empty", 0)) },
                "genreTracks" to { a -> assertEquals("Rock", a[0]); listOf(t("g1")) },
                "allTracks" to { _ -> listOf(t("s1"), t("s2")) },
            ))
        })
        val liked = lib.children(AutoLibrary.LIKED)
        assertEquals("play|list:favourites|l2", liked[1].mediaId)
        val e = lib.expand(liked[1].mediaId)!!
        assertEquals(listOf("l1", "l2"), e.tracks.map { it.id })
        assertEquals("Liked songs", e.queueName)
        assertEquals(1, e.startIndex)
        assertEquals(listOf("genre:Rock"), lib.children(AutoLibrary.GENRES).map { it.mediaId })
        assertEquals(listOf("play|genre:Rock|g1"), lib.children("genre:Rock").map { it.mediaId })
        assertEquals(2, lib.children(AutoLibrary.SONGS).size)
        assertEquals("Liked songs", lib.item(AutoLibrary.LIKED)?.mediaMetadata?.title)
    }

    @Test fun `podcasts tab lists new episodes, shows and audiobooks that resume where they stopped`() = runBlocking {
        val spoken = Proxy.newProxyInstance(SpokenApi::class.java.classLoader, arrayOf(SpokenApi::class.java)) { _, m, _ ->
            when (m.name) {
                "inbox" -> json.decodeFromString<EpisodeList>("""{"episodes":[{"id":"e1","podcastId":"pc1","podcastTitle":"Show","title":"Ep 1"}]}""")
                "podcasts" -> json.decodeFromString<PodcastList>("""{"podcasts":[{"id":"pc1","title":"Show"}]}""")
                "episodes" -> json.decodeFromString<EpisodeList>("""{"episodes":[{"id":"e2","podcastId":"pc1","title":"Ep 2"}]}""")
                else -> throw IOException("no ${m.name}")
            }
        } as SpokenApi
        val lib = AutoLibrary({ api(emptyMap()) }, spoken = { spoken })
        val items = lib.children(AutoLibrary.PODCASTS)
        assertEquals(listOf("continue:episode:e1", "podcast:pc1"), items.map { it.mediaId })
        assertEquals("episode" to "e1", AutoLibrary.parseContinueId(items[0].mediaId))
        assertTrue(items[0].playable() && items[1].browsable())
        assertEquals(listOf("continue:episode:e2"), lib.children("podcast:pc1").map { it.mediaId })
        // No spoken API: a message row, not a crash.
        assertEquals(AutoLibrary.OFFLINE_ID, AutoLibrary({ api(emptyMap()) }).children(AutoLibrary.PODCASTS).single().mediaId)
    }

    @Test fun `album children play the whole album from the tapped song`() = runBlocking {
        val detail = json.decodeFromString<AlbumDetail>(
            """{"id":"al1","title":"Album","artistId":"x","artist":"X","trackCount":3,
               "tracks":[{"id":"t1","title":"1","albumId":"al1"},{"id":"t2","title":"2","albumId":"al1"},{"id":"t3","title":"3","albumId":"al1"}]}""",
        )
        val lib = AutoLibrary({ api(mapOf("album" to { _ -> detail })) })
        val kids = lib.children("album:al1")
        assertEquals("play|album:al1|t2", kids[1].mediaId)
        assertTrue(kids.all { it.playable() && !it.browsable() })
        assertEquals(ArtProvider.uri(auth, "al1", 512), kids[0].mediaMetadata.artworkUri)
        val e = lib.expand(kids[1].mediaId)!!
        assertEquals(listOf("t1", "t2", "t3"), e.tracks.map { it.id })
        assertEquals(1, e.startIndex)
    }

    @Test fun `continue listening resumes the server queue where it was`() = runBlocking {
        val q = Queue("q1", "Road trip", currentIndex = 1, positionMs = 42_000, trackCount = 2, tracks = listOf(t("a"), t("b")))
        val lib = AutoLibrary({ api(mapOf("queue" to { _ -> q })) })
        val e = lib.expand("queue:q1")!!
        assertEquals("q1", e.queueId)
        assertEquals(1, e.startIndex)
        assertEquals(42_000, e.startPositionMs)
    }

    @Test fun `server failures become a message row and are remembered for reload`() = runBlocking {
        val lib = AutoLibrary({ api(emptyMap()) })
        val kids = lib.children(AutoLibrary.ALBUMS)
        assertEquals(AutoLibrary.OFFLINE_ID, kids.single().mediaId)
        assertFalse(kids.single().browsable() || kids.single().playable())
        assertTrue(AutoLibrary.ALBUMS in lib.failed)

        val unpaired = AutoLibrary({ api(emptyMap()) }, paired = { false })
        assertEquals(AutoLibrary.NOT_PAIRED_ID, unpaired.children(AutoLibrary.PLAYLISTS).single().mediaId)
    }

    @Test fun `downloads work offline and play as one queue`() = runBlocking {
        val lib = AutoLibrary({ api(emptyMap()) }, downloads = { listOf(t("d1"), t("d2")) })
        val kids = lib.children(AutoLibrary.DOWNLOADS)
        assertEquals(listOf("play|downloads|d1", "play|downloads|d2"), kids.map { it.mediaId })
        val e = lib.expand("play|downloads|d2")!!
        assertEquals(1, e.startIndex)
        assertEquals(2, e.tracks.size)
        assertEquals(AutoLibrary.EMPTY_ID, AutoLibrary({ api(emptyMap()) }).children(AutoLibrary.DOWNLOADS).single().mediaId)
    }

    @Test fun `search groups songs, albums and artists`() = runBlocking {
        val r = json.decodeFromString<SearchResult>(
            """{"tracks":[{"id":"t1","title":"Hey","albumId":"al1"}],
               "albums":[{"id":"al1","title":"Hey","artistId":"x","artist":"X","trackCount":1}],
               "artists":[{"id":"x","name":"X","albumCount":1}]}""",
        )
        var calls = 0
        val lib = AutoLibrary({ api(mapOf("search" to { _ -> calls++; r })) })
        val items = lib.search("hey")
        assertEquals(listOf("play|search:hey|t1", "album:al1", "artist:x"), items.map { it.mediaId })
        assertEquals(listOf("Songs", "Albums", "Artists"), items.map { it.extra(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE) })
        lib.search("hey")
        assertEquals("expand", 0, lib.expand("play|search:hey|t1")!!.startIndex)
        assertEquals("search results are reused for paging and playing", 1, calls)
    }

    private fun extras(focus: String, vararg kv: Pair<String, String>) = Bundle().apply {
        putString(MediaStore.EXTRA_MEDIA_FOCUS, focus)
        kv.forEach { (k, v) -> putString(k, v) }
    }

    @Test fun `assistant searches become sentences the server's voice parser knows`() {
        assertNull(AutoLibrary.voicePhrase("", null))
        assertNull(AutoLibrary.voicePhrase("some music", null))
        assertEquals("play radiohead", AutoLibrary.voicePhrase("Play radiohead", null))
        assertEquals("play music by Radiohead", AutoLibrary.voicePhrase("radiohead",
            extras(MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_ARTIST to "Radiohead")))
        assertEquals("play the album OK Computer by Radiohead", AutoLibrary.voicePhrase("ok computer",
            extras(MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_ALBUM to "OK Computer",
                MediaStore.EXTRA_MEDIA_ARTIST to "Radiohead")))
        assertEquals("play the song Creep", AutoLibrary.voicePhrase("creep",
            extras(MediaStore.Audio.Media.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_TITLE to "Creep")))
        assertEquals("play the playlist Gym", AutoLibrary.voicePhrase("gym",
            extras(MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_PLAYLIST to "Gym")))
        assertEquals("play jazz radio", AutoLibrary.voicePhrase("jazz",
            extras(MediaStore.Audio.Genres.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_GENRE to "jazz")))
        // Focus without the matching extra (or "anything"): the plain query.
        assertEquals("play gym", AutoLibrary.voicePhrase("gym", extras("vnd.android.cursor.item/*")))
        // A focused request with an empty query still names something.
        assertEquals("play music by AJR", AutoLibrary.voicePhrase("",
            extras(MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_ARTIST to "AJR")))
    }

    @Test fun `voice search plays what the server's voice matcher picked, without the server playing it`() = runBlocking {
        val sent = mutableListOf<AppVoiceCommand>()
        val playlist = json.decodeFromString<Playlist>(
            """{"id":"p1","name":"Gym","trackCount":2,"tracks":[{"id":"t1","title":"1"},{"id":"t2","title":"2"}]}""",
        )
        val lib = AutoLibrary({
            api(mapOf(
                "voiceCommand" to { a -> sent += a[0] as AppVoiceCommand
                    VoiceResult(ok = true, intent = "play", speech = "Gym", item = VoiceItem("playlist", "p1", "Gym")) },
                "playlist" to { _ -> playlist },
            ))
        })
        val e = lib.voice("gym", extras(MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE, MediaStore.EXTRA_MEDIA_PLAYLIST to "Gym"))!!
        assertEquals(listOf("t1", "t2"), e.tracks.map { it.id })
        assertEquals("Gym", e.queueName)
        assertEquals(listOf(AppVoiceCommand("play the playlist Gym", dryRun = true)), sent)
    }

    @Test fun `voice search songs play first, then a radio from them`() = runBlocking {
        val radio = json.decodeFromString<Queue>("""{"id":"q1","name":"Creep radio","tracks":[{"id":"s1","title":"Creep"},{"id":"r2","title":"2"}]}""")
        val lib = AutoLibrary({
            api(mapOf(
                "voiceCommand" to { _ -> VoiceResult(ok = true, intent = "play", speech = "Creep", item = VoiceItem("song", "s1", "Creep")) },
                "track" to { _ -> t("s1") },
                "startRadio" to { _ -> radio },
            ))
        })
        val e = lib.voice("creep")!!
        assertEquals(listOf("s1", "r2"), e.tracks.map { it.id })
        assertNull(e.radioQueueId)
    }

    @Test fun `voice search falls back to plain search on older servers or no match`() = runBlocking {
        val album = json.decodeFromString<AlbumDetail>(
            """{"id":"al9","title":"Second","artistId":"x","artist":"The Band","trackCount":1,"tracks":[{"id":"c1","title":"Closing"}]}""",
        )
        val search = SearchResult(albums = listOf(json.decodeFromString<Album>(
            """{"id":"al9","title":"Second","artistId":"x","artist":"The Band","trackCount":1}""")))
        // No voiceCommand answer: the proxy throws, like a server from before 0.9.1.
        val lib = AutoLibrary({ api(mapOf("search" to { _ -> search }, "album" to { _ -> album })) })
        assertEquals(listOf("c1"), lib.voice("second")!!.tracks.map { it.id })
        val nope = AutoLibrary({
            api(mapOf(
                "voiceCommand" to { _ -> VoiceResult(ok = false, intent = "play", speech = "I couldn't find second.") },
                "search" to { _ -> search }, "album" to { _ -> album },
            ))
        })
        assertEquals(listOf("c1"), nope.voice("second")!!.tracks.map { it.id })
    }

    @Test fun `item lookups cover folders, radios and browse ids`() = runBlocking {
        val lib = AutoLibrary({ api(mapOf("track" to { a -> t(a[0] as String) })) })
        assertTrue(lib.item(AutoLibrary.ALBUMS)!!.browsable())
        assertTrue(lib.item("radio:moment")!!.playable())
        assertEquals("play|album:al1|t9", lib.item("play|album:al1|t9")!!.mediaId)
        assertEquals("t9", AutoLibrary.trackIdOf("play|album:al1|t9"))
        assertEquals("t9", AutoLibrary.trackIdOf("t9"))
    }

    @Test fun `art URIs round-trip and use the cached sizes`() {
        val u = ArtProvider.uri(auth, "album 1/x", 200)
        assertEquals("content", u.scheme)
        assertEquals(auth, u.authority)
        assertEquals(ArtProvider.ArtRequest("album 1/x", 256), ArtProvider.parse(u))
        assertEquals(512, ArtProvider.parse(Uri.parse("content://$auth/album/a?size=9999"))!!.size)
        assertEquals(512, ArtProvider.parse(Uri.parse("content://$auth/album/a"))!!.size)
        assertNull(ArtProvider.parse(Uri.parse("content://$auth/track/a")))
        assertNull(ArtProvider.parse(Uri.parse("content://other.files/album/a")))
        assertNull(ArtProvider.parse(Uri.parse("http://nas.invalid/api/v1/art/a")))
        assertTrue(ArtProvider.isOurs(u, auth))
        assertFalse(ArtProvider.ArtRequest("../x", 128).fileName().contains("/"))

        assertNull(MediaItems.artUri(""))
        MediaItems.artAuthority = null
        assertEquals("http://nas.invalid/api/v1/art/a?size=256", MediaItems.artUri("a", 256).toString())
    }

    @Test fun `art cache trims oldest files first`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "art-trim-${System.nanoTime()}").apply { mkdirs() }
        try {
            val old = File(dir, "old").apply { writeBytes(ByteArray(600)); setLastModified(1_000) }
            val new = File(dir, "new").apply { writeBytes(ByteArray(600)); setLastModified(2_000_000) }
            ArtProvider.trim(dir, max = 1000)
            assertFalse(old.exists())
            assertNotNull(new.takeIf { it.exists() })
        } finally { dir.deleteRecursively() }
    }
}
