package app.nocturne.player.data

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

private val AUDIO_EXT = Regex("""\.(mp3|flac|wav|wave|m4a|mp4|aac|alac|ogg|oga|opus)$""", RegexOption.IGNORE_CASE)
private val FEAT = Regex("""\(feat\. ([^)]+)\)""")

fun sha(s: String, n: Int = 12): String =
    MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(n)

fun nameWithoutFeat(title: String) = title.replace(Regex("""\s*\(feat\. [^)]+\)"""), "")
fun featOf(title: String) = FEAT.find(title)?.groupValues?.get(1)

/**
 * Music that's already on the phone. Nothing is copied: songs play from where they are, and
 * only small cover thumbnails are cached (in the cache folder, which Android may clear).
 */
class LocalMusic(private val ctx: Context, private val db: NocturneDb) {
    // covers taken from the files: in app storage, which Android doesn't clear behind our back
    private val artDir get() = File(ctx.filesDir, "art").apply { mkdirs() }

    // ---------------------------------------------------------------- MediaStore
    suspend fun scanDevice(): Int = withContext(Dispatchers.IO) {
        val cols = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.DATE_ADDED,
        )
        val out = ArrayList<TrackEntity>()
        val albumArt = HashMap<Long, String?>()
        ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val title = c.getString(1) ?: continue
                val artist = c.getString(2)?.takeIf { it != "<unknown>" } ?: "Unknown artist"
                val album = c.getString(3)?.takeIf { it.isNotBlank() } ?: title
                val albumId = c.getLong(4)
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                val art = albumArt.getOrPut(albumId) { thumbnail(uri, "dev-album-$albumId") }
                out += TrackEntity(
                    id = "dev-$id", title = title, name = nameWithoutFeat(title), artist = artist, featuring = featOf(title),
                    album = album, single = false, durationMs = c.getLong(5), uri = uri.toString(), losslessUri = null,
                    lufs = null, artUri = art, source = "device", trackNo = c.getInt(6).takeIf { it % 1000 > 0 }, // disc*1000 + track
                    year = c.getInt(7).takeIf { it > 0 }?.toString(), genre = null, added = c.getLong(8) * 1000,
                    lyrics = null, folder = null,
                )
            }
        }
        db.tracks().upsert(out)
        db.tracks().deleteMissing("device", out.map { it.id })
        out.size
    }

    suspend fun forgetDevice() = db.tracks().deleteSource("device")

    fun hasAudioPermission() = androidx.core.content.ContextCompat.checkSelfPermission(ctx, audioPermission) == android.content.pm.PackageManager.PERMISSION_GRANTED

    companion object {
        val audioPermission = if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE
    }

    // ---------------------------------------------------------------- folders you pick
    /** Keep read access to a folder picked with ACTION_OPEN_DOCUMENT_TREE, then read its songs. */
    suspend fun addFolder(tree: Uri): Int {
        ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val name = DocumentFile.fromTreeUri(ctx, tree)?.name ?: "Folder"
        db.folders().upsert(FolderEntity(tree.toString(), name, System.currentTimeMillis()))
        return scanFolder(tree.toString())
    }

    suspend fun removeFolder(uri: String) {
        db.tracks().deleteFolder(uri)
        db.folders().delete(uri)
        runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Still allowed to read this folder? (Permission can be lost if the folder was deleted or the SD card removed.) */
    fun hasAccess(uri: String) = ctx.contentResolver.persistedUriPermissions.any { it.uri.toString() == uri && it.isReadPermission }

    suspend fun rescanFolders(): Int = db.folders().allNow().sumOf { scanFolder(it.uri) }

    /** Read every audio file under a picked folder. Files that disappeared are dropped; the rest keep their ids. */
    suspend fun scanFolder(folder: String, onProgress: (Int) -> Unit = {}): Int = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(folder))
        if (root == null || !hasAccess(folder) || !root.exists()) {
            // keep the songs (playlists still reference them) but mark them unplayable
            db.tracks().idsFrom("folder").forEach { id -> db.tracks().get(id)?.takeIf { it.folder == folder }?.let { db.tracks().setAvailable(id, false) } }
            return@withContext 0
        }
        val files = ArrayList<DocumentFile>()
        fun walk(d: DocumentFile, depth: Int) {
            if (depth > 12) return
            for (f in d.listFiles()) {
                if (f.isDirectory) walk(f, depth + 1)
                else if (AUDIO_EXT.containsMatchIn(f.name ?: "") || f.type?.startsWith("audio/") == true) files += f
            }
        }
        walk(root, 0)
        val known = db.tracks().idsFrom("folder").toSet()
        val out = ArrayList<TrackEntity>()
        val albumArt = HashMap<String, String?>()
        files.forEachIndexed { i, f ->
            onProgress(i)
            val id = "fld-" + sha(f.uri.toString())
            val existing = if (id in known) db.tracks().get(id) else null
            if (existing != null && existing.added >= f.lastModified() && artStillThere(existing.artUri)) { out += existing.copy(available = true); return@forEachIndexed }
            readFile(f.uri, f.name ?: "Unknown", folder, id, f.lastModified(), albumArt)?.let { out += it }
        }
        db.tracks().upsert(out)
        val keep = out.map { it.id }.toSet()
        db.tracks().idsFrom("folder").forEach { id ->
            // moved or deleted: hidden from the library, but playlists keep the reference in case it comes back
            if (id !in keep) db.tracks().get(id)?.takeIf { it.folder == folder }?.let { db.tracks().setAvailable(id, false) }
        }
        db.folders().allNow().find { it.uri == folder }?.let { db.folders().upsert(it.copy(songCount = out.size)) }
        out.size
    }

    /** Tags and cover of one file (MP3, FLAC, M4A, OGG, WAV: whatever Android's reader supports). */
    fun readFile(uri: Uri, fileName: String, folder: String?, id: String, modified: Long, albumArt: MutableMap<String, String?> = HashMap(), source: String = "folder"): TrackEntity? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            val base = fileName.replace(Regex("""\.[^.]+$"""), "").replace(Regex("""^\d{1,3}[\s.\-_]+"""), "")
            val parts = base.split(" - ", limit = 2)
            val title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: parts.last().trim()
            val artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)?.takeIf { it.isNotBlank() }
                ?: parts.takeIf { it.size == 2 }?.first()?.trim() ?: "Unknown artist"
            val album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val artKey = "fld-" + sha(artist + "|" + (album ?: title))
            val art = albumArt.getOrPut(artKey) {
                r.embeddedPicture?.let { bytes -> File(artDir, "$artKey.jpg").also { it.writeBytes(bytes) }.toURI().toString() }
            }
            TrackEntity(
                id = id, title = title, name = nameWithoutFeat(title), artist = artist, featuring = featOf(title),
                album = album ?: title, single = album == null, durationMs = duration, uri = uri.toString(), losslessUri = null,
                lufs = null, artUri = art, source = source,
                trackNo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore("/")?.trim()?.toIntOrNull()?.let { n ->
                    val disc = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.substringBefore("/")?.trim()?.toIntOrNull() ?: 1
                    if (disc > 1) disc * 1000 + n else n   // same scheme as Android's own media library
                },
                year = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR),
                genre = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)?.takeIf { it.isNotBlank() },
                added = if (modified > 0) modified else System.currentTimeMillis(), lyrics = null, folder = folder,
            )
        } catch (_: Exception) {
            null // unreadable or not really audio
        } finally {
            runCatching { r.release() }
        }
    }

    /** A cover we saved earlier that has since gone missing means the file needs reading again. */
    private fun artStillThere(art: String?): Boolean =
        art == null || !art.startsWith("file:") || runCatching { File(java.net.URI(art)).exists() }.getOrDefault(true)

    private fun thumbnail(uri: Uri, key: String): String? {
        val f = File(artDir, "$key.jpg")
        if (f.exists() && f.length() > 0) return f.toURI().toString()
        return try {
            val bmp: Bitmap? = if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(uri, Size(512, 512), null)
            else MediaMetadataRetriever().run { try { setDataSource(ctx, uri); embeddedPicture?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) } } finally { release() } }
            bmp?.let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }; f.toURI().toString() }
        } catch (_: Exception) { null }
    }
}
