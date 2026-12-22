package app.nocturne.player.data

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.TimeZone

/** Everyone's plays and likes of one song. */
data class SongNumbers(val plays: Int, val likes: Int)
/** [verified]: an account the admin approved runs the page. [owners]: only those with a public profile. [bio]: what they wrote. */
data class ArtistNumbers(val listeners: Int, val followers: Int, val plays: Int, val verified: Boolean = false, val owners: List<Person> = emptyList(), val bio: String? = null)

/** The public counts, the same for everyone (GET /api/stats). Only totals: never who listened. */
data class PublicStats(val songs: Map<String, SongNumbers>, val artists: Map<String, ArtistNumbers>, val chart: List<Pair<String, Int>>, val days: Int) {
    /** Numbers for one song; null for music that isn't Nocturne's (your own files). */
    fun song(t: TrackEntity): SongNumbers? = if (t.source == "catalog") songs[t.id] ?: SongNumbers(0, 0) else null
    fun total(ts: List<TrackEntity>): SongNumbers? = ts.mapNotNull { song(it) }.takeIf { it.isNotEmpty() }?.let { l -> SongNumbers(l.sumOf { it.plays }, l.sumOf { it.likes }) }

    companion object {
        fun parse(j: JSONObject): PublicStats? {
            val t = j.optJSONObject("tracks") ?: return null
            val a = j.optJSONObject("artists") ?: return null
            val c = j.optJSONArray("chart") ?: JSONArray()
            return PublicStats(
                t.keys().asSequence().associateWith { k -> t.getJSONObject(k).let { SongNumbers(it.optInt("plays"), it.optInt("likes")) } },
                a.keys().asSequence().associateWith { k -> a.getJSONObject(k).let { ArtistNumbers(it.optInt("listeners"), it.optInt("followers"), it.optInt("plays"),
                    it.optBoolean("verified"), Person.list(it.optJSONArray("owners")), it.str("bio")) } },
                (0 until c.length()).mapNotNull { c.optJSONObject(it) }.map { it.getString("id") to it.optInt("plays") }, j.optInt("days", 28))
        }
    }
}

data class Person(val username: String, val name: String, val picture: String?) {
    companion object {
        fun parse(j: JSONObject) = Person(j.getString("username"), j.str("name") ?: j.getString("username"), j.str("picture"))
        fun list(a: JSONArray?) = a.objects().map { parse(it) }
    }
}

/** Your own profile and its switches. */
data class MyProfile(val person: Person, val bio: String, val public: Boolean, val showActivity: Boolean, val showLikes: Boolean, val publicPlaylists: Set<String>, val following: List<Person>) {
    companion object {
        fun parse(j: JSONObject) = MyProfile(Person.parse(j), j.str("bio").orEmpty(), j.optBoolean("public"), j.optBoolean("showActivity"), j.optBoolean("showLikes"),
            j.optJSONArray("playlists").strings().toSet(), Person.list(j.optJSONArray("following")))
    }
}

internal fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() }
internal fun JSONArray?.objects(): List<JSONObject> = this?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
internal fun JSONArray?.strings(): List<String> = this?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
/** [["song id", 12], …] → pairs */
internal fun JSONArray?.counts(): List<Pair<String, Int>> = this?.let { a -> (0 until a.length()).mapNotNull { a.optJSONArray(it) }.map { it.getString(0) to it.optInt(1) } }.orEmpty()

/**
 * What other people can see, and your own numbers: public counts, your plays on their way to the
 * server, profiles, follows and stats. The rules (what counts, what's private) are in worker/social.js.
 */
