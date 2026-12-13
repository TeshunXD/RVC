package app.nocturne.player

import androidx.media3.common.Player
import app.nocturne.player.data.*
import app.nocturne.player.playback.Signals
import org.junit.Assert.*
import org.junit.Test

/** Plain logic, no Android needed: search matching, the library's sort orders, and telling skips from listens. */
class SearchSortSignalsTest {
    private fun t(id: String, title: String, artist: String, album: String, source: String = "catalog", genre: String? = null,
                  year: String? = null, added: Long = 0, no: Int = 1, lyrics: String? = null) =
        TrackEntity(id, title, title.substringBefore(" (feat."), artist, null, album, false, 180_000, "u/$id", null, null, null, source, no, year, genre, added, lyrics, null)

    private fun state(tracks: List<TrackEntity>, plays: Map<String, Int> = emptyMap(), history: List<HistoryEntity> = emptyList()): LibraryState {
        val albums = tracks.groupBy { it.album }.map { (n, ts) -> Album(n, ts.first().artist, false, ts.sortedBy { it.trackNo }, null, ts.maxOf { it.added }, ts.first().source) }.sortedBy { it.name.lowercase() }
        val artists = tracks.groupBy { it.artist }.map { (n, ts) -> Artist(n, null, ts, ts.size) }
        return LibraryState(tracks, tracks.associateBy { it.id }, albums, artists, plays = plays, history = history, loaded = true)
    }

    private val lib = listOf(
        t("hk", "Hurricane Katrina", "Choz1n", "Halftone", genre = "Hip-Hop", year = "2025", added = 5, no = 9),
        t("dv", "Déjà Vu", "Choz1n", "Halftone", genre = "Hip-Hop", year = "2025", added = 4, no = 1),
        t("br", "Breathe", "teshun", "Breathe", genre = "R&B", year = "2024", added = 9, lyrics = "and I can finally breathe again"),
        t("br-dev", "Breathe", "Teshun", "Breathe", source = "device", added = 1),     // the same recording, on the phone
        t("hz", "Hertz (feat. Gage)", "Choz1n", "Halftone", genre = "Hip-Hop", year = "2025", added = 7, no = 8),
    )

    // ---------------------------------------------------------------- search
    @Test fun typosAccentsAndPrefixesStillFind() {
        val l = state(lib)
        assertEquals("hk", Search.run(l, "huricane").songs.first().id)            // a typo
        assertEquals("hk", Search.run(l, "hurr kat").songs.first().id)            // two word starts
        assertEquals("dv", Search.run(l, "deja vu").songs.first().id)             // no accents typed
        assertEquals("dv", Search.run(l, "DÉJÀ").songs.first().id)
        assertTrue(Search.run(l, "zzzz").isEmpty)
        assertTrue("short words must match exactly", Search.run(l, "hx").songs.isEmpty())
        assertEquals(listOf("Choz1n"), Search.run(l, "choz").artists.map { it.name })
        assertEquals(listOf("Halftone"), Search.run(l, "halftone").albums.map { it.name })
        assertEquals(listOf("Hip-Hop"), Search.run(l, "hip hop").genres)
    }

    @Test fun oneResultPerRecordingFromTheBestPlace() {
        val r = Search.run(state(lib), "breathe")
        val breathe = r.songs.filter { it.name == "Breathe" }
        assertEquals("shown once", 1, breathe.size)
        assertEquals("the copy that plays without a connection", "br-dev", breathe.single().id)
        assertEquals(listOf("Nocturne"), r.alsoIn["br-dev"])
        assertEquals("On this phone", Search.sourceLabel("device"))
    }

    @Test fun lyricsAndSuggestionsAndRanking() {
        val l = state(lib, plays = mapOf("hz" to 30))
        assertTrue(Search.run(l, "finally breathe").songs.any { it.name == "Breathe" })
        val sug = Search.run(l, "hur").suggestions
        assertTrue(sug.contains(Search.Kind.Song to "Hurricane Katrina"))
        // equal matches: the one you play more comes first
        assertEquals("hz", Search.run(l, "choz1n").songs.first().id)
        assertEquals("results say which query they answer", "hur", Search.run(l, "hur").query)
    }

    @Test fun distanceCountsSwapsAsOne() {
        assertEquals(1, Search.distance("teh", "the", 2))
        assertEquals(1, Search.distance("huricane", "hurricane", 2))
        assertTrue(Search.distance("abc", "xyz", 1) > 1)
        assertEquals("deja vu", Search.norm("  Déjà-Vu!! "))
    }

    // ---------------------------------------------------------------- library sorts
    @Test fun sortOrders() {
        val h = listOf(HistoryEntity(trackId = "dv", at = 50), HistoryEntity(trackId = "br", at = 90), HistoryEntity(trackId = "dv", at = 10))
        val l = state(lib.filter { it.source == "catalog" }, plays = mapOf("dv" to 5, "br" to 2), history = h)
        assertEquals(listOf("br", "hz", "hk", "dv"), LibrarySort.songs(l, "Recently Added").map { it.id })
        assertEquals(listOf("br", "dv"), LibrarySort.songs(l, "Recently Played").map { it.id }.take(2))
        assertEquals(listOf("dv", "br"), LibrarySort.songs(l, "Most Played").map { it.id }.take(2))
        assertEquals(listOf("dv", "hz", "hk"), LibrarySort.songs(l, "Album").map { it.id }.drop(1))     // Halftone in track order
        assertEquals("br", LibrarySort.songs(l, "Release Date").last().id)                            // 2024 after 2025
        assertEquals(listOf("Breathe", "Halftone"), LibrarySort.albums(l, "Recently Played").map { it.name })
        assertEquals(listOf("Halftone", "Breathe"), LibrarySort.albums(l, "Most Played").map { it.name })
        assertEquals(listOf("Choz1n", "teshun"), LibrarySort.artists(l, "Most Songs").map { it.name })
        assertEquals(listOf("teshun", "Choz1n"), LibrarySort.artists(l, "Recently Played").map { it.name })
        for (o in LibrarySort.SONGS) assertEquals(4, LibrarySort.songs(l, o).size)
    }

    // ---------------------------------------------------------------- skips
    @Test fun skipsAreOnlyEarlyMovesOnward() {
        val seek = Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
        assertEquals(Signals.Kind.SKIP, Signals.classify(seek, "a", "b", 8_000, 200_000, counted = false))
        assertEquals("heard long enough to count", Signals.Kind.NONE, Signals.classify(seek, "a", "b", 40_000, 200_000, counted = true))
        assertEquals("Previous isn't a no", Signals.Kind.NONE, Signals.classify(seek, "a", "b", 2_000, 200_000, counted = false, wentBack = true))
        assertEquals("short song: half of it", Signals.Kind.NONE, Signals.classify(seek, "a", "b", 25_000, 40_000, counted = false))
        assertEquals(Signals.Kind.COMPLETE, Signals.classify(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, "a", "b", 199_000, 200_000, counted = true))
        assertEquals(Signals.Kind.REPLAY, Signals.classify(Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT, "a", "a", 199_000, 200_000, counted = true))
        assertEquals("a new list isn't a skip", Signals.Kind.NONE, Signals.classify(Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, "a", "b", 1_000, 200_000, counted = false))
        assertEquals(Signals.Kind.NONE, Signals.classify(seek, null, "b", 0, 0, counted = false))
    }
}
