package app.nocturne.player

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nocturne.player.data.*
import app.nocturne.player.playback.ListenMeter
import app.nocturne.player.ui.periods
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate

/** Counting real listening, and getting it to the server exactly once however bad the connection is. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class SocialTest {
    private lateinit var db: NocturneDb
    private lateinit var dir: File
    private var user: String? = "ana"
    private val calls = ArrayList<Triple<String, String, JSONObject?>>()
    private var answer: (String, String) -> JSONObject = { _, _ -> JSONObject() }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<android.content.Context>(), NocturneDb::class.java).allowMainThreadQueries().build()
        dir = File.createTempFile("social", "").apply { delete(); mkdirs() }
    }
    @After fun tearDown() { db.close(); dir.deleteRecursively() }

    /** The app also sends by itself after a moment; here only the test does. */
    private val still = CoroutineScope(Job().apply { cancel() })
    private fun social() = Social(dir, db.playEvents(), still, { user }, { "https://site/" }) { path, method, body, _, onlyAs -> assertTrue(onlyAs == null || onlyAs == user); calls += Triple(method, path, body); answer(path, method) }
    private fun offline(): Nothing = throw Account.ApiException("Can't reach the server. Check your connection", 0)

    @Test fun playsWaitOfflineAndLeaveOnce() = runTest {
        val s = social()
        answer = { _, _ -> offline() }
        s.notePlay("t1", 1000, 30_000); s.notePlay("t2", 2000, 30_000); s.notePlay("t1", 1000, 90_000) // the same play, heard longer
        s.send()
        assertEquals(2, db.playEvents().waiting("ana", 10).size)
        // someone else on this phone: ana's plays aren't theirs
        user = "ben"; calls.clear(); answer = { _, _ -> JSONObject() }
        s.send(); assertTrue(calls.isEmpty())
        user = "ana"; s.send()
        val (method, path, body) = calls.single()
        assertEquals("POST plays", "$method $path")
        val first = body!!.getJSONArray("events").getJSONObject(0)
        assertEquals("t1", first.getString("track")); assertEquals(1000L, first.getLong("at")); assertEquals(90_000L, first.getLong("ms"))
        assertEquals(2, body.getJSONArray("events").length())
        s.send(); assertEquals(1, calls.size)
        assertTrue(db.playEvents().waiting("ana", 10).isEmpty())
    }

    @Test fun overTheDailyLimitKeepsThemSignedOutCountsNothing() = runTest {
        val s = social()
        answer = { _, _ -> throw Account.ApiException("That's enough for today", 429) }
        s.notePlay("t1", 1000, 30_000); s.send()
        assertEquals(1, db.playEvents().waiting("ana", 10).size)
        user = null; s.notePlay("t1", 5000, 30_000)
        user = "ana"; assertEquals(1, db.playEvents().waiting("ana", 10).size)
    }

    @Test fun clearingHistoryClearsBothSides() = runTest {
        val s = social()
        s.notePlay("t1", 1000, 30_000); s.clearPlays()
        assertTrue(db.playEvents().waiting("ana", 10).isEmpty())
        assertEquals("DELETE" to "plays", calls.single().let { it.first to it.second })
    }

    @Test fun publicNumbersSurviveOffline() = runTest {
        answer = { _, _ -> JSONObject("""{"days":28,"tracks":{"t1":{"plays":100,"likes":3}},"artists":{"teshun":{"listeners":2,"followers":1,"plays":100}},"chart":[{"id":"t1","plays":9}]}""") }
        social().refreshStats()
        answer = { _, _ -> offline() }
        val s = social(); s.loadSaved(); s.refreshStats()
        val x = s.stats.value!!
        fun t(id: String, source: String) = TrackEntity(id, id, id, "teshun", null, "A", false, 1000, "u", null, null, null, source, 1, null, null, 0, null, null)
        assertEquals(SongNumbers(100, 3), x.song(t("t1", "catalog"))); assertEquals(SongNumbers(0, 0), x.song(t("t9", "catalog")))
        assertNull("your own files have no public numbers", x.song(t("dev-1", "device")))
        assertEquals(2, x.artists["teshun"]!!.listeners); assertEquals(listOf("t1" to 9), x.chart)
        assertEquals("https://site/api/picture/ab", s.pictureUrl("/api/picture/ab"))
    }

    @Test fun verifiedArtistsAndAnOlderServer() = runTest {
        val old = PublicStats.parse(JSONObject("""{"tracks":{},"artists":{"teshun":{"listeners":2,"followers":1,"plays":100}}}"""))!!.artists["teshun"]!!
        assertEquals(ArtistNumbers(2, 1, 100), old); assertFalse(old.verified); assertNull(old.bio)
        val new = PublicStats.parse(JSONObject("""{"tracks":{},"artists":{"a":{"verified":true,"bio":"One\nTwo","owners":[{"username":"ana","name":"Ana","picture":null}]},"b":{"verified":true}}}"""))!!.artists
        assertTrue(new["a"]!!.verified); assertEquals("One\nTwo", new["a"]!!.bio); assertEquals(listOf(Person("ana", "Ana", null)), new["a"]!!.owners)
        assertTrue("the owner's profile is private: verified, but not by whom", new["b"]!!.verified && new["b"]!!.owners.isEmpty())
    }

    @Test fun losingAnArtistPageShowsAtOnce() = runTest {
        val s = social()
        answer = { _, path -> if (path == "stats") JSONObject("""{"tracks":{},"artists":{}}""") else JSONObject().put("n", calls.size) }
        s.page("artists/teshun/stats"); s.page("artists/mine"); s.page("me/stats?tz=0")
        val before = s.revision.value
        s.change("artists/teshun/claim", "DELETE", null, "artists/")
        assertNull(s.cached("artists/teshun/stats")); assertNull(s.cached("artists/mine")); assertNotNull(s.cached("me/stats?tz=0"))
        assertTrue("open pages load again", s.revision.value > before)
        // someone else signs in: nothing of the last account's pages stays
        s.page("artists/mine"); answer = { _, _ -> offline() }; user = null; s.userChanged(null)
        assertNull(s.cached("artists/mine"))
        // the server says no: nothing is thrown away, and the reason is passed on
        answer = { _, _ -> throw Account.ApiException("Only the artist's own account can do that", 403) }
        assertEquals(403, runCatching { s.change("artists/teshun/bio", "PUT", JSONObject().put("bio", "x"), "artists/") }.exceptionOrNull().let { (it as Account.ApiException).code })
    }

    @Test fun onlyTimeReallyHeardCounts() {
        val m = ListenMeter()
        m.tick("a", 0, 0, 1f, true)
        for (i in 1..10) m.tick("a", i * 1000L, i * 1000L, 1f, true)
        assertEquals(10_000, m.heard)
        m.tick("a", 100_000, 11_000, 1f, true); assertEquals("a jump isn't listening", 10_000, m.heard)
        m.tick("a", 100_000, 60_000, 1f, false); assertEquals("nor is a pause", 10_000, m.heard)
        m.tick("a", 102_000, 61_000, 2f, true); assertEquals(12_000, m.heard)
        m.counted(5); assertFalse(m.worthNoting())
        for (i in 1..6) m.tick("a", 102_000 + i * 1000L, 61_000 + i * 1000L, 1f, true)
        assertTrue(m.worthNoting()); assertFalse("once is enough", m.worthNoting())
        m.tick("b", 0, 70_000, 1f, true); assertEquals(0, m.heard); assertEquals(0, m.countedAt)
        assertEquals(30_000, ListenMeter.needed(200_000)); assertEquals(20_000, ListenMeter.needed(40_000))
    }

    @Test fun recapPeriods() {
        assertEquals(listOf("2027", "2027-01", "2026", "2026-12", "2026-11"), periods(LocalDate.of(2026, 11, 20), LocalDate.of(2027, 1, 3)))
    }
}
