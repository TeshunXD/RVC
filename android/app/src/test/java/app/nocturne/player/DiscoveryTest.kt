package app.nocturne.player

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nocturne.player.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Home's suggestions come from real listening only, say why they're there, and respect skips and "Not Interested". */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class DiscoveryTest {
    private lateinit var db: NocturneDb
    private lateinit var scope: CoroutineScope
    private lateinit var lib: Library
    private val now = 1_800_000_000_000L
    private val day = Discovery.DAY

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, NocturneDb::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        lib = Library(db, Prefs(ctx), scope)
    }

    @After fun tearDown() { scope.cancel(); db.close() }

    private fun t(id: String, artist: String, album: String, no: Int, genre: String, feat: String? = null) =
        TrackEntity(id, if (feat != null) "$id (feat. $feat)" else id, id, artist, feat, album, false, 200_000, "https://x/$id.mp3", null, null, null,
            "catalog", no, "2024", genre, 0, null, null)

    /** Ava's album, Bo's album (Ava features on d1), Cy's rock album, Dee's single. */
    private suspend fun library() {
        db.tracks().upsert(listOf(
            t("n1", "Ava", "Night", 1, "R&B"), t("n2", "Ava", "Night", 2, "R&B"), t("n3", "Ava", "Night", 3, "R&B"), t("n4", "Ava", "Night", 4, "R&B"),
            t("d1", "Bo", "Day", 1, "R&B", feat = "Ava"), t("d2", "Bo", "Day", 2, "R&B"), t("d3", "Bo", "Day", 3, "R&B"),
            t("r1", "Cy", "Rock", 1, "Rock"), t("r2", "Cy", "Rock", 2, "Rock"),
            t("s1", "Dee", "Lone", 1, "R&B"),
        ))
    }

    private suspend fun played(id: String, vararg daysAgo: Int) {
        db.activity().addHistory(daysAgo.map { HistoryEntity(trackId = id, at = now - it * day) })
        repeat(daysAgo.size) { db.activity().countPlay(id) }
    }

    /** Waits in real time (runTest's clock would race past Room's and the debounce's real threads). */
    private suspend fun <T : Any> eventually(f: () -> T?): T =
        withContext(Dispatchers.Default) { withTimeout(5000) { var v = f(); while (v == null) { delay(10); v = f() }; v } }

    private suspend fun state(check: (LibraryState) -> Boolean = { true }): LibraryState =
        eventually { lib.state.value.takeIf { it.loaded && it.tracks.size == 10 && check(it) } }

    @Test fun withNoListeningNothingIsPretended() = runTest {
        library()
        val h = Discovery.build(state(), emptySet(), now)
        assertNull("no mix without listening", h.mix)
        assertNull(h.heavyRotation); assertTrue(h.because.isEmpty()); assertNull(h.forgotten); assertTrue(h.continueListening.isEmpty())
        assertNull("can't guess albums you'd love", h.albumsToLove)
        // the one thing it can honestly offer: songs you haven't played, said plainly
        val d = h.discover!!
        assertEquals("Songs you haven't played yet", d.reason)
        assertEquals(10, d.tracks.size)
    }

    @Test fun shelvesFollowWhatYouPlayed() = runTest {
        library()
        played("n1", 1, 2, 3); played("n2", 1, 4); played("d1", 2, 5)
        val l = state { it.history.size == 7 }
        val h = Discovery.build(l, emptySet(), now)

        assertEquals(listOf("n1", "n2", "d1"), h.heavyRotation!!.tracks.map { it.id })

        // two of Night's four songs heard: pick up at the first one not heard yet
        val r = h.continueListening.single()
        assertEquals("Night", r.album.name); assertEquals("n3", r.next.id); assertEquals(2, r.heard)

        // Ava is played most lately: songs near her (Bo shares a song with her; Dee shares the genre), not Ava herself
        val ava = h.because.first()
        assertEquals("because:Ava", ava.key); assertEquals("Because You Listened to Ava", ava.title)
        assertTrue(ava.tracks.map { it.id }.containsAll(listOf("d2", "d3")))
        assertTrue(ava.tracks.none { it.artist == "Ava" || it.id == "d1" })    // d1 was played this week
        assertTrue(ava.tracks.none { it.genre == "Rock" })
        val suggested = h.because.flatMap { it.tracks.map { t -> t.id } } + h.discover!!.tracks.map { it.id }
        assertEquals("no song suggested twice", suggested.distinct(), suggested)

        // now there is listening, so there's a mix, and discovery leans to what you play
        assertNotNull(h.mix)
        val d = h.discover!!
        assertEquals("Songs you haven't played yet, closest to what you like", d.reason)
        assertTrue(d.tracks.none { it.id in setOf("n1", "n2", "d1") })
        assertTrue("R&B first", d.tracks.indexOfFirst { it.genre == "Rock" } > d.tracks.indexOfLast { it.genre == "R&B" })
        // Lone's only song is already on a song shelf above (Because You Listened to Ava), so it isn't suggested again
        // as an album; with the song shelves hidden, it's the one album tied to what you play
        assertTrue(suggested.contains("s1"))
        assertNull("no album that only repeats a song shelf", h.albumsToLove)
        val hidden = Discovery.build(l, setOf("discover", "because:Ava", "because:Bo"), now)
        assertEquals("only albums tied to what you play", listOf("Lone"), hidden.albumsToLove!!.albums.map { it.name })
    }

    @Test fun forgottenFavoritesNeedProof() = runTest {
        library()
        db.activity().like(LikeEntity("r1", now - 60 * day)); db.activity().like(LikeEntity("s1", now - 60 * day))
        db.activity().like(LikeEntity("n4", now - 60 * day)); db.activity().like(LikeEntity("d2", now - 2 * day))   // d2: liked this week
        played("n1", 1)
        // history only reaches back one day: nothing can be called "not played in a month"
        assertNull(Discovery.build(state { it.likes.size == 4 && it.history.size == 1 }, emptySet(), now).forgotten)

        played("r2", 45)                                                  // now it reaches back 45 days
        val f = Discovery.build(state { it.history.size == 2 }, emptySet(), now).forgotten!!
        assertEquals(setOf("r1", "s1", "n4"), f.tracks.map { it.id }.toSet())
        assertEquals("Songs you love that you haven't played in a month", f.reason)
        // a favorite isn't something new, and an album with a favorite on it isn't a discovery either
        val h = Discovery.build(state { it.history.size == 2 }, emptySet(), now)
        assertTrue(h.discover!!.tracks.none { it.id in setOf("r1", "s1", "n4", "d2") })
        assertTrue(h.albumsToLove?.albums.orEmpty().none { a -> a.tracks.any { it.id in setOf("r1", "s1", "n4", "d2") } })
    }

    @Test fun skipsAndNotInterestedAreRespected() = runTest {
        library()
        repeat(4) { lib.countSkip("r2") }
        lib.countComplete("r1")
        val l = state { it.signals["r2"]?.skips == 4 }
        assertTrue(Discovery.skipsMuch(l, "r2")); assertFalse(Discovery.skipsMuch(l, "r1"))

        val h = Discovery.build(l, setOf("n1", "albums"), now)
        val ids = h.discover!!.tracks.map { it.id }
        assertFalse("skipped again and again", "r2" in ids)
        assertFalse("said Not Interested", "n1" in ids)
        assertTrue(Discovery.build(l, setOf("discover"), now).discover == null)

        // dismissals are remembered, and can be brought back
        lib.dismiss("because:Ava").join(); lib.dismiss("s1").join()
        eventually { lib.dismissed.value.takeIf { it == setOf("because:Ava", "s1") } }
        lib.undismiss("s1").join()
        eventually { lib.dismissed.value.takeIf { it == setOf("because:Ava") } }
        lib.resetDismissed().join()
        eventually { lib.dismissed.value.takeIf { it.isEmpty() } }

        // skips are this phone's own: clearing history clears them, and they never go into the synced account data
        assertFalse(lib.export().has("signals"))
        lib.clearHistory().join()
        assertTrue(eventually { lib.state.value.takeIf { it.signals.isEmpty() } }.signals.isEmpty())
    }

    @Test fun homeIsKeptReadyInTheBackground() = runTest {
        library()
        val h = eventually { lib.home.value.takeIf { it.discover != null } }
        assertEquals(10, h.discover!!.tracks.size)
    }
}
