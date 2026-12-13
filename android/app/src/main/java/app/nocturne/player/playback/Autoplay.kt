package app.nocturne.player.playback

import app.nocturne.player.data.TrackEntity

/** Picks what plays after the queue runs out (the ∞ button in Playing Next). */
object Autoplay {
    /**
     * Songs that go with [current]: first the same artist and the artists it features, then the same album
     * and genre, then whatever you play most. Nothing already in the queue, nothing unavailable.
     */
    fun suggest(current: TrackEntity, all: List<TrackEntity>, exclude: Set<String>, plays: (String) -> Int, n: Int = 10, seed: Long = System.nanoTime()): List<String> {
        val rnd = java.util.Random(seed)
        val pool = all.filter { it.id !in exclude && it.id != current.id && it.available }
        val people = (listOf(current.artist) + (current.featuring?.split(",", "&")?.map { it.trim() } ?: emptyList())).filter { it.isNotBlank() }.toSet()
        fun involves(t: TrackEntity) = t.artist in people || t.featuring?.let { f -> people.any { it in f } } == true || people.any { t.title.contains(it, ignoreCase = true) }
        val tier1 = pool.filter(::involves).shuffled(rnd)
        val tier2 = pool.filter { !involves(it) && (it.album == current.album || (current.genre != null && it.genre == current.genre)) }.shuffled(rnd)
        val tier3 = pool.filter { it !in tier1 && it !in tier2 }.sortedByDescending { plays(it.id) }
        return (tier1 + tier2 + tier3).distinctBy { it.id }.take(n).map { it.id }
    }
}
