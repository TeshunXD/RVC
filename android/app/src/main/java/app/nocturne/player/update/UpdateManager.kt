package app.nocturne.player.update

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import app.nocturne.player.BuildConfig
import app.nocturne.player.MainActivity
import app.nocturne.player.NocturneApp
import app.nocturne.player.R
import app.nocturne.player.data.Prefs
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** What /updates/latest.json describes. */
data class Release(
    val versionName: String,
    val versionCode: Int,
    val url: String,
    val size: Long,
    val sha256: String,
    val notes: String,
    val minSdk: Int,
    val channel: String,
    val published: String?,
) {
    companion object {
        /** Parses and checks the manifest; throws with a readable message when it's unusable. */
        fun parse(text: String, manifestUrl: String): Release {
            val j = JSONObject(text)
            val r = Release(
                versionName = j.getString("versionName"),
                versionCode = j.getInt("versionCode"),
                url = URL(URL(manifestUrl), j.getString("url")).toString(),
                size = j.optLong("size", -1),
                sha256 = j.getString("sha256").lowercase(),
                notes = j.optString("notes", ""),
                minSdk = j.optInt("minSdk", 24),
                channel = j.optString("channel", "stable"),
                published = j.optString("published").takeIf { it.isNotBlank() },
            )
            require(r.sha256.matches(Regex("[0-9a-f]{64}"))) { "The update's checksum is missing or malformed" }
            require(r.url.startsWith("https://")) { "The update must be downloaded over HTTPS" }
            return r
        }
    }
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAt: Long) : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val done: Long, val total: Long) : UpdateState
    data class Ready(val release: Release, val file: File) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val message: String, val release: Release? = null) : UpdateState
}

/**
 * In-app updates, from Nocturne's own server (Cloudflare R2 behind the Worker):
 *  check latest.json -> download the APK in the background -> check size, SHA-256 and that it is
 *  signed with the same key as this app -> hand it to Android's PackageInstaller.
 *
 * Android always shows its own confirmation before installing (and the first time asks you to allow
 * "Install unknown apps" for Nocturne). Nothing here bypasses that, and updates never install silently.
 * Your library, playlists, account and settings live in the app's storage and are kept by the update.
 */
