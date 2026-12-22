package app.nocturne.player.data

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class User(val username: String, val admin: Boolean)

/**
 * The same accounts as the website (Cloudflare Worker /api). Each account has its own library;
 * the one you had before signing in is put aside and comes back when you sign out.
 * Offline, everything keeps working locally and syncs when the connection returns.
 */
@OptIn(FlowPreview::class)
class Account(private val ctx: Context, private val prefs: Prefs, private val library: Library, private val catalog: Catalog, private val scope: CoroutineScope) {
    private val guestFile get() = File(ctx.filesDir, "guest-library.json")
    private val base get() = catalog.siteApi.trimEnd('/') + "/api/"

    val user: StateFlow<User?> = prefs.data.map { p -> p[Prefs.K.user]?.let { parseUser(it) }?.takeIf { p[Prefs.K.token] != null } }
        .stateIn(scope, SharingStarted.Eagerly, null)
    val syncing = MutableStateFlow(false)
    /** Last chance to send something for the account that's signing out. */
    var beforeSignOut: suspend () -> Unit = {}

    init {
        // your changes reach the account a moment later, batched
        scope.launch {
            library.changes.onEach { if (user.value != null) prefs.set(Prefs.K.syncDirty, true) }.debounce(1500).collect {
                if (user.value != null) runCatching { push() }
            }
        }
    }

    private fun parseUser(s: String) = runCatching { JSONObject(s).let { User(it.getString("username"), it.optBoolean("admin")) } }.getOrNull()

    class ApiException(message: String, val code: Int) : Exception(message)

    internal suspend fun api(path: String, method: String = "GET", body: JSONObject? = null, auth: Boolean = true, onlyAs: String? = null): JSONObject = withContext(Dispatchers.IO) {
        val now = prefs.now()
        // someone else signed in meanwhile: this isn't theirs to send
        if (onlyAs != null && now[Prefs.K.user]?.let { parseUser(it) }?.username != onlyAs) throw ApiException("Please sign in again", 0)
        val stored = now[Prefs.K.token].orEmpty()
        val token = TokenVault.open(stored).orEmpty()
        if (auth && stored.isNotBlank()) {
            if (token.isBlank()) { sessionEnded(); throw ApiException("Please sign in again", 401) }   // unreadable, e.g. restored from a backup
            if (!TokenVault.isSealed(stored)) TokenVault.seal(token).let { s -> if (s != stored) prefs.set(Prefs.K.token, s) } // from an older version: encrypt it now
        }
        val headers = if (auth && token.isNotBlank()) mapOf("Authorization" to "Bearer $token") else emptyMap()
        val (code, text) = try { Http.send(method, base + path, body?.toString(), headers) } catch (e: Exception) { throw ApiException("Can't reach the server. Check your connection", 0) }
        val j = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
        if (code == 401 && auth && token.isNotBlank()) sessionEnded()
        if (code !in 200..299) throw ApiException(j.optString("error").ifBlank { "Something went wrong ($code)" }, code)
        j
    }

    // ---------------------------------------------------------------- sign in / out
    suspend fun signIn(username: String, password: String) = enter(api("login", "POST", JSONObject().put("username", username).put("password", password), auth = false))
    suspend fun signUp(username: String, password: String, code: String?) =
        enter(api("signup", "POST", JSONObject().put("username", username).put("password", password).apply { if (!code.isNullOrBlank()) put("code", code) }, auth = false))

    private suspend fun enter(r: JSONObject) {
        if (user.value != null) leave(flush = true, callServer = true)
        val u = r.getJSONObject("user")
        // put the signed-out library aside, start empty: the account's library arrives next
        if (prefs.get(Prefs.K.owner, "").isBlank()) guestFile.writeText(library.export().toString())
        prefs.edit {
            it[Prefs.K.token] = TokenVault.seal(r.getString("token")); it[Prefs.K.user] = u.toString(); it[Prefs.K.owner] = u.getString("username")
            it[Prefs.K.syncDirty] = false; it[Prefs.K.syncUpdated] = 0L
        }
        library.import(null); library.clearSignals()
        runCatching { pull() }
    }

    suspend fun signOut() = leave(flush = true, callServer = true)

    private suspend fun leave(flush: Boolean, callServer: Boolean) {
        if (flush) runCatching { if (prefs.get(Prefs.K.syncDirty, false)) push() }
        if (flush) runCatching { beforeSignOut() }
        if (callServer) runCatching { api("logout", "POST") }
        prefs.edit { it.remove(Prefs.K.token); it.remove(Prefs.K.user); it.remove(Prefs.K.owner); it.remove(Prefs.K.syncDirty); it.remove(Prefs.K.syncUpdated) }
        library.import(if (guestFile.exists()) runCatching { JSONObject(guestFile.readText()) }.getOrNull() else null)
        library.clearSignals()
    }

