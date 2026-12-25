package app.nocturne.player

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nocturne.player.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ServerSocket
import kotlin.concurrent.thread

/** New songs must appear, and removed ones go, without restarting the app; a bad answer must change nothing. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class CatalogRefreshTest {
    private fun list(vararg ids: String) =
        """{"tracks":[${ids.joinToString(",") { """{"id":"$it","title":"$it","album":"A","src":"../Music/$it.mp3"}""" }}],"artists":{},"albums":{}}"""

    @Test fun reopeningTheAppPicksUpNewSongs() = runBlocking {
        var body = list("old")
        var hits = 0
        val server = ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { s ->
                    val r = s.getInputStream().bufferedReader(); while (!r.readLine().isNullOrEmpty()) Unit
                    hits++
                    val b = body.toByteArray()
                    s.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush() }
                }
            }
        }
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, NocturneDb::class.java).allowMainThreadQueries().build()
        try {
            val c = Catalog(ctx, db, "http://127.0.0.1:${server.localPort}/player/library.json", "http://127.0.0.1:${server.localPort}/live")
            android.os.SystemClock.setCurrentTimeMillis(1000)
            assertTrue(c.refresh())
            assertNotNull(db.tracks().get("old"))

            body = list("new")
            assertTrue(c.fetch(60_000)); assertEquals("a moment ago is recent enough", 1, hits)
            assertTrue(c.fetch())
            assertNotNull(db.tracks().get("new")); assertNull(db.tracks().get("old"))

            body = "not a list"
            assertFalse(c.fetch())
            assertNotNull(db.tracks().get("new"))
            c.loadCached()
            assertNotNull("the saved copy is still the good one", db.tracks().get("new"))
        } finally { server.close(); db.close() }
    }

    /** The CDN keeps an old copy for minutes: the live list must win, and the old copy must never undo it. */
    @Test fun theLiveListBeatsTheOldCdnCopy() = runBlocking {
        var liveUp = true
        val server = ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { s ->
                    val r = s.getInputStream().bufferedReader(); val path = r.readLine(); while (!r.readLine().isNullOrEmpty()) Unit
                    val isLive = "/live" in path
                    val b = (if (isLive) (if (liveUp) list("old", "new") else "{\"message\":\"rate limit\"}") else list("old")).toByteArray()
                    s.getOutputStream().apply { write("HTTP/1.1 ${if (isLive && !liveUp) "403 Forbidden" else "200 OK"}\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush() }
                }
            }
        }
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, NocturneDb::class.java).allowMainThreadQueries().build()
        try {
            val c = Catalog(ctx, db, "http://127.0.0.1:${server.localPort}/cdn", "http://127.0.0.1:${server.localPort}/live")
            android.os.SystemClock.setCurrentTimeMillis(1000)
            liveUp = false
            assertTrue(c.fetch()); assertFalse(c.live)
            assertNotNull("the CDN still works as a backup", db.tracks().get("old")); assertNull(db.tracks().get("new"))
            liveUp = true
            assertTrue(c.fetch()); assertTrue(c.live)
            assertNotNull(db.tracks().get("new"))
            liveUp = false
            assertTrue(c.fetch())
            assertNotNull("an older CDN copy doesn't take it away", db.tracks().get("new"))
        } finally { server.close(); db.close() }
    }
}