class UpdateManager(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    val dir get() = File(ctx.noBackupFilesDir, "updates").apply { mkdirs() }
    fun apkFile(r: Release) = File(dir, "nocturne-${r.versionCode}.apk")
    val installedCode: Long get() = info().let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() }
    val installedName: String get() = info().versionName ?: BuildConfig.VERSION_NAME

    private fun info(): PackageInfo = ctx.packageManager.getPackageInfo(ctx.packageName, 0)

    init {
        // after an update (or if a newer version is already installed), the downloaded file isn't needed
        scope.launch(Dispatchers.IO) { dir.listFiles()?.forEach { f -> codeOf(f)?.let { if (it <= installedCode) f.delete() } } }
        // keep the screen in step with a download running in WorkManager (also after the app was closed)
        scope.launch(Dispatchers.Main) {
            WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(DOWNLOAD_WORK).collect { list -> list.firstOrNull()?.let(::onDownloadInfo) }
        }
    }

    private fun codeOf(f: File) = Regex("""nocturne-(\d+)\.apk""").matchEntire(f.name)?.groupValues?.get(1)?.toLongOrNull()

    // ---------------------------------------------------------------- check
    /** Fetches latest.json. [manual] = the "Check for updates" button (always shows a result). */
    suspend fun check(manual: Boolean = false): UpdateState {
        val busy = _state.value
        if (busy is UpdateState.Downloading || busy is UpdateState.Installing) return busy
        if (manual) _state.value = UpdateState.Checking
        val result = try {
            val r = fetchManifest()
            when {
                r.versionCode <= installedCode -> UpdateState.UpToDate(System.currentTimeMillis())
                r.minSdk > Build.VERSION.SDK_INT -> UpdateState.Failed("Version ${r.versionName} needs a newer Android version than this phone has", r)
                apkFile(r).let { it.exists() && it.length() == r.size } && verifyFile(apkFile(r), r) == null -> UpdateState.Ready(r, apkFile(r))
                else -> UpdateState.Available(r)
            }
        } catch (e: Exception) {
            if (manual) UpdateState.Failed(friendly(e)) else return _state.value
        }
        _state.value = result
        return result
    }

    private suspend fun fetchManifest(): Release = withContext(Dispatchers.IO) {
        val channel = prefs.get(Prefs.K.updateChannel, BuildConfig.UPDATE_CHANNEL)
        val url = if (channel == "stable") BuildConfig.UPDATE_MANIFEST else BuildConfig.UPDATE_MANIFEST.replace("latest.json", "latest-$channel.json")
        val c = (URL("$url?t=${System.currentTimeMillis() / 60000}").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 15000; setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "Nocturne-Android/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (c.responseCode == 404) throw IOException("No release has been published yet")
            if (c.responseCode !in 200..299) throw IOException("The update server answered ${c.responseCode}")
            Release.parse(c.inputStream.bufferedReader().readText(), url)
        } finally { c.disconnect() }
    }

    // ---------------------------------------------------------------- download (WorkManager: keeps going in the background)
    fun download(r: Release) {
        _state.value = UpdateState.Downloading(r, 0, r.size)
        val req = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf("release" to toJson(r)))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(DOWNLOAD_WORK, ExistingWorkPolicy.KEEP, req)
    }

    fun cancelDownload() {
        WorkManager.getInstance(ctx).cancelUniqueWork(DOWNLOAD_WORK)
        val r = (_state.value as? UpdateState.Downloading)?.release
        dir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
        _state.value = r?.let { UpdateState.Available(it) } ?: UpdateState.Idle
    }

    private fun onDownloadInfo(w: WorkInfo) {
        val r = (w.progress.getString("release") ?: w.outputData.getString("release"))?.let(::fromJson) ?: return
        _state.value = when (w.state) {
            WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED ->
                UpdateState.Downloading(r, w.progress.getLong("done", 0), w.progress.getLong("total", r.size)).takeIf { _state.value !is UpdateState.Installing } ?: return
            WorkInfo.State.SUCCEEDED -> if (_state.value is UpdateState.Installing) return else UpdateState.Ready(r, apkFile(r))
            WorkInfo.State.FAILED -> UpdateState.Failed(w.outputData.getString("error") ?: "The download failed", r)
            WorkInfo.State.CANCELLED -> return
        }
    }

    // ---------------------------------------------------------------- verify
    /** Null when the file is the release we expect; otherwise why it isn't. */
    fun verifyFile(f: File, r: Release): String? {
        if (r.size > 0 && f.length() != r.size) return "The download is incomplete"
        if (sha256(f) != r.sha256) return "The download is damaged (checksum mismatch)"
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val apk = pm.getPackageArchiveInfo(f.path, flags) ?: return "The download isn't a valid app"
        if (apk.packageName != ctx.packageName) return "The download is for a different app"
        val code = if (Build.VERSION.SDK_INT >= 28) apk.longVersionCode else @Suppress("DEPRECATION") apk.versionCode.toLong()
        if (code != r.versionCode.toLong()) return "The download's version doesn't match the release"
        if (code <= installedCode) return "This version is already installed"
        val mine = certs(pm.getPackageInfo(ctx.packageName, flags))
        val theirs = certs(apk)
        if (theirs.isEmpty() || mine.isEmpty() || !theirs.any { it in mine }) return "The update isn't signed by Nocturne's key"
        return null
    }

    @Suppress("DEPRECATION")
    private fun certs(p: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } else p.signatures
        return sigs.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    }

    // ---------------------------------------------------------------- install
    fun canInstall() = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** The "Install unknown apps" switch for Nocturne (Android asks for it once). */
    fun permissionIntent(): Intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))

    /** Hands the verified APK to Android's installer; Android then shows its own confirmation. */
    fun install(r: Release) = scope.launch(Dispatchers.IO) {
        val f = apkFile(r)
        val problem = if (!f.exists()) "The download is missing" else verifyFile(f, r)
        if (problem != null) { f.delete(); _state.value = UpdateState.Failed("$problem. Download it again", r); return@launch }
        _state.value = UpdateState.Installing(r)
        try {
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(ctx.packageName)
                setSize(f.length())
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                if (Build.VERSION.SDK_INT >= 26) setInstallReason(PackageManager.INSTALL_REASON_USER)
            }
            installer.mySessions.filter { it.appPackageName == ctx.packageName }.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                f.inputStream().use { input -> s.openWrite("nocturne.apk", 0, f.length()).use { out -> input.copyTo(out, 1 shl 16); s.fsync(out) } }
                val intent = Intent(ctx, InstallReceiver::class.java).putExtra("code", r.versionCode)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                s.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
            }
        } catch (e: Exception) {
            _state.value = UpdateState.Failed("Couldn't start the installer: ${e.message ?: e.javaClass.simpleName}", r)
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        val r = (_state.value as? UpdateState.Installing)?.release ?: (_state.value as? UpdateState.Ready)?.release
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.UpToDate(System.currentTimeMillis())
            PackageInstaller.STATUS_FAILURE_ABORTED -> r?.let { UpdateState.Ready(it, apkFile(it)) } ?: UpdateState.Idle  // you tapped Cancel
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Failed("Not enough storage to install the update", r)
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                UpdateState.Failed("Android refused the update (it doesn't match the installed app). ${message.orEmpty()}".trim(), r)
            PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateState.Failed("Installing was blocked on this phone. ${message.orEmpty()}".trim(), r)
            else -> UpdateState.Failed("The update didn't install. ${message.orEmpty()}".trim(), r)
        }
    }

    // ---------------------------------------------------------------- background checks
    /** Checks about twice a day while the phone has a connection. */
    fun schedule() {
        val req = PeriodicWorkRequestBuilder<CheckWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(1, TimeUnit.HOURS)
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(CHECK_WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    @SuppressLint("MissingPermission")
    internal fun notifyAvailable(r: Release, ready: Boolean) {
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(ctx, 7, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "updates")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle(if (ready) "Nocturne ${r.versionName} is ready to install" else "Nocturne ${r.versionName} is available")
            .setContentText(r.notes.lineSequence().firstOrNull { it.isNotBlank() }?.trimStart('-', '*', ' ') ?: "Tap to see what's new")
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.notes.ifBlank { "Tap to see what's new" }))
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(NOTIFY_ID, n)
    }

    fun clearNotification() = ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFY_ID)

    companion object {
        const val CHANNEL = "updates"
        const val NOTIFY_ID = 4242
        const val CHECK_WORK = "update-check"
        const val DOWNLOAD_WORK = "update-download"

        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s -> val buf = ByteArray(1 shl 16); while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
            return hex(md.digest())
        }
        fun toJson(r: Release) = JSONObject().put("versionName", r.versionName).put("versionCode", r.versionCode).put("url", r.url).put("size", r.size)
            .put("sha256", r.sha256).put("notes", r.notes).put("minSdk", r.minSdk).put("channel", r.channel).put("published", r.published ?: "").toString()
        fun fromJson(s: String) = Release.parse(s, "https://localhost/")

        /** "1.2.10" > "1.2.9"; used only for display ordering, versionCode decides updates. */
        fun compareVersions(a: String, b: String): Int {
            val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }; val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) { val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (d != 0) return d }
            return 0
        }

        fun friendly(e: Throwable): String = when (e) {
            is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "Can't reach the update server. Check your connection"
            else -> e.message ?: "Couldn't check for updates"
        }
    }
}

