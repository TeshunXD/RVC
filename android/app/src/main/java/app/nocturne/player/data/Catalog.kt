package app.nocturne.player.data

import android.content.Context
import app.nocturne.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.time.OffsetDateTime

/** Small HTTP helpers (HttpURLConnection: no extra library needed). */
object Http {
    fun get(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 15000): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.useCaches = false
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        try {
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) throw HttpError(code, body)
            return body
        } finally { c.disconnect() }
    }

    fun send(method: String, url: String, body: String?, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 15000): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        try {
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            return code to text
        } finally { c.disconnect() }
    }
}

class HttpError(val code: Int, body: String) : IOException("HTTP $code ${body.take(120)}")

/**
 * The Nocturne song list (player/library.json on GitHub). Songs stream from there; nothing is
 * bundled in the APK. The last copy is kept so the app opens and plays downloads offline.
 */
class Catalog(private val ctx: Context, private val db: NocturneDb) {
    private val cacheFile get() = File(ctx.filesDir, "catalog.json")
    var siteApi: String = BuildConfig.SITE; internal set

    /** Refresh from the network (falls back to the saved copy). Returns false when offline with no copy. */
    suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        val text = try {
            Http.get(BuildConfig.CATALOG).also { cacheFile.writeText(it) }
        } catch (e: Exception) {
            if (cacheFile.exists()) cacheFile.readText() else return@withContext false
        }
        apply(text)
        true
    }

    suspend fun loadCached() = withContext(Dispatchers.IO) { if (cacheFile.exists()) runCatching { apply(cacheFile.readText()) } }

    private suspend fun apply(text: String) {
        val parsed = parse(text, BuildConfig.CATALOG)
        siteApi = parsed.api ?: BuildConfig.SITE
        db.tracks().upsert(parsed.tracks)
        db.tracks().deleteMissing("catalog", parsed.tracks.map { it.id })
        db.artists().upsert(parsed.artists)
    }

    data class Parsed(val tracks: List<TrackEntity>, val artists: List<ArtistEntity>, val api: String?)

    companion object {
        fun abs(rel: String?, base: String): String? {
            if (rel.isNullOrBlank()) return null
            if (rel.startsWith("http")) return rel
            // encode spaces etc. in the path, keep the ?v= version
            val (path, query) = rel.split("?", limit = 2).let { it[0] to it.getOrNull(1) }
            // paths may arrive already %-encoded ("Red%20Cells.jpg"); decode first so they aren't encoded twice
            val plain = java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
            val resolved = URI(base).resolve(URI(null, null, plain, null)).toString()
            return if (query != null) "$resolved?$query" else resolved
        }

        fun parseDate(s: String?): Long = try { if (s == null) 0 else OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (_: Exception) { 0 }

        fun parse(text: String, base: String): Parsed {
            val j = JSONObject(text)
            val albums = j.optJSONObject("albums") ?: JSONObject()
            val artistsJ = j.optJSONObject("artists") ?: JSONObject()
            val list = j.getJSONArray("tracks")
            val tracks = (0 until list.length()).map { i ->
                val t = list.getJSONObject(i)
                val album = t.getString("album")
                val albumImg = albums.optJSONObject(album)?.optString("image")
                TrackEntity(
                    id = t.getString("id"),
                    title = t.getString("title"),
                    name = t.optString("name", t.getString("title")),
                    artist = t.optString("artist", "Unknown artist"),
                    featuring = t.optString("featuring").takeIf { it.isNotBlank() && it != "null" },
                    album = album,
                    single = t.optBoolean("single", false),
                    durationMs = (t.optDouble("duration", 0.0) * 1000).toLong(),
                    uri = abs(t.getString("src"), base)!!,
                    losslessUri = abs(t.optString("lossless").takeIf { it.isNotBlank() && it != "null" }, base),
                    lufs = t.optDouble("lufs").takeIf { !it.isNaN() },
                    artUri = abs(t.optJSONObject("cover")?.optString("image")?.takeIf { it.isNotBlank() } ?: albumImg, base),
                    source = "catalog",
                    trackNo = t.optInt("track", 0).takeIf { it > 0 },
                    year = null,
                    genre = t.optString("genre").takeIf { it.isNotBlank() && it != "null" },
                    added = parseDate(t.optString("added")),
                    lyrics = t.optString("lyrics").takeIf { it.isNotBlank() && it != "null" },
                    folder = null,
                )
            }
            val artists = artistsJ.keys().asSequence().map { name ->
                val a = artistsJ.getJSONObject(name)
                ArtistEntity(name, abs(a.optString("image"), base), a.optString("bio").takeIf { it.isNotBlank() })
            }.toList()
            return Parsed(tracks, artists, j.optString("api").takeIf { it.isNotBlank() })
        }
    }
}

/** The admin's shared changes from the website: lyric fixes and songs removed for everyone. */
data class Overrides(val lyrics: Map<String, String> = emptyMap(), val hidden: Set<String> = emptySet()) {
    companion object {
        fun parse(text: String?): Overrides {
            if (text.isNullOrBlank()) return Overrides()
            return try {
                val j = JSONObject(text)
                val l = j.optJSONObject("lyrics") ?: JSONObject()
                val h = j.optJSONArray("hidden") ?: JSONArray()
                Overrides(l.keys().asSequence().associateWith { l.getString(it) }, (0 until h.length()).map { h.getString(it) }.toSet())
            } catch (_: Exception) { Overrides() }
        }
    }
}
