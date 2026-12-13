package app.nocturne.player

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nocturne.player.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The library survives a round trip through the website's sync format, which is also how the old app's data comes over. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class LibraryDbTest {
    private lateinit var db: NocturneDb
    private lateinit var scope: CoroutineScope
    private lateinit var lib: Library

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, NocturneDb::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        lib = Library(db, Prefs(ctx), scope)
    }

    @After fun tearDown() { scope.cancel(); db.close() }

    private fun track(id: String, album: String = "A") = TrackEntity(id, id, id, "Artist", null, album, false, 1000, "https://x/$id.mp3", null, null, null, "catalog", 1, null, null, 0, null, null)

    @Test fun importExportRoundTrip() = runTest {
        db.tracks().upsert(listOf(track("t1"), track("t2"), track("t3")))
        val website = JSONObject("""{
          "liked":[{"id":"t1","at":"2024-05-01T10:00:00.000Z"}],
          "playlists":[{"id":"p1","name":"Road","description":"d","trackIds":["t2","t1","t3"],"created":"2024-05-02T00:00:00.000Z","pinned":true}],
          "plays":{"t1":4,"t2":1},
          "history":[{"id":"t2","at":"2024-05-03T00:00:00.000Z"}],
          "favArtists":["Artist"],
          "fxPresets":[{"name":"x"}], "settings":{"theme":"dark"}
        }""")
        lib.import(website)
        val out = lib.export()
        assertEquals("t1", out.getJSONArray("liked").getJSONObject(0).getString("id"))
        assertEquals(1714557600000L, Catalog.parseDate(out.getJSONArray("liked").getJSONObject(0).getString("at")))
        val p = out.getJSONArray("playlists").getJSONObject(0)
        assertEquals("Road", p.getString("name")); assertTrue(p.getBoolean("pinned"))
        assertEquals("[\"t2\",\"t1\",\"t3\"]", p.getJSONArray("trackIds").toString())
        assertEquals(4, out.getJSONObject("plays").getInt("t1"))
        assertEquals(1, out.getJSONArray("history").length())
        assertEquals("Artist", out.getJSONArray("favArtists").getString(0))
        assertEquals("dark", out.getJSONObject("settings").getString("theme"))   // kept for the website
        assertEquals(1, out.getJSONArray("fxPresets").length())

        // and import(null) empties it (signing out of an account)
        lib.import(null)
        assertEquals(0, lib.export().getJSONArray("playlists").length())
    }

    @Test fun playlistEditsAndPlays() = runTest {
        db.tracks().upsert(listOf(track("a"), track("b"), track("c")))
        val id = lib.createPlaylist("Mine", listOf("a", "b"))
        lib.addToPlaylist(id, listOf("b", "c")).join()
        assertEquals(listOf("a", "b", "c"), db.playlists().itemsOf(id).map { it.trackId })
        lib.movePlaylistTrack(id, 2, 0).join()
        assertEquals(listOf("c", "a", "b"), db.playlists().itemsOf(id).map { it.trackId })
        lib.removeFromPlaylist(id, 1).join()
        assertEquals(listOf("c", "b"), db.playlists().itemsOf(id).map { it.trackId })
        lib.countPlay("a"); lib.countPlay("a")
        assertEquals(2, db.activity().playsNow().first { it.trackId == "a" }.count)
        assertEquals(2, db.activity().historyNow().size)
        val st = lib.state.first { it.loaded && it.playlists.isNotEmpty() && it.plays["a"] == 2 }
        assertEquals("Mine", st.playlists.single().p.name)
        assertEquals(listOf("A"), st.albums.map { it.name })
    }

    /** Counting plays must not regroup the whole library (it did on every song). */
    @Test fun playsDontRegroupTheLibrary() = runTest {
        db.tracks().upsert(listOf(track("t1"), track("t2", "B")))
        withTimeout(5000) { while (lib.state.value.tracks.size < 2) delay(10) }
        val builds = lib.groupBuilds
        val albums = lib.state.value.albums
        repeat(3) { lib.countPlay("t1") }
        withTimeout(5000) { while (lib.state.value.plays("t1") < 3) delay(10) }
        assertEquals(builds, lib.groupBuilds)
        assertSame(albums, lib.state.value.albums)
        db.tracks().upsert(listOf(track("t3", "C")))                  // a new song: now it regroups
        withTimeout(5000) { while (lib.state.value.albums.size < 3) delay(10) }
        assertEquals(builds + 1, lib.groupBuilds)
    }
}
