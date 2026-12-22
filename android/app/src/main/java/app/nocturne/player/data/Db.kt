package app.nocturne.player.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Everything Nocturne knows about your music and what you do with it.
 *
 * Songs come from three places ([TrackEntity.source]):
 *  - "catalog": the Nocturne library (streamed, never bundled into the APK)
 *  - "device":  songs already on the phone (MediaStore), played in place
 *  - "folder":  songs in folders you picked (Storage Access Framework), played in place;
 *               "imported" songs moved over from the old app live in the app's own storage.
 * Song ids match the website's (catalog ids, "dev-<MediaStore id>", "imp-…"), so playlists,
 * likes and history sync between the two.
 */
@Entity(tableName = "tracks", indices = [Index("album"), Index("artist"), Index("source")])
data class TrackEntity(
    @PrimaryKey val id: String,
    val title: String,
    val name: String,              // title without "(feat. …)"
    val artist: String,
    val featuring: String?,
    val album: String,
    val single: Boolean,
    val durationMs: Long,
    val uri: String,               // what plays: https URL (catalog MP3) or content:// / file://
    val losslessUri: String?,      // FLAC, when there is one
    val lufs: Double?,
    val artUri: String?,
    val source: String,
    val trackNo: Int?,
    val year: String?,
    val genre: String?,
    val added: Long,               // epoch ms
    val lyrics: String?,           // LRC or plain text that ships with the song
    val folder: String?,           // the picked folder it came from
    val available: Boolean = true, // false when the file was moved or deleted
)

@Entity(tableName = "artists")
data class ArtistEntity(@PrimaryKey val name: String, val imageUrl: String?, val bio: String? = null)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val created: Long,
    val pinned: Boolean = false,
    val image: String? = null,     // data: URL (same as the website) or content://
)

@Entity(tableName = "playlist_items", primaryKeys = ["playlistId", "position"], indices = [Index("playlistId")])
data class PlaylistItem(val playlistId: String, val position: Int, val trackId: String)

@Entity(tableName = "likes")
data class LikeEntity(@PrimaryKey val trackId: String, val at: Long)

@Entity(tableName = "plays")
data class PlayCountEntity(@PrimaryKey val trackId: String, val count: Int)

@Entity(tableName = "history", indices = [Index("at")])
data class HistoryEntity(@PrimaryKey(autoGenerate = true) val rowId: Long = 0, val trackId: String, val at: Long)

@Entity(tableName = "fav_artists")
data class FavArtistEntity(@PrimaryKey val name: String, val at: Long)

/** How you react to a song beyond play counts: skipped early, played to the end, played again.
 *  Kept on this phone only (the website's account format has no place for it). */
@Entity(tableName = "signals")
data class SignalEntity(
    @PrimaryKey val trackId: String,
    val skips: Int = 0,
    val completes: Int = 0,
    val replays: Int = 0,
    val lastSkip: Long = 0,
)

/** A play waiting to be counted on the server. Kept per account until it arrives, however long the phone is offline. */
@Entity(tableName = "play_events", primaryKeys = ["username", "at", "trackId"])
data class PlayEventEntity(val username: String, val trackId: String, val at: Long, val ms: Long)

