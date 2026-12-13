package app.nocturne.player.data

import kotlin.math.ln
import kotlin.random.Random

/**
 * Recommendations built only from what is really in the library and what you really did with it:
 * plays, history, favorites, favorite artists, playlists, skips, songs heard through and replays.
 * Every shelf says why it is there. When there isn't enough to go on, a shelf is left out (or falls
 * back to plain discovery, saying so) rather than pretending to know your taste.
 */
object Discovery {
    const val DAY = 86_400_000L

    /** A shelf of songs with the reason it was made. [key] identifies it for "Not Interested". */
    data class SongShelf(val key: String, val title: String, val reason: String, val tracks: List<TrackEntity>)
    data class AlbumShelf(val key: String, val title: String, val reason: String, val albums: List<Album>)
    /** An album you started recently and didn't finish, with the song to pick up from. */
    data class Resume(val album: Album, val next: TrackEntity, val heard: Int)

    data class Home(
        val continueListening: List<Resume> = emptyList(),
        val heavyRotation: SongShelf? = null,
        val because: List<SongShelf> = emptyList(),
        val forgotten: SongShelf? = null,
        val discover: SongShelf? = null,
        val albumsToLove: AlbumShelf? = null,
        val mix: SongShelf? = null,
    )

    /** How much you seem to like a song, from everything you did with it. Can go below zero. */
    fun affinity(l: LibraryState, t: TrackEntity): Double {
        val s = l.signals[t.id]
        var a = ln(1.0 + l.plays(t.id)) * 2
        if (l.isLiked(t.id)) a += 4
        if (l.artistsOf(t).any { it in l.favArtists }) a += 2
        if (s != null) a += s.completes * 0.5 + s.replays * 1.5 - s.skips * 1.5
        return a
    }

    /** Skipped a lot and rarely heard through: keep it out of suggestions. */
    fun skipsMuch(l: LibraryState, id: String): Boolean {
        val s = l.signals[id] ?: return false
        return s.skips >= 3 && s.skips > 2 * (s.completes + l.plays(id))
    }

    private fun recentPlays(l: LibraryState, since: Long): Map<String, Int> =
        l.history.asSequence().filter { it.at >= since }.groupingBy { it.trackId }.eachCount()

    private fun lastPlayed(l: LibraryState): Map<String, Long> {
        val m = HashMap<String, Long>()
        for (h in l.history) if ((m[h.trackId] ?: 0L) < h.at) m[h.trackId] = h.at
        return m
    }