    /** Signed out elsewhere, password changed or the session expired. */
    private suspend fun sessionEnded() { if (prefs.get(Prefs.K.owner, "").isNotBlank()) leave(flush = false, callServer = false) }

    suspend fun changePassword(old: String, new: String) { api("password", "POST", JSONObject().put("old", old).put("password", new)) }
    suspend fun deleteAccount(password: String) { api("account", "DELETE", JSONObject().put("password", password)); leave(flush = false, callServer = false) }

    // ---------------------------------------------------------------- sync
    /** Check the session and bring this phone and the account in line. */
    suspend fun sync() {
        if (user.value == null) return
        syncing.value = true
        try {
            runCatching { api("me").optJSONObject("user")?.let { u -> prefs.set(Prefs.K.user, u.toString()) } }
            if (user.value != null) pull()
        } finally { syncing.value = false }
    }

    private suspend fun pull() {
        val r = api("data")
        val server = r.optJSONObject("data")
        val updated = r.optLong("updated")
        when {
            server == null -> push()                                        // brand-new account
            prefs.get(Prefs.K.syncDirty, false) && updated <= prefs.get(Prefs.K.syncUpdated, 0L) -> push()  // only this phone changed
            prefs.get(Prefs.K.syncDirty, false) -> { library.import(merge(library.export(), server)); push() } // both changed: keep both
            else -> { library.import(server); prefs.set(Prefs.K.syncUpdated, updated) }
        }
    }

    private suspend fun push() {
        val r = api("data", "PUT", JSONObject().put("data", library.export()))
        prefs.edit { it[Prefs.K.syncDirty] = false; it[Prefs.K.syncUpdated] = r.optLong("updated") }
    }

    /** Send your changes now instead of in a moment. Fails when offline. */
    suspend fun saveNow() { if (user.value != null && prefs.get(Prefs.K.syncDirty, false)) push() }

    /** The admin's lyric fixes and removed songs (public, no account needed). */
    suspend fun refreshOverrides() = runCatching { prefs.set(Prefs.K.catalogOverrides, api("catalog", auth = false).toString()) }

    companion object {
        /** Two copies of a library that both changed (offline on one side): keep everything from both. */
        fun merge(a: JSONObject, b: JSONObject): JSONObject {
            val out = JSONObject(a.toString())
            fun arr(o: JSONObject, k: String) = o.optJSONArray(k) ?: JSONArray()
            fun objs(x: JSONArray) = (0 until x.length()).mapNotNull { x.optJSONObject(it) }
            val liked = LinkedHashMap<String, JSONObject>()
            (objs(arr(a, "liked")) + objs(arr(b, "liked"))).forEach { liked.putIfAbsent(it.optString("id"), it) }
            out.put("liked", JSONArray(liked.values.sortedBy { it.optString("at") }))
            val pls = LinkedHashMap<String, JSONObject>()
            objs(arr(a, "playlists")).forEach { pls[it.optString("id")] = it }
            objs(arr(b, "playlists")).forEach { p ->
                val mine = pls[p.optString("id")]
                if (mine == null) pls[p.optString("id")] = p
                else {
                    val ids = LinkedHashSet<String>()
                    listOf(mine, p).forEach { x -> x.optJSONArray("trackIds")?.let { t -> for (i in 0 until t.length()) ids += t.getString(i) } }
                    mine.put("trackIds", JSONArray(ids.toList()))
                }
            }
            out.put("playlists", JSONArray(pls.values.toList()))
            val plays = JSONObject(b.optJSONObject("plays")?.toString() ?: "{}")
            a.optJSONObject("plays")?.let { p -> p.keys().forEach { k -> plays.put(k, maxOf(p.optInt(k), plays.optInt(k))) } }
            out.put("plays", plays)
            val hist = (objs(arr(a, "history")) + objs(arr(b, "history"))).distinctBy { it.optString("id") + it.optString("at") }
                .sortedByDescending { it.optString("at") }.take(300)
            out.put("history", JSONArray(hist))
            val favs = LinkedHashSet<String>()
            listOf(arr(a, "favArtists"), arr(b, "favArtists")).forEach { x -> for (i in 0 until x.length()) favs += x.getString(i) }
            out.put("favArtists", JSONArray(favs.toList()))
            return out
        }
    }
}
