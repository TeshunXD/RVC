package app.nocturne.player

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.nocturne.player.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Updating the app must keep everything people have. The old database is built exactly as version 1 of the
 * app made it (from the exported schema), filled with a library, then opened by the real [NocturneDb.open]:
 * Room runs the migrations and checks the result against the latest schema, and throws if they differ.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class MigrationTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private fun schema(v: Int) = JSONObject(File("schemas/app.nocturne.player.data.NocturneDb/$v.json").readText()).getJSONObject("database")

    private fun createVersion1() {
        val file = ctx.getDatabasePath("nocturne.db"); file.parentFile?.mkdirs(); file.delete()
        val s = schema(1)
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = s.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i); val table = e.getString("tableName")
            db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            e.optJSONArray("indices")?.let { ix -> for (j in 0 until ix.length()) db.execSQL(ix.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table)) }
        }
        val setup = s.getJSONArray("setupQueries"); for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.execSQL("""INSERT INTO tracks (id, title, name, artist, featuring, album, single, durationMs, uri, losslessUri, lufs, artUri, source, trackNo, year, genre, added, lyrics, folder, available)
                      VALUES ('t1', 'Song (feat. B)', 'Song', 'A', 'B', 'Album', 0, 200000, 'https://x/t1.mp3', NULL, NULL, NULL, 'catalog', 1, '2024', 'R&B', 1, NULL, NULL, 1)""")
        db.execSQL("INSERT INTO likes (trackId, at) VALUES ('t1', 5)")
        db.execSQL("INSERT INTO playlists (id, name, description, created, pinned, image) VALUES ('p1', 'Road', 'for driving', 7, 1, NULL)")
        db.execSQL("INSERT INTO playlist_items (playlistId, position, trackId) VALUES ('p1', 0, 't1')")
        db.execSQL("INSERT INTO plays (trackId, count) VALUES ('t1', 4)")
        db.execSQL("INSERT INTO history (trackId, at) VALUES ('t1', 9)")
        db.execSQL("INSERT INTO fav_artists (name, at) VALUES ('A', 3)")
        db.execSQL("INSERT INTO folders (uri, name, added, songCount) VALUES ('content://f', 'Music', 2, 1)")
        db.version = 1
        db.close()
    }

    @Test fun everySchemaVersionHasAMigration() {
        val latest = schema(4).getInt("version")
        for (v in 1 until latest) assertTrue("no migration from version $v", NocturneDb.MIGRATIONS.any { it.startVersion == v && it.endVersion == v + 1 })
    }

    @Test fun upgradeFromVersion1KeepsTheLibraryAndAddsSignals() = runTest {
        createVersion1()
        val db = NocturneDb.open(ctx)
        try {
            // everything the person had is still there
            assertEquals(listOf("t1"), db.activity().likesNow().map { it.trackId })
            assertEquals(4, db.activity().playsNow().single().count)
            assertEquals(9L, db.activity().historyNow().single().at)
            assertEquals(listOf("A"), db.activity().favArtistsNow().map { it.name })
            val p = db.playlists().allNow().single()
            assertEquals("Road", p.name); assertEquals("for driving", p.description); assertTrue(p.pinned)
            assertEquals(listOf("t1"), db.playlists().itemsOf("p1").map { it.trackId })
            assertEquals("Song (feat. B)", db.tracks().get("t1")?.title)
            assertEquals("Music", db.folders().allNow().single().name)
            assertEquals(4, withContext(Dispatchers.IO) { db.openHelper.readableDatabase.version })

            db.artists().upsert(listOf(ArtistEntity("A", null, "About A")))
            assertEquals("About A", db.artists().all().first().single().bio)

            // and the new table works
            db.signals().ensure("t1"); db.signals().addSkip("t1", 10); db.signals().addComplete("t1")
            val sig = db.signals().all().first().single()
            assertEquals(1, sig.skips); assertEquals(1, sig.completes); assertEquals(10L, sig.lastSkip)

            db.playEvents().add(PlayEventEntity("me", "t1", 20, 30_000))
            assertEquals("t1", db.playEvents().waiting("me", 10).single().trackId)
        } finally { db.close() }
    }
}
