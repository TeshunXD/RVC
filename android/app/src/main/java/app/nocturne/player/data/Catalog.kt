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
class Catalog(private val ctx: Context, private val db: NocturneDb, private val url: String = BuildConfig.CATALOG,
              private val liveUrl: String = BuildConfig.CATALOG_LIVE) {
    private val lock = kotlinx.coroutines.sync.Mutex()
    /** When the list last came from the network (elapsed ms; 0 = not since the app started). */
    @Volatile private var fetchedAt = 0L
    /** When [liveUrl] last answered, and whether the last fetch came from it. */
    @Volatile private var liveAt = 0L
    @Volatile var live = false; private set
    private val cacheFile get() = File(ctx.filesDir, "catalog.json")
    var siteApi: String = BuildConfig.SITE; internal set

    /** Refresh from the network (falls back to the saved copy). Returns false when offline with no copy. */
    suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        if (fetch()) return@withContext true
        if (!cacheFile.exists()) return@withContext false
        runCatching { apply(cacheFile.readText()) }.isSuccess
    }

    /**
     * Gets the newest list. Android keeps the app's process alive long after it leaves the screen, so this also
     * runs whenever the app is opened again, not only when the process starts. Returns false if it couldn't, and
     * then changes nothing. Skipped (true) if the last fetch is younger than [maxAge] ms.
     *
     * [url] is a CDN that keeps handing out an old list for up to 5 minutes after a change, so [liveUrl] (GitHub's
     * API, always current) is asked first. It allows 60 requests an hour per internet connection; past that, or if
     * it's down, the CDN is used, unless its copy could be older than the list we already have.
     */
    suspend fun fetch(maxAge: Long = 0): Boolean = withContext(Dispatchers.IO) {
        lock.lock()
        try {
            val now = android.os.SystemClock.elapsedRealtime()
            if (maxAge > 0 && fetchedAt > 0 && now - fetchedAt < maxAge) return@withContext true
            val fresh = try { Http.get(liveUrl, mapOf("Accept" to "application/vnd.github.raw+json")).also { parse(it, url) } }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            live = fresh != null
            val text = fresh ?: Http.get(url).also { parse(it, url) }
            if (fresh == null && liveAt > 0 && now - liveAt < CDN_LAG) return@withContext true // online, but maybe older than ours
            apply(text) // a broken list fails here, before it can replace the saved copy
            cacheFile.writeText(text)
            fetchedAt = now
            if (fresh != null) liveAt = now
            true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false } finally { lock.unlock() }
    }

    suspend fun loadCached() = withContext(Dispatchers.IO) { if (cacheFile.exists()) runCatching { apply(cacheFile.readText()) } }

    private suspend fun apply(text: String) {
        val parsed = parse(text, url)
        siteApi = parsed.api ?: BuildConfig.SITE
        db.tracks().upsert(parsed.tracks)
        db.tracks().deleteMissing("catalog", parsed.tracks.map { it.id })
        db.artists().upsert(parsed.artists)
    }

    data class Parsed(val tracks: List<TrackEntity>, val artists: List<ArtistEntity>, val api: String?)

    companion object {
        private const val CDN_LAG = 6 * 60_000L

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
