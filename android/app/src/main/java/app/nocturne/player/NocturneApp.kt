package app.nocturne.player

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import app.nocturne.player.data.*
import app.nocturne.player.update.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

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
    val updates = UpdateManager(app, prefs, scope)
    /** Songs you've streamed stay on the phone (up to 400 MB) and play again without a connection. */
    val mediaCache by lazy {
        SimpleCache(File(app.cacheDir, "songs"), LeastRecentlyUsedCacheEvictor(400L * 1024 * 1024), StandaloneDatabaseProvider(app))
    }
    /** Short messages for the screen ("Couldn't play …"). */
    val lastError = MutableStateFlow<String?>(null)
    val ready = MutableStateFlow(false)

    /** Startup: last catalog first (instant + offline), then the old app's data, then the network. */
    fun start() = scope.launch {
        catalog.loadCached()
        ready.value = true
        runCatching { LegacyMigration(app, prefs, library, db).runIfNeeded() }
        catalog.refresh()
        account.refreshOverrides()
        runCatching { account.sync() }
        if (prefs.get(Prefs.K.deviceMusic, false) && local.hasAudioPermission()) runCatching { local.scanDevice() }
        runCatching { local.rescanFolders() }
    }
}

open class NocturneApp : Application() {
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