/** A folder you picked; we keep its persisted read permission. */
@Entity(tableName = "folders")
data class FolderEntity(@PrimaryKey val uri: String, val name: String, val added: Long, val songCount: Int = 0)

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks WHERE available = 1 ORDER BY album, trackNo, title")
    fun all(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun get(id: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun getMany(ids: List<String>): List<TrackEntity>

    @Query("SELECT id FROM tracks WHERE source = :source")
    suspend fun idsFrom(source: String): List<String>

    @Upsert suspend fun upsert(tracks: List<TrackEntity>)

    @Query("DELETE FROM tracks WHERE source = :source AND id NOT IN (:keep)")
    suspend fun deleteMissing(source: String, keep: List<String>)

    @Query("DELETE FROM tracks WHERE folder = :folder")
    suspend fun deleteFolder(folder: String)

    @Query("UPDATE tracks SET available = :available WHERE id = :id")
    suspend fun setAvailable(id: String, available: Boolean)

    @Query("DELETE FROM tracks WHERE source = :source")
    suspend fun deleteSource(source: String)
}

@Dao
interface ArtistDao {
    @Query("SELECT * FROM artists") fun all(): Flow<List<ArtistEntity>>
    @Upsert suspend fun upsert(a: List<ArtistEntity>)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY pinned DESC, created DESC") fun all(): Flow<List<PlaylistEntity>>
    @Query("SELECT * FROM playlists") suspend fun allNow(): List<PlaylistEntity>
    @Query("SELECT * FROM playlist_items ORDER BY playlistId, position") fun items(): Flow<List<PlaylistItem>>
    @Query("SELECT * FROM playlist_items WHERE playlistId = :id ORDER BY position") suspend fun itemsOf(id: String): List<PlaylistItem>
    @Upsert suspend fun upsert(p: PlaylistEntity)
    @Query("DELETE FROM playlists WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM playlist_items WHERE playlistId = :id") suspend fun clearItems(id: String)
    @Insert suspend fun insertItems(items: List<PlaylistItem>)

    @Transaction
    suspend fun setItems(id: String, trackIds: List<String>) {
        clearItems(id)
        insertItems(trackIds.mapIndexed { i, t -> PlaylistItem(id, i, t) })
    }
}

@Dao
interface ActivityDao {
    @Query("SELECT * FROM likes ORDER BY at DESC") fun likes(): Flow<List<LikeEntity>>
    @Query("SELECT * FROM likes") suspend fun likesNow(): List<LikeEntity>
    @Upsert suspend fun like(l: LikeEntity)
    @Query("DELETE FROM likes WHERE trackId = :id") suspend fun unlike(id: String)

    @Query("SELECT * FROM plays") fun plays(): Flow<List<PlayCountEntity>>
    @Query("SELECT * FROM plays") suspend fun playsNow(): List<PlayCountEntity>
    @Upsert suspend fun setPlays(p: List<PlayCountEntity>)
    @Query("INSERT OR REPLACE INTO plays (trackId, count) VALUES (:id, COALESCE((SELECT count FROM plays WHERE trackId = :id), 0) + 1)")
    suspend fun countPlay(id: String)

    @Query("SELECT * FROM history ORDER BY at DESC LIMIT 300") fun history(): Flow<List<HistoryEntity>>
    @Query("SELECT * FROM history ORDER BY at DESC LIMIT 300") suspend fun historyNow(): List<HistoryEntity>
    @Insert suspend fun addHistory(h: List<HistoryEntity>)
    @Query("DELETE FROM history WHERE rowId NOT IN (SELECT rowId FROM history ORDER BY at DESC LIMIT 300)") suspend fun trimHistory()

    @Query("SELECT * FROM fav_artists ORDER BY at DESC") fun favArtists(): Flow<List<FavArtistEntity>>
    @Query("SELECT * FROM fav_artists") suspend fun favArtistsNow(): List<FavArtistEntity>
    @Upsert suspend fun fav(f: FavArtistEntity)
    @Query("DELETE FROM fav_artists WHERE name = :name") suspend fun unfav(name: String)

    @Query("DELETE FROM likes") suspend fun clearLikes()
    @Query("DELETE FROM plays") suspend fun clearPlays()
    @Query("DELETE FROM history") suspend fun clearHistory()
    @Query("DELETE FROM fav_artists") suspend fun clearFavArtists()
}

@Dao
interface SignalDao {
    @Query("SELECT * FROM signals") fun all(): Flow<List<SignalEntity>>
    @Query("INSERT OR IGNORE INTO signals (trackId, skips, completes, replays, lastSkip) VALUES (:id, 0, 0, 0, 0)") suspend fun ensure(id: String)
    @Query("UPDATE signals SET skips = skips + 1, lastSkip = :at WHERE trackId = :id") suspend fun addSkip(id: String, at: Long)
    @Query("UPDATE signals SET completes = completes + 1 WHERE trackId = :id") suspend fun addComplete(id: String)
    @Query("UPDATE signals SET replays = replays + 1 WHERE trackId = :id") suspend fun addReplay(id: String)
    @Query("DELETE FROM signals") suspend fun clear()
}

@Dao
interface PlayEventDao {
    @Query("SELECT * FROM play_events WHERE username = :user ORDER BY at LIMIT :n") suspend fun waiting(user: String, n: Int): List<PlayEventEntity>
    @Query("SELECT ms FROM play_events WHERE username = :user AND at = :at AND trackId = :id") suspend fun heard(user: String, at: Long, id: String): Long?
    @Upsert suspend fun put(e: PlayEventEntity)
    /** The same play again only raises the time heard. */
    @Transaction suspend fun add(e: PlayEventEntity) { if ((heard(e.username, e.at, e.trackId) ?: -1) < e.ms) put(e) }
    /** The server has it, unless more was heard meanwhile. */
    @Query("DELETE FROM play_events WHERE username = :user AND at = :at AND trackId = :id AND ms <= :ms") suspend fun sent(user: String, id: String, at: Long, ms: Long)
    @Query("DELETE FROM play_events WHERE username = :user") suspend fun clear(user: String)
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY added") fun all(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM folders") suspend fun allNow(): List<FolderEntity>
    @Upsert suspend fun upsert(f: FolderEntity)
    @Query("DELETE FROM folders WHERE uri = :uri") suspend fun delete(uri: String)
}

@Database(
    entities = [TrackEntity::class, ArtistEntity::class, PlaylistEntity::class, PlaylistItem::class, LikeEntity::class,
        PlayCountEntity::class, HistoryEntity::class, FavArtistEntity::class, FolderEntity::class, SignalEntity::class, PlayEventEntity::class],
    version = 4,
    exportSchema = true,
)
abstract class NocturneDb : RoomDatabase() {
    abstract fun tracks(): TrackDao
    abstract fun artists(): ArtistDao
    abstract fun playlists(): PlaylistDao
    abstract fun activity(): ActivityDao
    abstract fun folders(): FolderDao
    abstract fun signals(): SignalDao
    abstract fun playEvents(): PlayEventDao

    companion object {
        /**
         * Every schema change ships a Migration here (never fallbackToDestructiveMigration:
         * an update must not erase playlists, likes or history). Schemas are exported to
         * app/schemas so each migration can be tested against the real old schema.
         */
        /** 1 → 2: listening signals for recommendations. Only adds a table; nothing existing is touched. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `signals` (`trackId` TEXT NOT NULL, `skips` INTEGER NOT NULL, `completes` INTEGER NOT NULL, " +
                    "`replays` INTEGER NOT NULL, `lastSkip` INTEGER NOT NULL, PRIMARY KEY(`trackId`))")
            }
        }

        /** 2 → 3: artist bios. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("ALTER TABLE `artists` ADD COLUMN `bio` TEXT")
        }

        /** 3 → 4: plays on their way to the server. Only adds a table. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) =
                db.execSQL("CREATE TABLE IF NOT EXISTS `play_events` (`username` TEXT NOT NULL, `trackId` TEXT NOT NULL, `at` INTEGER NOT NULL, `ms` INTEGER NOT NULL, PRIMARY KEY(`username`, `at`, `trackId`))")
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)

        fun open(ctx: Context): NocturneDb =
            Room.databaseBuilder(ctx, NocturneDb::class.java, "nocturne.db")
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
