package app.nocturne.player.data

/** The sort orders the library pages offer. Recently Played and Most Played come from your real history. */
object LibrarySort {
    val SONGS = listOf("Recently Added", "Recently Played", "Most Played", "Title", "Artist", "Album", "Release Date")
    val ALBUMS = listOf("Recently Added", "Recently Played", "Most Played", "Title", "Artist", "Release Date")
    val ARTISTS = listOf("Name", "Recently Played", "Most Played", "Most Songs")

    private fun lastPlayed(l: LibraryState): Map<String, Long> {
        val m = HashMap<String, Long>()
        for (h in l.history) if ((m[h.trackId] ?: 0L) < h.at) m[h.trackId] = h.at
        return m
    }
    private fun year(t: TrackEntity) = t.year?.take(4)?.toIntOrNull() ?: 0

    fun songs(l: LibraryState, by: String): List<TrackEntity> = when (by) {
        "Recently Played" -> lastPlayed(l).let { m -> l.tracks.sortedWith(compareByDescending<TrackEntity> { m[it.id] ?: 0L }.thenBy { it.title.lowercase() }) }
        "Most Played" -> l.tracks.sortedWith(compareByDescending<TrackEntity> { l.plays(it.id) }.thenBy { it.title.lowercase() })
        "Title" -> l.tracks.sortedBy { it.title.lowercase() }
        "Artist" -> l.tracks.sortedWith(compareBy({ it.artist.lowercase() }, { it.album.lowercase() }, { it.trackNo ?: 999 }))
        "Album" -> l.tracks.sortedWith(compareBy({ it.album.lowercase() }, { it.trackNo ?: 999 }))
        "Release Date" -> l.tracks.sortedWith(compareByDescending<TrackEntity> { year(it) }.thenByDescending { it.added })
        else -> l.tracks.sortedByDescending { it.added }
    }

    fun albums(l: LibraryState, by: String): List<Album> = when (by) {
        "Recently Played" -> lastPlayed(l).let { m -> l.albums.sortedByDescending { a -> a.tracks.maxOf { m[it.id] ?: 0L } } }
        "Most Played" -> l.albums.sortedByDescending { a -> a.tracks.sumOf { l.plays(it.id) } }
        "Title" -> l.albums
        "Artist" -> l.albums.sortedBy { it.artist.lowercase() }
        "Release Date" -> l.albums.sortedWith(compareByDescending<Album> { a -> a.tracks.maxOf { year(it) } }.thenByDescending { it.added })
        else -> l.albumsByAdded()
    }

    fun artists(l: LibraryState, by: String): List<Artist> = when (by) {
        "Recently Played" -> lastPlayed(l).let { m -> l.artists.sortedByDescending { a -> a.tracks.maxOf { m[it.id] ?: 0L } } }
        "Most Played" -> l.artists.sortedByDescending { a -> a.tracks.sumOf { l.plays(it.id) } }
        "Most Songs" -> l.artists.sortedByDescending { it.tracks.size }
        else -> l.artists.sortedBy { it.name.lowercase() }
    }
}
