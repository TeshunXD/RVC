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
data class ArtistEntity(@PrimaryKey val name: String, val imageUrl: String?)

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
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY added") fun all(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM folders") suspend fun allNow(): List<FolderEntity>
    @Upsert suspend fun upsert(f: FolderEntity)
    @Query("DELETE FROM folders WHERE uri = :uri") suspend fun delete(uri: String)
}

@Database(
    entities = [TrackEntity::class, ArtistEntity::class, PlaylistEntity::class, PlaylistItem::class, LikeEntity::class,
        PlayCountEntity::class, HistoryEntity::class, FavArtistEntity::class, FolderEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class NocturneDb : RoomDatabase() {
    abstract fun tracks(): TrackDao
    abstract fun artists(): ArtistDao
    abstract fun playlists(): PlaylistDao
    abstract fun activity(): ActivityDao
    abstract fun folders(): FolderDao

    companion object {
        /**
         * Every schema change ships a Migration here (never fallbackToDestructiveMigration:
         * an update must not erase playlists, likes or history). Schemas are exported to
         * app/schemas so each migration can be tested against the real old schema.
         */
        val MIGRATIONS: Array<Migration> = arrayOf()

        fun open(ctx: Context): NocturneDb =
            Room.databaseBuilder(ctx, NocturneDb::class.java, "nocturne.db")
                .addMigrations(*MIGRATIONS)
                .build()
    }
}

@Suppress("unused")
private val exampleMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) { /* e.g. db.execSQL("ALTER TABLE tracks ADD COLUMN bpm REAL") */ }
}