    fun build(l: LibraryState, dismissed: Set<String>, now: Long, seed: Long = now / DAY): Home {
        if (l.tracks.isEmpty()) return Home()
        val ok = { t: TrackEntity -> t.available && t.id !in dismissed && !skipsMuch(l, t.id) }
        val last = lastPlayed(l)
        val month = recentPlays(l, now - 30 * DAY)

        // Continue Listening: albums (3+ songs) you played in the last two weeks, heard at least two songs of,
        // and haven't heard all of (one song from a shuffle doesn't mean you started the album)
        val heardIds = l.plays.filterValues { it > 0 }.keys + l.history.map { it.trackId }
        val resume = l.history.asSequence().filter { it.at >= now - 14 * DAY }.mapNotNull { l.byId[it.trackId]?.album }.distinct()
            .mapNotNull { l.album(it) }.filter { it.tracks.size >= 3 && "album:${it.name}" !in dismissed }
            .mapNotNull { a ->
                val heard = a.tracks.count { it.id in heardIds }
                val next = a.tracks.firstOrNull { it.id !in heardIds && it.available } ?: return@mapNotNull null
                if (heard < 2) null else Resume(a, next, heard)
            }.take(8).toList()

        // Heavy Rotation: what you played most this month (at least twice)
        val heavy = month.filterValues { it >= 2 }.entries.sortedByDescending { it.value }
            .mapNotNull { l.byId[it.key] }.filter(ok).take(16)

        // Because You Listened To …: your two most-played artists lately, and songs near them you haven't played this week
        val seedArtists = l.history.asSequence().filter { it.at >= now - 14 * DAY }.mapNotNull { l.byId[it.trackId] }
            .groupingBy { it.artist }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(2).toList()
        val weekPlayed = recentPlays(l, now - 7 * DAY).keys
        val shown = HashSet<String>()   // a song suggested on one shelf isn't suggested again on the next
        val because = seedArtists.mapNotNull { a ->
            val near = l.similarArtists(a).map { it.name }.toSet()
            val genres = l.tracks.filter { it.artist == a }.mapNotNull { it.genre }.toSet()
            val picks = l.tracks.filter { ok(it) && it.id !in weekPlayed && it.artist != a && it.id !in shown }
                .map { t -> t to ((if (l.artistsOf(t).any { it in near }) 3.0 else 0.0) + (if (t.genre != null && t.genre in genres) 1.5 else 0.0) +
                        (if (a in l.artistsOf(t)) 2.0 else 0.0) + affinity(l, t) * 0.3) }
                .filter { it.second >= 1.5 }.sortedByDescending { it.second }.map { it.first }.take(12)
            if (picks.size < 3 || "because:$a" in dismissed) null
            else SongShelf("because:$a", "Because You Listened to $a", "Artists and sounds close to $a", picks).also { shown += picks.map { it.id } }
        }

        // Forgotten Favorites: favorites (liked over a month ago) or songs you played 3+ times, not heard for 30 days.
        // History keeps only the latest plays: a song missing from it is known to be unplayed for a month
        // only when the history we have reaches back further than a month.
        val likedAt = l.likes.associate { it.trackId to it.at }
        val historyReachesBack = (l.history.minOfOrNull { it.at } ?: now) < now - 30 * DAY
        val forgotten = l.tracks.filter { ok(it) && ((likedAt[it.id] ?: now) < now - 30 * DAY || l.plays(it.id) >= 3) }
            .filter { t -> last[t.id]?.let { it < now - 30 * DAY } ?: historyReachesBack }
            .sortedByDescending { affinity(l, it) }.take(14)
            .also { f -> if (f.size >= 3) shown += f.map { it.id } }

        // Discover Something New: songs you have never played or favorited, nearest to your taste first
        val topGenres = l.tracks.filter { l.plays(it.id) > 0 || l.isLiked(it.id) }.mapNotNull { it.genre }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(3).toSet()
        val lovedArtists = (l.favArtists + l.tracks.filter { l.plays(it.id) >= 2 || l.isLiked(it.id) }.map { it.artist }).toSet()
        val fresh = l.tracks.filter { ok(it) && l.plays(it.id) == 0 && it.id !in heardIds && !l.isLiked(it.id) && it.id !in shown }
        val personal = topGenres.isNotEmpty() || lovedArtists.isNotEmpty()
        val discover = fresh.map { t -> t to ((if (t.genre in topGenres) 2.0 else 0.0) + (if (l.artistsOf(t).any { it in lovedArtists }) 1.5 else 0.0) + Random(seed + t.id.hashCode()).nextDouble()) }
            .sortedByDescending { it.second }.map { it.first }.take(16)

        // Albums You Might Love: albums with nothing played or favorited yet, by artists or genres you play. An album whose
        // every song is already on a song shelf above (a single in Discover, say) would only repeat it, so it's left out.
        val onShelves = shown + (if ("discover" in dismissed) emptyList() else discover.map { it.id })
        val albums = if (!personal) emptyList() else l.albums.filter { a -> a.tracks.none { l.plays(it.id) > 0 || it.id in heardIds || l.isLiked(it.id) } && "album:${a.name}" !in dismissed && !a.tracks.all { it.id in onShelves } }
            .map { a -> a to ((if (a.artist in lovedArtists) 2.0 else 0.0) + (if (a.tracks.any { it.genre in topGenres }) 1.0 else 0.0)) }
            .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }.take(12)

        // Your Mix: weighted by how you react to each song; never-heard songs get a small chance so it isn't a loop
        val pool = l.tracks.filter(ok)
        val rnd = Random(seed)
        val mix = if (l.history.isEmpty() && l.likes.isEmpty()) emptyList() else pool
            .map { it to (affinity(l, it).coerceAtLeast(0.0) + 0.6) * (0.5 + rnd.nextDouble()) }
            .sortedByDescending { it.second }.map { it.first }.take(40)

        return Home(
            continueListening = resume,
            heavyRotation = heavy.takeIf { it.size >= 3 && "heavy" !in dismissed }?.let { SongShelf("heavy", "Your Heavy Rotation", "Your most-played songs this month", it) },
            because = because,
            forgotten = forgotten.takeIf { it.size >= 3 && "forgotten" !in dismissed }?.let { SongShelf("forgotten", "Forgotten Favorites", "Songs you love that you haven't played in a month", it) },
            discover = discover.takeIf { it.isNotEmpty() && "discover" !in dismissed }?.let {
                SongShelf("discover", "Discover Something New", if (personal) "Songs you haven't played yet, closest to what you like" else "Songs you haven't played yet", it)
            },
            albumsToLove = albums.takeIf { it.isNotEmpty() && "albums" !in dismissed }?.let { AlbumShelf("albums", "Albums You Might Love", "From artists and genres you play", it) },
            mix = mix.takeIf { it.size >= 5 }?.let { SongShelf("mix", "Your Mix", "Built from your plays, favorites and skips", it) },
        )
    }
}