/** Downloads the APK (resuming a partial file), then verifies it before saying it's ready. */
class DownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as NocturneApp
        val um = app.graph.updates
        val json = inputData.getString("release") ?: return@withContext Result.failure()
        val r = UpdateManager.fromJson(json)
        val out = um.apkFile(r)
        val part = File(out.path + ".part")
        try {
            if (!(out.exists() && um.verifyFile(out, r) == null)) {
                var have = if (part.exists()) part.length() else 0L
                val c = (URL(r.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000; readTimeout = 30000
                    setRequestProperty("User-Agent", "Nocturne-Android/${BuildConfig.VERSION_NAME}")
                    if (have > 0) setRequestProperty("Range", "bytes=$have-")
                }
                try {
                    val code = c.responseCode
                    if (code == 200) have = 0 else if (code != 206) throw IOException("The update server answered $code")
                    val total = if (r.size > 0) r.size else have + c.contentLengthLong
                    java.io.FileOutputStream(part, have > 0).use { o ->
                        c.inputStream.use { i ->
                            val buf = ByteArray(1 shl 16)
                            var last = 0L
                            while (true) {
                                if (isStopped) return@withContext Result.failure()
                                val n = i.read(buf); if (n < 0) break
                                o.write(buf, 0, n); have += n
                                if (have - last > 256 * 1024) { last = have; setProgress(workDataOf("release" to json, "done" to have, "total" to total)) }
                            }
                        }
                    }
                } finally { c.disconnect() }
                out.delete(); part.renameTo(out)
            }
            val problem = um.verifyFile(out, r)
            if (problem != null) {
                out.delete()
                return@withContext Result.failure(workDataOf("release" to json, "error" to "$problem. Try downloading it again"))
            }
            if (!isActivityVisible()) um.notifyAvailable(r, ready = true)
            Result.success(workDataOf("release" to json))
        } catch (e: IOException) {
            if (runAttemptCount < 3) Result.retry()
            else Result.failure(workDataOf("release" to json, "error" to UpdateManager.friendly(e)))
        }
    }

    private fun isActivityVisible() = MainActivity.visible
}

/** Twice-daily check; notifies about a new version (and pre-downloads it on Wi-Fi when you allow that). */
class CheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val g = (applicationContext as NocturneApp).graph
        val s = g.updates.check(manual = false)
        if (s is UpdateState.Available || s is UpdateState.Ready) {
            val r = if (s is UpdateState.Available) s.release else (s as UpdateState.Ready).release
            if (g.prefs.get(Prefs.K.dismissedUpdate, 0) == r.versionCode) return Result.success()
            val cm = applicationContext.getSystemService(android.net.ConnectivityManager::class.java)
            if (s is UpdateState.Available && g.prefs.get(Prefs.K.autoUpdate, true) && !cm.isActiveNetworkMetered) g.updates.download(r)
            else g.updates.notifyAvailable(r, ready = s is UpdateState.Ready)
        }
        return Result.success()
    }
}

/** PackageInstaller's answer: asks you to confirm, or reports how the install went. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
            ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        (ctx.applicationContext as NocturneApp).graph.updates.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
