package app.nocturne.player.data

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File

/**
 * Nocturne 1.x was the website inside a WebView, served from http://127.0.0.1:47621. Its library
 * (likes, playlists, history, account session, songs you imported) lives in that page's
 * localStorage and IndexedDB, inside this app's own data folder. On the first start of the native
 * app we open that same address once, invisibly, read everything out, and move it into Room.
 * Nothing is deleted from the old storage, so a failed move can simply run again.
 */
class LegacyMigration(private val ctx: Context, private val prefs: Prefs, private val library: Library, private val db: NocturneDb) {
    private val importedDir get() = File(ctx.filesDir, "imported").apply { mkdirs() }
    private val artDir get() = File(ctx.filesDir, "imported-art").apply { mkdirs() }

    /** True when there's nothing (more) to do. */
    suspend fun runIfNeeded(): Boolean {
        if (prefs.get(Prefs.K.migratedLegacy, false)) return true
        if (!File(ctx.dataDir, "app_webview").exists()) { prefs.set(Prefs.K.migratedLegacy, true); return true }
        for (port in 47621..47625) {
            val found = withTimeoutOrNull(90_000) { readOrigin(port) } ?: continue
            if (found) break
        }
        prefs.set(Prefs.K.migratedLegacy, true)
        return true
    }

    private class Collected {
        var state: String? = null; var token: String? = null; var user: String? = null; var owner: String? = null; var guest: String? = null
        val files = LinkedHashMap<String, JSONObject>()
        val done = CompletableDeferred<Unit>()
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private suspend fun readOrigin(port: Int): Boolean {
        val got = Collected()
        val web = withContext(Dispatchers.Main) {
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                addJavascriptInterface(object {
                    @JavascriptInterface fun local(json: String) {
                        val j = JSONObject(json)
                        got.state = j.optString("state").takeIf { it.isNotBlank() && it != "null" }
                        got.token = j.optString("token").takeIf { it.isNotBlank() && it != "null" }
                        got.user = j.optString("user").takeIf { it.isNotBlank() && it != "null" }
                        got.owner = j.optString("owner").takeIf { it.isNotBlank() && it != "null" }
                        got.guest = j.optString("guest").takeIf { it.isNotBlank() && it != "null" }
                    }
                    @JavascriptInterface fun file(id: String, meta: String) { got.files[id] = JSONObject(meta); File(importedDir, "$id.part").delete() }
                    @JavascriptInterface fun chunk(id: String, b64: String) { File(importedDir, "$id.part").appendBytes(Base64.decode(b64, Base64.DEFAULT)) }
                    @JavascriptInterface fun picture(id: String, b64: String) { File(artDir, "$id.jpg").writeBytes(Base64.decode(b64, Base64.DEFAULT)) }
                    @JavascriptInterface fun done() { got.done.complete(Unit) }
                }, "Mig")
                loadDataWithBaseURL("http://127.0.0.1:$port/player/", PAGE, "text/html", "utf-8", null)
            }
        }
        try {
            got.done.await()
        } finally {
            withContext(Dispatchers.Main) { web.destroy() }
        }
        if (got.state == null && got.files.isEmpty()) return false
        apply(got)
        return true
    }

    private suspend fun apply(got: Collected) {
        // songs imported in the old app: now ordinary files in the app's storage, same ids
        val tracks = got.files.mapNotNull { (id, m) ->
            val part = File(importedDir, "$id.part")
            if (!part.exists() || part.length() == 0L) return@mapNotNull null
            val ext = m.optString("fileName").substringAfterLast('.', "mp3").lowercase().take(5)
            val file = File(importedDir, "$id.$ext").also { part.renameTo(it) }
            val title = m.optString("title", file.nameWithoutExtension)
            val album = m.optString("album")
            TrackEntity(
                id = id, title = title, name = nameWithoutFeat(title), artist = m.optString("artist", "Unknown artist"), featuring = featOf(title),
                album = album.ifBlank { title }, single = album.isBlank(), durationMs = (m.optDouble("duration", 0.0) * 1000).toLong(),
                uri = file.toURI().toString(), losslessUri = null, lufs = m.optDouble("lufs").takeIf { !it.isNaN() },
                artUri = File(artDir, "$id.jpg").takeIf { it.exists() }?.toURI()?.toString(), source = "imported",
                trackNo = m.optInt("trackNo").takeIf { it > 0 }, year = m.optString("year").takeIf { it.isNotBlank() },
                genre = m.optString("genre").takeIf { it.isNotBlank() }, added = Catalog.parseDate(m.optString("added")).takeIf { it > 0 } ?: System.currentTimeMillis(),
                lyrics = null, folder = null,
            )
        }
        if (tracks.isNotEmpty()) db.tracks().upsert(tracks)

        val state = got.state?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (state != null) library.import(state)
        state?.optJSONObject("settings")?.let { s ->
            prefs.edit { p ->
                if (s.has("lossless")) p[Prefs.K.lossless] = s.optBoolean("lossless", true)
                if (s.has("soundCheck")) p[Prefs.K.soundCheck] = s.optBoolean("soundCheck", true)
                s.optString("accent").takeIf { it.startsWith("#") }?.let { p[Prefs.K.accent] = it }
            }
        }
        // still signed in on the old app: stay signed in
        if (got.token != null && got.user != null) {
            prefs.edit { it[Prefs.K.token] = TokenVault.seal(got.token!!); it[Prefs.K.user] = got.user!!; it[Prefs.K.owner] = got.owner ?: JSONObject(got.user!!).optString("username") }
            got.guest?.let { File(ctx.filesDir, "guest-library.json").writeText(it) }
        }
    }

    companion object {
        private const val PAGE = """<!doctype html><script>
(async () => {
  const ls = (k) => localStorage.getItem(k);
  Mig.local(JSON.stringify({ state: ls("player.state.v1"), token: ls("nocturne.token"), user: ls("nocturne.user"), owner: ls("nocturne.owner"), guest: ls("nocturne.guest") }));
  const b64 = (blob) => new Promise((res) => { const r = new FileReader(); r.onload = () => res(String(r.result).split(",")[1] || ""); r.readAsDataURL(blob); });
  try {
    const db = await new Promise((res, rej) => { const q = indexedDB.open("player-files", 1); q.onupgradeneeded = () => q.result.createObjectStore("tracks", { keyPath: "id" }); q.onsuccess = () => res(q.result); q.onerror = () => rej(q.error); });
    const recs = await new Promise((res) => { const q = db.transaction("tracks").objectStore("tracks").getAll(); q.onsuccess = () => res(q.result || []); q.onerror = () => res([]); });
    for (const r of recs) {
      const { blob, picture, peaks, ...meta } = r;
      Mig.file(r.id, JSON.stringify(meta));
      for (let o = 0; blob && o < blob.size; o += 393216) Mig.chunk(r.id, await b64(blob.slice(o, o + 393216)));
      if (picture) Mig.picture(r.id, await b64(picture));
    }
  } catch (e) {}
  Mig.done();
})();
</script>"""
    }
}
