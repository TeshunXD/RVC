package app.nocturne.player.playback

import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.util.TreeSet

/**
 * Least-recently-used eviction for the song cache, with three things the stock evictor lacks:
 *  - the limit can change while the app runs (Settings → Song cache),
 *  - the song that is playing is never evicted while it plays,
 *  - when the phone is low on storage the cache shrinks so it never fills the disk.
 * Only streamed songs live in this cache; music on the phone and imported folders are never in it.
 */
@OptIn(UnstableApi::class)
class SongCacheEvictor(limitBytes: Long, private val dir: File, private val freeSpace: (File) -> Long = { it.usableSpace }) : CacheEvictor {
    @Volatile var limitBytes: Long = limitBytes
    /** Cache key of the song playing now; its data stays put. */
    @Volatile var protectedKey: String? = null
    /** Off until the saved limit is known, so starting up never trims to the default by mistake. */
    @Volatile var active = false

    private val spans = TreeSet<CacheSpan>(compareBy<CacheSpan>({ it.lastTouchTimestamp }, { it.key }, { it.position }))
    private var total = 0L

    /** The limit actually used: the chosen one, smaller if storage is running out. */
    fun effectiveLimit(): Long = effectiveLimit(limitBytes, runCatching { freeSpace(dir) }.getOrDefault(Long.MAX_VALUE), total)

    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() {}
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) { if (length != C_LENGTH_UNSET) evict(cache, length) }
    override fun onSpanAdded(cache: Cache, span: CacheSpan) { spans.add(span); total += span.length; evict(cache, 0) }
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) { if (spans.remove(span)) total -= span.length }
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) { onSpanRemoved(cache, oldSpan); onSpanAdded(cache, newSpan) }

    /** Called by Settings after the limit changes, and by the player between songs. */
    // SimpleCache calls this evictor while holding its own lock; take the same lock from outside
    fun trim(cache: Cache) = synchronized(cache) { evict(cache, 0) }

    private fun evict(cache: Cache, incoming: Long) {
        if (!active) return
        val limit = effectiveLimit()
        val keep = protectedKey
        val it = spans.iterator()
        val victims = ArrayList<CacheSpan>()
        var size = total
        while (size + incoming > limit && it.hasNext()) {
            val s = it.next()
            if (s.key == keep) continue
            victims += s; size -= s.length
        }
        victims.forEach { s -> runCatching { cache.removeSpan(s) } }
    }

    companion object {
        private const val C_LENGTH_UNSET = -1L
        const val MB = 1024L * 1024
        /** Choices offered in Settings, in MB. */
        val CHOICES = listOf(100, 250, 500, 1000)
        const val DEFAULT_MB = 250
        /** Always leave this much free on the phone. */
        const val RESERVE = 500 * MB
        const val FLOOR = 50 * MB

        @VisibleForTesting
        fun effectiveLimit(limit: Long, free: Long, used: Long): Long {
            // what the cache may hold = what it holds now plus what's free beyond the reserve
            val room = used + (free - RESERVE)
            return minOf(limit, maxOf(FLOOR, room))
        }

        /** Remove cached songs nobody can play any more: old versions of re-mixed songs, removed songs,
         *  and the format (MP3 or FLAC) that isn't being used. Returns the bytes freed. */
        fun removeStale(cache: SimpleCache, wanted: Set<String>, playing: String?): Long {
            var freed = 0L
            for (key in cache.keys.toList()) {
                if (key in wanted || key == playing) continue
                freed += cache.getCachedSpans(key).sumOf { it.length }
                runCatching { cache.removeResource(key) }
            }
            return freed
        }
    }
}