class Social(
    private val dir: File, private val dao: PlayEventDao, private val scope: CoroutineScope,
    private val me: () -> String?, private val site: () -> String,
    private val api: suspend (path: String, method: String, body: JSONObject?, auth: Boolean, onlyAs: String?) -> JSONObject,
) {
    private val statsFile get() = File(dir, "public-stats.json")
    private val mineFile get() = File(dir, "my-profile.json")

    // ---------------------------------------------------------------- public numbers
    /** Null until the first answer ever; the last one is kept for offline. */
    val stats = MutableStateFlow<PublicStats?>(null)
    @Volatile private var statsAt = 0L

    suspend fun loadSaved() = withContext(Dispatchers.IO) {
        if (stats.value == null) runCatching { stats.value = PublicStats.parse(JSONObject(statsFile.readText())) }
    }

    suspend fun refreshStats(maxAge: Long = 0) {
        val now = System.currentTimeMillis()
        if (now - statsAt in 0 until maxAge) return
        statsAt = now
        try {
            val j = api("stats", "GET", null, false, null)
            val s = withContext(Dispatchers.Default) { PublicStats.parse(j) } ?: return
            stats.value = s
            withContext(Dispatchers.IO) { statsFile.writeText(j.toString()) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* offline: the last numbers stay */ }
    }

    // ---------------------------------------------------------------- your plays
    private val sending = Mutex()
    private var soon: Job? = null

    /** A song has played long enough to count, or a counted one was left after [ms] of listening. Waits in the
     *  database until the server has it; account + song + moment identify it, so sending it again never counts twice. */
    suspend fun notePlay(trackId: String, at: Long, ms: Long) {
        val u = me() ?: return
        dao.add(PlayEventEntity(u, trackId, at, ms))
        soon?.cancel()
        soon = scope.launch { delay(2500); send() }
    }

    suspend fun send(): Unit = sending.withLock {
        var sent = false
        while (true) {
            val u = me() ?: break
            val batch = dao.waiting(u, 200)
            if (batch.isEmpty()) break
            val body = JSONObject().put("events", JSONArray(batch.map { JSONObject().put("track", it.trackId).put("at", it.at).put("ms", it.ms) }))
            try { api("plays", "POST", body, true, u) }
            catch (e: Account.ApiException) { if (e.code != 400) break } // offline, or over today's limit: later
            batch.forEach { dao.sent(it.username, it.trackId, it.at, it.ms) }
            sent = true
        }
        if (sent) {
            forget("me/")
            scope.launch { delay(62_000); refreshStats() } // the shared numbers are worked out once a minute
        }
    }

    /** Clear history: also what's waiting here and what the server knows about your listening. */
    suspend fun clearPlays() {
        val u = me() ?: return
        soon?.cancel()
        sending.withLock { dao.clear(u); api("plays", "DELETE", null, true, u) }
        forget("me/")
    }

    // ---------------------------------------------------------------- pages from the server
    private class Page(val data: JSONObject, val at: Long)
    private val pages = java.util.concurrent.ConcurrentHashMap<String, Page>()
    /** Goes up when something you did changes what pages show, so open ones load again. */
    val revision = MutableStateFlow(0)

    fun cached(path: String): JSONObject? = pages[path]?.data
    suspend fun page(path: String, ttl: Long = 30_000): JSONObject {
        pages[path]?.takeIf { System.currentTimeMillis() - it.at in 0 until ttl }?.let { return it.data }
        return api(path, "GET", null, true, null).also { pages[path] = Page(it, System.currentTimeMillis()) }
    }
    private fun forget(prefix: String) { pages.keys.filter { it.startsWith(prefix) }.forEach { pages.remove(it) }; revision.update { it + 1 } }

    /** Change something on the server, then load the open pages and the public numbers again. */
    suspend fun change(path: String, method: String, body: JSONObject? = null, vararg stale: String) {
        api(path, method, body, true, null)
        refreshStats()
        stale(*stale)
    }
    fun stale(vararg paths: String) { pages.keys.filter { k -> paths.any { k.startsWith(it) } }.forEach { pages.remove(it) }; revision.update { it + 1 } }

    /** Minutes ahead of UTC, for "which day was that". */
    fun tz() = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    fun pictureUrl(path: String?): String? = path?.let { if (it.startsWith("/")) site().trimEnd('/') + it else it }

    // ---------------------------------------------------------------- your profile
    val mine = MutableStateFlow<MyProfile?>(null)

    /** Someone signed in, out or switched. */
    suspend fun userChanged(username: String?) {
        val before = mine.value
        pages.clear()
        mine.value = null
        if (username == null) { if (before != null) withContext(Dispatchers.IO) { mineFile.delete() }; revision.update { it + 1 }; return }
        scope.launch { runCatching { send() } } // plays from the last time this account was here
        withContext(Dispatchers.IO) { runCatching { MyProfile.parse(JSONObject(mineFile.readText())).takeIf { it.person.username == username }?.let { mine.value = it } } }
        runCatching { loadMine() }
        revision.update { it + 1 }
    }

    suspend fun loadMine(): MyProfile {
        val u = me()
        val j = api("profile", "GET", null, true, null)
        val p = MyProfile.parse(j)
        if (me() == u) { mine.value = p; withContext(Dispatchers.IO) { runCatching { mineFile.writeText(j.toString()) } } }
        return p
    }
    private suspend fun changed() { runCatching { loadMine() }; forget("u/"); forget("people") }

    /** Only the values you pass change. */
    suspend fun saveProfile(name: String? = null, bio: String? = null, public: Boolean? = null, showLikes: Boolean? = null, showActivity: Boolean? = null) {
        api("profile", "PUT", JSONObject().apply {
            name?.let { put("name", it) }; bio?.let { put("bio", it) }; public?.let { put("public", it) }
            showLikes?.let { put("showLikes", it) }; showActivity?.let { put("showActivity", it) }
        }, true, null)
        changed()
    }
    /** A data: URL, or null to go back to your initial. */
    suspend fun setPicture(image: String?) {
        if (image != null) api("profile/picture", "PUT", JSONObject().put("image", image), true, null) else api("profile/picture", "DELETE", null, true, null)
        changed()
    }
    suspend fun setPlaylistPublic(id: String, on: Boolean) { api("profile/playlists/$id", if (on) "PUT" else "DELETE", null, true, null); changed() }
    suspend fun follow(username: String, on: Boolean) { api("follow/$username", if (on) "PUT" else "DELETE", null, true, null); changed() }
}
