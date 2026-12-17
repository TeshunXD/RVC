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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class Discord(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {
    data class Song(val id: String, val title: String, val artist: String, val album: String?, val art: String?, val durationMs: Long)

    private data class Auth(val access: String, val refresh: String?, val expires: Long, val username: String)

    private val _user = MutableStateFlow<String?>(null)
    val user: StateFlow<String?> = _user
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val authLock = Mutex()

    init { scope.launch { _user.value = load()?.username } }

    // ---------------------------------------------------------------- sign-in (OAuth2 + PKCE)

    fun signIn(from: Context) = scope.launch {
        val state = randomUrlSafe(32)
        val verifier = randomUrlSafe(64)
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
            from.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY))
        }
    }

    fun isCallback(uri: Uri?) = uri?.scheme == "discord-$APP_ID"

    suspend fun finishSignIn(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        if (!isCallback(uri)) return@withContext false
        val pending = prefs.get(Prefs.K.discordPending, "").takeIf { it.isNotBlank() }?.let { JSONObject(it) }
        prefs.set(Prefs.K.discordPending, null)
        val code = uri.getQueryParameter("code")
        when {
            uri.getQueryParameter("error") != null -> {
                val err = uri.getQueryParameter("error")
                val desc = uri.getQueryParameter("error_description")
                _error.value = if (err == "invalid_scope")
                    "Discord: turn on the Social SDK for this app in the Discord Developer Portal, then connect again."
                    else "Discord: ${desc ?: err}"
                false
            }
            pending == null || code == null || uri.getQueryParameter("state") != pending.optString("state") -> {
                _error.value = "Discord sign-in didn't match. Try again."; false
            }
            else -> runCatching {
                val tok = exchangeCode(code, pending.getString("verifier"))
                val access = tok.getString("access_token")
                val me = fetchUser(access)
                val name = me.optString("global_name").takeIf { it.isNotBlank() && it != "null" }
                    ?: me.optString("nickname").takeIf { it.isNotBlank() && it != "null" }
                    ?: me.getString("username")
                save(Auth(access, tok.optString("refresh_token").takeIf { it.isNotBlank() },
                    System.currentTimeMillis() + tok.optLong("expires_in", 604800) * 1000, name))
                _user.value = name; _error.value = null
                if (prefs.now()[Prefs.K.discordPresence] == null) prefs.set(Prefs.K.discordPresence, true)
                last?.let { show(it.first, it.second, it.third) }
                true
            }.getOrElse { _error.value = "Couldn't connect to Discord: ${it.message}"; false }
        }
    }

    fun signOut() = scope.launch {
        gateway.stop()
        prefs.set(Prefs.K.discordAuth, null)
        _user.value = null
    }

    private suspend fun load(): Auth? {
        val raw = TokenVault.open(prefs.get(Prefs.K.discordAuth, "")) ?: return null
        return runCatching { JSONObject(raw).let { Auth(it.getString("access"), it.optString("refresh").ifBlank { null }, it.getLong("expires"), it.getString("username")) } }.getOrNull()
    }

    private suspend fun save(a: Auth) = prefs.set(Prefs.K.discordAuth, TokenVault.seal(
        JSONObject().put("access", a.access).put("refresh", a.refresh ?: "").put("expires", a.expires).put("username", a.username).toString()))

    private suspend fun token(): String? = authLock.withLock {
        val a = load() ?: return null
        if (a.expires - System.currentTimeMillis() > 60_000) return a.access
        val refresh = a.refresh ?: return a.access
        return runCatching {
            val tok = refreshToken(refresh)
            val n = Auth(tok.getString("access_token"), tok.optString("refresh_token").ifBlank { refresh },
                System.currentTimeMillis() + tok.optLong("expires_in", 604800) * 1000, a.username)
            save(n); n.access
        }.getOrElse { e ->
            if (e is IOException && e.message?.contains("400") == true) {
                prefs.set(Prefs.K.discordAuth, null); _user.value = null
                _error.value = "Discord disconnected. Connect again in Settings."
            }
            null
        }
    }

    // ---------------------------------------------------------------- what's playing
    private var last: Triple<Song?, Boolean, Long>? = null
    private var debounce: Job? = null

    fun nowPlaying(song: Song?, playing: Boolean, positionMs: Long) {
        last = Triple(song, playing, positionMs)
        debounce?.cancel()
        debounce = scope.launch { delay(600); show(song, playing, positionMs) }
    }

    private suspend fun show(song: Song?, playing: Boolean, positionMs: Long) {
        if (!prefs.get(Prefs.K.discordPresence, true) || _user.value == null) { gateway.stop(); return }
        if (song == null || !playing) { gateway.clear(); return }
        val tok = token() ?: return
        val now = System.currentTimeMillis()
        val start = now - positionMs
        val activity = JSONObject()
            .put("name", "Nocturne")
            .put("type", 2)
            .put("application_id", APP_ID)
            .put("details", song.title.take(128))
            .put("state", song.artist.take(128))
            .put("platform", "android")
            .put("timestamps", JSONObject().put("start", start).apply { if (song.durationMs > 0) put("end", start + song.durationMs) })
        val assets = JSONObject()
        song.art?.let { art -> imageFor(tok, art)?.let { assets.put("large_image", it).put("large_text", (song.album ?: song.title).take(128)) } }
        if (assets.length() > 0) activity.put("assets", assets)
        gateway.set(tok, activity)
    }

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
        if (on) last?.let { show(it.first, it.second, it.third) } else gateway.stop()
    }

    // ---------------------------------------------------------------- gateway (like YumaPlayer)
    private val gateway = GatewayPresence()

    private inner class GatewayPresence {
        @Volatile private var ws: WebSocket? = null
        @Volatile private var ready = false
        @Volatile private var closed = false
        private var heartbeatJob: Job? = null
        private var idleClose: Job? = null
        private var seq: Int? = null
        private var token: String? = null
        private var pending: JSONObject? = null
        private var retries = 0
        private val generation = AtomicLong(0)
        @Volatile private var activeGen = 0L

        @Synchronized fun set(tok: String, activity: JSONObject) {
            pending = activity; idleClose?.cancel()
            if (ws == null || token != tok) { close(); token = tok; open() } else if (ready) send()
        }

        @Synchronized fun clear() {
            pending = null
            if (ready) send()
            idleClose?.cancel()
            idleClose = scope.launch { delay(5 * 60_000); stop() }
        }

        @Synchronized fun stop() { pending = null; if (ready) send(); close() }

        private fun open() {
            closed = false; ready = false
            val gen = generation.incrementAndGet()
            activeGen = gen
            val req = Request.Builder().url("wss://gateway.discord.gg/?v=9&encoding=json").build()
            ws = http.newWebSocket(req, object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (gen != activeGen) return
                    onMsg(webSocket, text)
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (gen != activeGen) return
                    lost(webSocket, code)
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (gen != activeGen) return
                    response?.close()
                    lost(webSocket, response?.code ?: 4000)
                }
            })
        }

        @Synchronized private fun onMsg(socket: WebSocket, text: String) {
            if (socket !== ws) return
            val m = runCatching { JSONObject(text) }.getOrNull() ?: return
            if (!m.isNull("s")) seq = m.optInt("s")
            when (m.optInt("op")) {
                10 -> {
                    val every = m.getJSONObject("d").getLong("heartbeat_interval")
                    heartbeatJob?.cancel()
                    heartbeatJob = scope.launch {
                        delay((every * Math.random()).toLong())
                        while (isActive) { beat(); delay(every) }
                    }
                    identify(socket)
                }
                0 -> if (m.optString("t") == "READY") { ready = true; retries = 0; send(); scope.launch { _error.value = "✓ Presence active"; delay(4000); if (_error.value == "✓ Presence active") _error.value = null } }
                11 -> {} // heartbeat ack
                1 -> beat()
                7 -> { close(); scope.launch { delay(2000); synchronized(this@GatewayPresence) { if (pending != null && ws == null) open() } } }
                9 -> { val resumable = m.optBoolean("d", false); close(); if (resumable) scope.launch { delay(2000); synchronized(this@GatewayPresence) { if (pending != null && ws == null) open() } } else _error.value = "Discord rejected the session. Try disconnecting and reconnecting." }
            }
        }

        private fun identify(socket: WebSocket) {
            val caps = (1 shl 4) or (1 shl 5) or (1 shl 12) or (1 shl 16)
            val intents = (1 shl 12) or (1 shl 18) or (1 shl 19) or (1 shl 22) or (1 shl 23) or (1 shl 27) or (1 shl 28) or (1 shl 29)

            val d = JSONObject()
                .put("capabilities", caps)
                .put("intents", intents)
                .put("token", "Bearer $token")
                .put("properties", JSONObject()
                    .put("os", "Android")
                    .put("browser", "Nocturne")
                    .put("device", "Android")
                    .put("browser_user_agent", "Nocturne")
                    .put("browser_version", "1.0")
                    .put("client_version", "1.0")
                    .put("client_build_number", 1)
                    .put("native_build_number", 1)
                    .put("release_channel", "unknown"))
            socket.send(JSONObject().put("op", 2).put("d", d).toString())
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
                    scope.launch { delay(wait); synchronized(this@GatewayPresence) { if (pending != null && ws == null) open() } }
                }
            }
        }

        private fun close() {
            closed = true; ready = false
            activeGen = generation.incrementAndGet()
            heartbeatJob?.cancel(); heartbeatJob = null
            ws?.close(1000, null); ws = null; seq = null
        }
    }

    // ---------------------------------------------------------------- http (using HttpURLConnection for OAuth, like YumaPlayer)
    private fun exchangeCode(code: String, verifier: String): JSONObject {
        return postFormRaw("https://discord.com/api/oauth2/token", mapOf(
            "client_id" to APP_ID, "grant_type" to "authorization_code",
            "code" to code, "redirect_uri" to REDIRECT, "code_verifier" to verifier))
    }

    private fun refreshToken(refresh: String): JSONObject {
        return postFormRaw("https://discord.com/api/oauth2/token", mapOf(
            "client_id" to APP_ID, "grant_type" to "refresh_token", "refresh_token" to refresh))
    }

    private fun fetchUser(accessToken: String): JSONObject {
        val conn = (URL("https://discord.com/api/v10/users/@me").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 12000; readTimeout = 12000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Accept", "application/json")
        }
        return conn.readJsonResponse()
    }

    private fun postFormRaw(url: String, params: Map<String, String>): JSONObject {
        val body = params.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 12000; readTimeout = 12000; doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return conn.readJsonResponse()
    }

    private fun HttpURLConnection.readJsonResponse(): JSONObject {
        val status = responseCode
        val stream = if (status in 200..299) inputStream else errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        disconnect()
        if (status !in 200..299) throw IOException("Discord HTTP $status: ${text.take(200)}")
        return JSONObject(text)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        val APP_ID: String = BuildConfig.DISCORD_APP_ID
        val REDIRECT = "discord-$APP_ID:/authorize/callback"
        private val rng = SecureRandom()
        fun randomUrlSafe(bytes: Int): String = ByteArray(bytes).also { rng.nextBytes(it) }.let {
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(it)
        }
        fun challenge(verifier: String): String =
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    }
}
