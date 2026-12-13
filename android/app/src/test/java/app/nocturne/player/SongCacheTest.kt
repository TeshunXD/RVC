package app.nocturne.player

import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.SimpleCache
import androidx.test.core.app.ApplicationProvider
import app.nocturne.player.playback.SongCacheEvictor
import app.nocturne.player.playback.SongCacheEvictor.Companion.MB
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SongCacheTest {
    private lateinit var dir: File
    private lateinit var cache: SimpleCache
    private var free = Long.MAX_VALUE / 4
    private lateinit var ev: SongCacheEvictor

    @Before fun setUp() {
        dir = File.createTempFile("nocturne", "cache").apply { delete(); mkdirs() }
        ev = SongCacheEvictor(10 * MB, dir) { free }.apply { active = true }
        cache = SimpleCache(dir, ev, StandaloneDatabaseProvider(ApplicationProvider.getApplicationContext()))
    }
    @After fun tearDown() { cache.release(); dir.deleteRecursively() }

    private fun put(key: String, bytes: Long) {
        val hole = cache.startReadWrite(key, 0, bytes)
        val f = cache.startFile(key, 0, bytes)
        f.outputStream().use { o -> val buf = ByteArray(64 * 1024); var left = bytes; while (left > 0) { val n = minOf(left, buf.size.toLong()).toInt(); o.write(buf, 0, n); left -= n } }
        cache.commitFile(f, bytes)
        cache.releaseHoleSpan(hole)
        Thread.sleep(5) // distinct "last used" times
    }

    @Test fun oldestGoFirstButNeverThePlayingSong() {
        put("a", 4 * MB); put("b", 4 * MB)
        ev.protectedKey = "a"           // a is playing
        put("c", 4 * MB)                // 12 MB > 10 MB: b goes, a is protected even though it's oldest
        assertTrue(cache.getCachedBytes("a", 0, 4 * MB) == 4 * MB)
        assertEquals(0, cache.getCachedBytes("b", 0, 4 * MB).coerceAtLeast(0))
        assertEquals(4 * MB, cache.getCachedBytes("c", 0, 4 * MB))
        assertTrue(cache.cacheSpace <= 10 * MB)
    }

    @Test fun smallerLimitTrimsRightAway() {
        put("a", 3 * MB); put("b", 3 * MB); put("c", 3 * MB)
        ev.limitBytes = 4 * MB; ev.trim(cache)
        assertTrue(cache.cacheSpace <= 4 * MB)
        assertEquals(3 * MB, cache.getCachedBytes("c", 0, 3 * MB)) // newest kept
    }

    @Test fun lowStorageShrinksTheCache() {
        put("a", 4 * MB); put("b", 4 * MB)
        free = SongCacheEvictor.RESERVE - 2 * MB   // the phone is nearly full, but 8 MB is under the 50 MB floor
        ev.trim(cache)
        assertEquals(8 * MB, cache.cacheSpace)
        // pure rule: never below the floor, never above the chosen limit
        assertEquals(SongCacheEvictor.FLOOR, SongCacheEvictor.effectiveLimit(250 * MB, 0, 0))
        assertEquals(250 * MB, SongCacheEvictor.effectiveLimit(250 * MB, 10_000 * MB, 0))
        // 200 MB cached, 600 MB free, 500 MB must stay free: the cache may hold 300 MB
        assertEquals(300 * MB, SongCacheEvictor.effectiveLimit(1000 * MB, 600 * MB, 200 * MB))
        // nearly full phone with a big cache: it shrinks
        assertEquals(198 * MB, SongCacheEvictor.effectiveLimit(1000 * MB, SongCacheEvictor.RESERVE - 2 * MB, 200 * MB))
    }

    @Test fun staleCopiesAreRemoved() {
        put("https://x/song.mp3?v=old", 2 * MB); put("https://x/song.mp3?v=new", 2 * MB); put("https://x/playing.flac?v=1", 1 * MB)
        val freed = SongCacheEvictor.removeStale(cache, setOf("https://x/song.mp3?v=new"), playing = "https://x/playing.flac?v=1")
        assertEquals(2 * MB, freed)
        assertEquals(setOf("https://x/song.mp3?v=new", "https://x/playing.flac?v=1"), cache.keys)
    }
}
