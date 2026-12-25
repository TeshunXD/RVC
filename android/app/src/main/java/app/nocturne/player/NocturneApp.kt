package app.nocturne.player

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.SimpleCache
import app.nocturne.player.data.*
import app.nocturne.player.playback.SongCacheEvictor
import app.nocturne.player.playback.AudioEffects
import app.nocturne.player.playback.EqSettings
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import app.nocturne.player.update.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import okio.Path.Companion.toOkioPath

/** One place that owns the app's long-lived pieces. Created once per process. */
@OptIn(UnstableApi::class)
class Graph(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = NocturneDb.open(app)
    val prefs = Prefs(app)
    val library = Library(db, prefs, scope)
    val catalog = Catalog(app, db)
    val local = LocalMusic(app, db)
    val account = Account(app, prefs, library, catalog, scope)
    /** Public play counts, profiles and your stats. */
    val social = Social(app.filesDir, db.playEvents(), scope, { account.user.value?.username }, { catalog.siteApi }) { path, method, body, auth, onlyAs -> account.api(path, method, body, auth, onlyAs) }
        .also { account.beforeSignOut = it::send }
    val updates = UpdateManager(app, prefs, scope)
    /** "Listening to" on your Discord profile (Settings > Discord). */
    val discord = Discord(app, prefs, scope)
    /** Songs you've streamed stay on the phone (up to the size chosen in Settings) and play again without a connection. */
    val cacheEvictor = SongCacheEvictor(SongCacheEvictor.DEFAULT_MB * SongCacheEvictor.MB, File(app.cacheDir, "songs"))
    val mediaCache by lazy { SimpleCache(File(app.cacheDir, "songs"), cacheEvictor, StandaloneDatabaseProvider(app)) }

    /** Follow the limit chosen in Settings; shrink right away when it gets smaller. */
    private fun watchCacheLimit() = scope.launch(Dispatchers.IO) {
        prefs.flow(Prefs.K.cacheLimitMb, SongCacheEvictor.DEFAULT_MB).collect { mb ->
            cacheEvictor.limitBytes = mb * SongCacheEvictor.MB
            cacheEvictor.active = true
            runCatching { cacheEvictor.trim(mediaCache) }
        }
    }

    /** Changes made offline wait as "unsynced"; send them as soon as the phone is online again. */
    private fun syncWhenOnline() = runCatching {
        app.getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                scope.launch { runCatching { social.send() }; social.refreshStats(60_000) }
                newSongs(60_000)
                scope.launch { if (account.user.value != null && prefs.get(Prefs.K.syncDirty, false)) runCatching { account.sync() } }
            }
        })
    }

    /** New songs, if the list is older than [maxAge] ms (startup loads its own). */
    fun newSongs(maxAge: Long) = scope.launch { if (!starting && catalog.fetch(maxAge)) account.refreshOverrides() }

    /** The app is on screen again. */
    fun shown() = scope.launch {
        newSongs(60_000)
        social.refreshStats(60_000)
        runCatching { social.send() }
        if (account.user.value != null && social.mine.value == null) runCatching { social.loadMine() }
    }

    /** Drop cached copies that can never play again (older mixes, removed songs, the unused format). */
    suspend fun cleanCache(): Long = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val lossless = prefs.get(Prefs.K.lossless, true)
        val tracks = db.tracks().all().first()
        val wanted = tracks.flatMap { t -> listOfNotNull(if (lossless && t.losslessUri != null) t.losslessUri else t.uri) }.filter { it.startsWith("http") }.toSet()
        if (wanted.isEmpty()) 0L else SongCacheEvictor.removeStale(mediaCache, wanted, cacheEvictor.protectedKey)
    }
    /** The phone's equalizer and bass boost, on the player's audio session. */
    val effects by lazy { AudioEffects(app) }
    val eqSettings = prefs.data.map { p ->
        EqSettings(p[Prefs.K.eqOn] ?: false, p[Prefs.K.eqPreset] ?: -1, EqSettings.decodeLevels(p[Prefs.K.eqLevels]), p[Prefs.K.bassBoost] ?: 0)
    }
    /** What is playing right now, read from the stream ("FLAC · 24-bit · 48 kHz"). */
    val audioQuality = MutableStateFlow<String?>(null)
    /** Short messages for the screen ("Couldn't play …"). */
    val lastError = MutableStateFlow<String?>(null)
    val ready = MutableStateFlow(false)

    @Volatile internal var starting = true; private set

    /** Startup: last catalog first (instant + offline), then the old app's data, then the network. */
    fun start() = scope.launch {
        watchCacheLimit()
        syncWhenOnline()
        social.loadSaved()
        scope.launch { account.user.map { it?.username }.distinctUntilChanged().collect { social.userChanged(it) } }
        catalog.loadCached()
        ready.value = true
        runCatching { LegacyMigration(app, prefs, library, db).runIfNeeded() }
        catalog.refresh()
        runCatching { cleanCache() }
        starting = false
        account.refreshOverrides()
        runCatching { account.sync() }
        runCatching { social.send() }
        social.refreshStats(60_000)
        // covers from phone music used to live in the cache; they're re-made in app storage by the scans below
        runCatching { File(app.cacheDir, "art").takeIf { it.exists() }?.deleteRecursively() }
        if (prefs.get(Prefs.K.deviceMusic, false) && local.hasAudioPermission()) runCatching { local.scanDevice() }
        runCatching { local.rescanFolders() }
    }
}

open class NocturneApp : Application(), coil3.SingletonImageLoader.Factory {
    /** One image loader for the whole app. Artwork has its own disk cache (64 MB), apart from the song cache,
     *  and the memory cache is capped so big covers don't crowd out playback. */
    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader = coil3.ImageLoader.Builder(context)
        .memoryCache { coil3.memory.MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
        .diskCache { coil3.disk.DiskCache.Builder().directory(java.io.File(cacheDir, "artwork-cache").toOkioPath() /* not "art": that holds covers taken from music on the phone */).maxSizeBytes(64L * 1024 * 1024).build() }
        .build()

    lateinit var graph: Graph; private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(UpdateManager.CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "When a new version of Nocturne is ready"
            })
        }
        graph.start()
        graph.updates.schedule()
    }
}
