package app.nocturne.player.data

import java.text.Normalizer

/**
 * One search over everything the library holds: Nocturne's catalog, songs on the phone and in picked folders,
 * plus albums, artists, playlists and genres. Matching ignores case, accents and punctuation, accepts word
 * prefixes ("hurr kat"), and forgives a typo or two in longer words ("hurricane" from "huricane").
 */
object Search {
    enum class Kind { Song, Artist, Album, Playlist, Genre }

    /** Where a song plays from, in words. */
    fun sourceLabel(source: String): String = when (source) {
        "catalog" -> "Nocturne"
        "device" -> "On this phone"
        "folder", "imported" -> "Your files"
        else -> source
    }

    data class Results(
        val query: String = "",
        val songs: List<TrackEntity> = emptyList(),
        val artists: List<Artist> = emptyList(),
        val albums: List<Album> = emptyList(),
        val playlists: List<Playlist> = emptyList(),
        val genres: List<String> = emptyList(),
        /** Song id → the other sources the same recording is also in (shown once, from the best source). */
        val alsoIn: Map<String, List<String>> = emptyMap(),
        /** Names that complete what you typed, for the suggestion rows. */
        val suggestions: List<Pair<Kind, String>> = emptyList(),
    ) { val isEmpty get() = songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty() && genres.isEmpty() }

    private val marks = Regex("\\p{M}+")
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")
    fun norm(s: String): String = nonWord.replace(marks.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), ""), " ").trim()
    private fun words(s: String) = norm(s).split(' ').filter { it.isNotEmpty() }

    /** Edit distance with swaps counted as one (so "teh" is one off "the"); stops early past [max]. */
    fun distance(a: String, b: String, max: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > max) return max + 1
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            var rowMin = Int.MAX_VALUE
            for (j in 1..b.length) {
                val c = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + c)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, d[i - 2][j - 2] + 1)
                d[i][j] = v; rowMin = minOf(rowMin, v)
            }
            if (rowMin > max) return max + 1
        }
        return d[a.length][b.length]
    }

    private fun allowed(w: String) = when { w.length >= 8 -> 2; w.length >= 4 -> 1; else -> 0 }

    /** How well one query word fits one text word: 0 = not at all. */
    private fun wordScore(q: String, w: String): Double = when {
        w == q -> 1.0
        w.startsWith(q) -> 0.85
        q.length >= 3 && w.contains(q) -> 0.5
        // a typo in a whole word, or in the start of a word you're still typing
        allowed(q) > 0 && (distance(q, w, allowed(q)) <= allowed(q) ||
            w.length > q.length && distance(q, w.take(q.length), allowed(q)) <= allowed(q)) -> 0.6
        else -> 0.0
    }

    /** How well the query fits a piece of text; every query word has to fit some word. 0 = no match. */
    fun score(query: String, text: String?): Double {
        if (text.isNullOrBlank()) return 0.0
        val qs = words(query); if (qs.isEmpty()) return 0.0
        val n = norm(text)
        val nq = qs.joinToString(" ")
        if (n == nq) return 3.0
        if (n.startsWith(nq)) return 2.4
        val ws = n.split(' ')
        var total = 0.0
        for (q in qs) { val best = ws.maxOf { wordScore(q, it) }; if (best == 0.0) return 0.0; total += best }
        return 1.0 + total / qs.size
    }

    /** The same recording from two places: same name and main artist once accents, case and punctuation go. */
    fun recordingKey(t: TrackEntity) = norm(t.name) + "|" + norm(t.artist)

    /** Which copy of a recording to show: one that plays without a connection first, then the one you play. */
    private fun better(l: LibraryState, a: TrackEntity, b: TrackEntity): TrackEntity {
        val la = a.source != "catalog"; val lb = b.source != "catalog"
        if (la != lb) return if (la) a else b
        return if (l.plays(b.id) > l.plays(a.id)) b else a
    }

    fun run(l: LibraryState, query: String, now: Long = System.currentTimeMillis()): Results {
        if (norm(query).isEmpty()) return Results(query)
        val recent = l.history.asSequence().filter { it.at > now - 30 * Discovery.DAY }.map { it.trackId }.toSet()

        // songs: title counts most, then artist/featuring/album, then genre; lyrics only for longer queries, exact words
        val scored = l.tracks.mapNotNull { t ->
            val s = maxOf(score(query, t.title) * 1.3, score(query, t.artist), score(query, t.featuring), score(query, t.album) * 0.9, score(query, t.genre) * 0.6,
                score(query, "${t.title} ${t.artist}"),
                if (query.trim().length > 3 && t.lyrics != null && norm(t.lyrics).contains(norm(query))) 1.2 else 0.0)
            if (s == 0.0) null else t to s + minOf(l.plays(t.id), 30) / 60.0 + (if (t.id in recent) 0.3 else 0.0) + (if (l.isLiked(t.id)) 0.3 else 0.0)
        }
        val groups = scored.groupBy { recordingKey(it.first) }
        val alsoIn = HashMap<String, List<String>>()
        val songs = groups.values.map { g ->
            val best = g.map { it.first }.reduce { a, b -> better(l, a, b) }
            val others = g.map { it.first }.filter { it.id != best.id }.map { sourceLabel(it.source) }.distinct().filter { it != sourceLabel(best.source) }
            if (others.isNotEmpty()) alsoIn[best.id] = others
            best to g.maxOf { it.second }
        }.sortedByDescending { it.second }.map { it.first }

        val artists = l.artists.map { it to score(query, it.name) }.filter { it.second > 0 }
            .sortedByDescending { it.second + minOf(it.first.mainCount, 20) / 40.0 }.map { it.first }
        val albums = l.albums.map { it to maxOf(score(query, it.name) * 1.1, score(query, it.artist) * 0.8) }.filter { it.second > 0 }
            .sortedByDescending { it.second }.map { it.first }
        val playlists = l.playlists.filter { score(query, it.p.name) > 0 }
        val genres = l.genres.filter { score(query, it) > 0 }

        val nq = norm(query)
        val suggestions = (artists.map { Kind.Artist to it.name } + albums.map { Kind.Album to it.name } + songs.map { Kind.Song to it.title })
            .filter { norm(it.second).startsWith(nq) && norm(it.second) != nq }.distinctBy { norm(it.second) }.take(4)
        return Results(query, songs, artists, albums, playlists, genres, alsoIn, suggestions)
    }
}
