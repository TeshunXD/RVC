package app.nocturne.player.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import app.nocturne.player.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Discord: "Listening to <song>" on your Discord profile while Nocturne plays.
 *
 * Sign-in is Discord's own OAuth page (Social SDK presence scope, PKCE, no client secret anywhere).
 * Nocturne never sees your Discord password or login token, only an access token limited to
 * setting your status. It is stored encrypted ([TokenVault]) and removed on Disconnect.
 */
class Discord(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {
    data class Song(val id: String, val title: String, val artist: String, val album: String?, val art: String?, val durationMs: Long)

    private data class Auth(val access: String, val refresh: String?, val expires: Long, val username: String)

    private val _user = MutableStateFlow<String?>(null)
    /** The connected Discord username, or null. */
    val user: StateFlow<String?> = _user
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val authLock = Mutex()

    init { scope.launch { _user.value = load()?.username } }

    // ---------------------------------------------------------------- sign-in
    fun signIn(from: Context) = scope.launch {
        val state = random(24); val verifier = random(48)
        prefs.set(Prefs.K.discordPending, JSONObject().put("state", state).put("verifier", verifier).toString())
        val uri = Uri.parse("https://discord.com/oauth2/authorize").buildUpon()
            .appendQueryParameter("client_id", APP_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("scope", "openid identify sdk.social_layer_presence")
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge(verifier))
            .appendQueryParameter("code_challenge_method", "S256")
            .build()
        withContext(Dispatchers.Main) {
            from.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun isCallback(uri: Uri?) = uri?.scheme == "discord-$APP_ID"

    /** Discord sent you back to the app with a code (or a refusal). */
    suspend fun finishSignIn(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val pending = prefs.get(Prefs.K.discordPending, "").takeIf { it.isNotBlank() }?.let { JSONObject(it) }
        prefs.set(Prefs.K.discordPending, null)
        val code = uri.getQueryParameter("code")
        when {
            uri.getQueryParameter("error") != null -> { _error.value = "Discord sign-in was cancelled"; false }
            pending == null || code == null || uri.getQueryParameter("state") != pending.optString("state") -> {
                _error.value = "Discord sign-in didn't match. Try again."; false
            }
            else -> runCatching {
                val tok = postForm("https://discord.com/api/oauth2/token", mapOf(
                    "client_id" to APP_ID, "grant_type" to "authorization_code", "code" to code,
                    "redirect_uri" to REDIRECT, "code_verifier" to pending.getString("verifier")))
                val access = tok.getString("access_token")
                val me = getJson("https://discord.com/api/v10/users/@me", access)
                val name = me.optString("global_name").takeIf { it.isNotBlank() && it != "null" } ?: me.getString("username")
                save(Auth(access, tok.optString("refresh_token").takeIf { it.isNotBlank() }, System.currentTimeMillis() + tok.optLong("expires_in", 604800) * 1000, name))
                _user.value = name; _error.value = null
                if (prefs.now()[Prefs.K.discordPresence] == null) prefs.set(Prefs.K.discordPresence, true)
                last?.let { show(it.first, it.second, it.third) }
                true
            }.getOrElse { _error.value = "Couldn't connect to Discord: ${it.message}"; false }
        }
    }

    fun signOut() = scope.launch {
        presence.stop()
        prefs.set(Prefs.K.discordAuth, null)
        _user.value = null
    }

    private suspend fun load(): Auth? {
        val raw = TokenVault.open(prefs.get(Prefs.K.discordAuth, "")) ?: return null
        return runCatching { JSONObject(raw).let { Auth(it.getString("access"), it.optString("refresh").ifBlank { null }, it.getLong("expires"), it.getString("username")) } }.getOrNull()
    }

    private suspend fun save(a: Auth) = prefs.set(Prefs.K.discordAuth, TokenVault.seal(
        JSONObject().put("access", a.access).put("refresh", a.refresh ?: "").put("expires", a.expires).put("username", a.username).toString()))

    /** A valid access token, refreshed when it is about to run out; null when not connected or Discord said no. */
    private suspend fun token(): String? = authLock.withLock {
        val a = load() ?: return null
        if (a.expires - System.currentTimeMillis() > 10 * 60_000) return a.access
        val refresh = a.refresh ?: return a.access
        return runCatching {
            val tok = postForm("https://discord.com/api/oauth2/token", mapOf("client_id" to APP_ID, "grant_type" to "refresh_token", "refresh_token" to refresh))
            val n = Auth(tok.getString("access_token"), tok.optString("refresh_token").ifBlank { refresh }, System.currentTimeMillis() + tok.optLong("expires_in", 604800) * 1000, a.username)
            save(n); n.access
        }.getOrElse { e ->
            if (e is HttpError && e.code in 400..401) { prefs.set(Prefs.K.discordAuth, null); _user.value = null; _error.value = "Discord disconnected. Connect again in Settings." }
            null
        }
    }

    // ---------------------------------------------------------------- what's playing
    private var last: Triple<Song?, Boolean, Long>? = null
    private var debounce: Job? = null

    /** Called by the player whenever the song, play/pause or position changes. */
    fun nowPlaying(song: Song?, playing: Boolean, positionMs: Long) {
        last = Triple(song, playing, positionMs)
        debounce?.cancel()
        debounce = scope.launch { delay(600); show(song, playing, positionMs) }
    }

    private suspend fun show(song: Song?, playing: Boolean, positionMs: Long) {
        if (!prefs.get(Prefs.K.discordPresence, true) || _user.value == null) { presence.stop(); return }
        if (song == null || !playing) { presence.clear(); return }
        val token = token() ?: return
        val now = System.currentTimeMillis()
        val start = now - positionMs
        val activity = JSONObject()
            .put("name", "Nocturne")
            .put("type", 2) // Listening
            .put("application_id", APP_ID)
            .put("details", song.title.take(128))
            .put("state", song.artist.take(128))
            .put("status_display_type", 2) // "Listening to <details>" in the member list
            .put("platform", "android")
            .put("timestamps", JSONObject().put("start", start).apply { if (song.durationMs > 0) put("end", start + song.durationMs) })
        val assets = JSONObject()
        song.art?.let { art -> imageFor(token, art)?.let { assets.put("large_image", it).put("large_text", (song.album ?: song.title).take(128)) } }
        if (assets.length() > 0) activity.put("assets", assets)
        presence.set(token, activity)
    }

    /** Discord shows outside pictures through its media proxy ("mp:..."); only https covers can be used. */
    private val images = HashMap<String, String>()
    private suspend fun imageFor(token: String, url: String): String? = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) return@withContext null
        images[url]?.let { return@withContext it }
        runCatching {
            val body = JSONObject().put("urls", JSONArray().put(url)).toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("https://discord.com/api/v10/applications/$APP_ID/external-assets").header("Authorization", "Bearer $token").post(body).build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                JSONArray(r.body!!.string()).optJSONObject(0)?.optString("external_asset_path")?.takeIf { it.isNotBlank() }?.let { "mp:$it" }
            }
        }.getOrNull()?.also { images[url] = it }
    }

    fun setEnabled(on: Boolean) = scope.launch {
        prefs.set(Prefs.K.discordPresence, on)
        if (on) last?.let { show(it.first, it.second, it.third) } else presence.stop()
    }

    // ---------------------------------------------------------------- gateway connection
    /** One connection to Discord's gateway while something is shown; closed when you stop listening for a while. */
    private val presence = Gateway()

    private inner class Gateway {
        private var ws: WebSocket? = null
        private var ready = false
        private var heartbeat: Job? = null
        private var idleClose: Job? = null
        private var seq: Int? = null
        private var token: String? = null
        private var pending: JSONObject? = null   // the activity to show (null = nothing)
        private var retries = 0

        @Synchronized fun set(tok: String, activity: JSONObject) {
            pending = activity; idleClose?.cancel()
            if (ws == null || token != tok) { close(); token = tok; open() } else if (ready) send()
        }

        /** Stop showing anything, and hang up after a few minutes of quiet. */
        @Synchronized fun clear() {
            pending = null
            if (ready) send()
            idleClose?.cancel()
            idleClose = scope.launch { delay(5 * 60_000); stop() }
        }

        @Synchronized fun stop() { pending = null; if (ready) send(); close() }

        private fun open() {
            val req = Request.Builder().url("wss://gateway.discord.gg/?v=9&encoding=json").build()
            ws = http.newWebSocket(req, object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) = onMessageFrom(webSocket, text)
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket, code)
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket, -1)
            })
        }

        @Synchronized private fun onMessageFrom(socket: WebSocket, text: String) {
            if (socket !== ws) return
            val m = runCatching { JSONObject(text) }.getOrNull() ?: return
            if (!m.isNull("s")) seq = m.optInt("s")
            when (m.optInt("op")) {
                10 -> { // hello: start the heartbeat, then identify with the access token
                    val every = m.getJSONObject("d").getLong("heartbeat_interval")
                    heartbeat?.cancel()
                    heartbeat = scope.launch {
                        delay((every * Math.random()).toLong())
                        while (isActive) { beat(); delay(every) }
                    }
                    socket.send(JSONObject().put("op", 2).put("d", JSONObject()
                        .put("token", "Bearer $token")
                        .put("intents", 0)
                        .put("properties", JSONObject().put("os", "Android").put("browser", "Nocturne").put("device", "Nocturne"))
                    ).toString())
                }
                0 -> if (m.optString("t") == "READY") { ready = true; retries = 0; _error.value = null; send() }
                1 -> beat()
                7, 9 -> { close(); scope.launch { delay(2000); synchronized(this@Gateway) { if (pending != null && ws == null) open() } } }
            }
        }

        @Synchronized private fun beat() { ws?.send(JSONObject().put("op", 1).put("d", seq ?: JSONObject.NULL).toString()) }

        private fun send() {
            val d = JSONObject().put("since", JSONObject.NULL).put("afk", false).put("status", "online")
                .put("activities", JSONArray().apply { pending?.let { put(it) } })
            ws?.send(JSONObject().put("op", 3).put("d", d).toString())
        }

        @Synchronized private fun lost(socket: WebSocket, code: Int) {
            if (socket !== ws) return
            close()
            when {
                code == 4004 -> { _error.value = "Discord turned down the connection. Disconnect and connect again." }
                pending != null && retries < 6 -> {
                    val wait = 2000L shl retries++
                    scope.launch { delay(wait); synchronized(this@Gateway) { if (pending != null && ws == null) open() } }
                }
            }
        }

        private fun close() {
            heartbeat?.cancel(); heartbeat = null
            ws?.close(1000, null); ws = null
            ready = false; seq = null
        }
    }

    // ---------------------------------------------------------------- http
    private class HttpError(val code: Int, body: String) : Exception("HTTP $code: ${body.take(200)}")

    private fun postForm(url: String, fields: Map<String, String>): JSONObject {
        val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        http.newCall(Request.Builder().url(url).post(form).build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw HttpError(r.code, body)
            return JSONObject(body)
        }
    }

    private fun getJson(url: String, token: String): JSONObject =
        http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw HttpError(r.code, body)
            JSONObject(body)
        }

    companion object {
        val APP_ID: String = BuildConfig.DISCORD_APP_ID
        val REDIRECT = "discord-$APP_ID:/authorize/callback"
        private val rng = SecureRandom()
        fun random(bytes: Int): String = ByteArray(bytes).also { rng.nextBytes(it) }.let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
        fun challenge(verifier: String): String =
            Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
