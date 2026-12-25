package app.nocturne.player.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nocturne.player.BuildConfig
import app.nocturne.player.data.Account
import app.nocturne.player.data.LocalMusic
import app.nocturne.player.data.Prefs
import app.nocturne.player.playback.SongCacheEvictor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import app.nocturne.player.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen() {
    val app = LocalApp.current
    val g = app.graph
    val ctx = LocalContext.current
    val user by g.account.user.collectAsState()
    val syncing by g.account.syncing.collectAsState()
    val lossless by g.prefs.flow(Prefs.K.lossless, true).collectAsState(true)
    val soundCheck by g.prefs.flow(Prefs.K.soundCheck, true).collectAsState(true)
    val deviceMusic by g.prefs.flow(Prefs.K.deviceMusic, false).collectAsState(false)
    val autoUpdate by g.prefs.flow(Prefs.K.autoUpdate, true).collectAsState(true)
    val accent by g.prefs.flow(Prefs.K.accent, "#fa2d48").collectAsState("#fa2d48")
    val folders by g.db.folders().all().collectAsState(emptyList())
    var signIn by remember { mutableStateOf(false) }
    var changePw by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf<String?>(null) }
    var cacheBytes by remember { mutableLongStateOf(0) }
    val cacheLimit by g.prefs.flow(Prefs.K.cacheLimitMb, SongCacheEvictor.DEFAULT_MB).collectAsState(SongCacheEvictor.DEFAULT_MB)
    var lowStorage by remember { mutableStateOf(false) }
    LaunchedEffect(cacheLimit) {
        cacheBytes = withContext(Dispatchers.IO) { dirSize(File(ctx.cacheDir, "songs")) }
        lowStorage = g.cacheEvictor.effectiveLimit() < cacheLimit * SongCacheEvictor.MB
    }

    val audioPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) app.scope.launch {
            g.prefs.set(Prefs.K.deviceMusic, true); scanning = "Looking for music on your phone…"
            val n = runCatching { g.local.scanDevice() }.getOrDefault(0); scanning = null; app.toast("Found ${plural(n, "song")} on your phone")
        } else app.toast("Nocturne needs access to your music to show it")
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) app.scope.launch {
            scanning = "Reading the folder…"
            val n = runCatching { g.local.addFolder(uri) }.getOrElse { app.toast("Couldn't read that folder"); -1 }
            scanning = null; if (n >= 0) app.toast("Added ${plural(n, "song")}")
        }
    }

    LargeTitlePage("Settings", back = true) {

        // ---------------------------------------------------------------- account
        item { Group("Account") }
        item {
            if (user == null) {
                Setting("Not signed in", "Sign in to keep your playlists, likes and history in sync with the website and your other devices, count your plays and set up a profile.") {
                    Button(onClick = { signIn = true }, shape = RoundedCornerShape(50)) { Text("Sign in") }
                }
            } else {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primary, CircleShape), Alignment.Center) { Text(user!!.username.take(1).uppercase(), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        myPicture()?.let { coil3.compose.AsyncImage(it, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.matchParentSize().clip(CircleShape)) } }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(user!!.username, fontWeight = FontWeight.SemiBold)
                        Text(if (syncing) "Syncing…" else if (user!!.admin) "Admin • synced" else "Synced", style = MaterialTheme.typography.bodyMedium)
                    }
                    IconButton(onClick = { app.scope.launch { runCatching { g.account.sync() }.onFailure { app.toast(it.message ?: "Sync failed") }.onSuccess { app.toast("Synced") } } }) { Icon(Icons.Default.Sync, "Sync now") }
                }
                val profile by g.social.mine.collectAsState()
                Setting("Your profile", if (profile?.public == true) "Public. Other people can find you" else "Private. Only you can see it") {
                    TextButton(onClick = { app.user(user!!.username) }) { Text("View") }
                    TextButton(onClick = { app.go("profile/edit/false") }) { Text("Edit") }
                }
                SettingLink("Your stats") { app.go("stats") }
                ArtistSettings(user!!.admin)
                SettingLink("Change password") { changePw = true }
                SettingLink("Switch account") { signIn = true }
                SettingLink("Sign out") { confirm = "signout" }
            }
        }

        // ---------------------------------------------------------------- playback
        item { Group("Playback") }
        item { Toggle("Lossless audio", "Play FLAC when a song has it. Uses more data.", lossless) { v -> app.scope.launch { g.prefs.set(Prefs.K.lossless, v) } } }
        item { Toggle("Sound Check", "Play every song at the same loudness.", soundCheck) { v -> app.scope.launch { g.prefs.set(Prefs.K.soundCheck, v) } } }
        if (g.effects.info != null) item { SettingLink("Equalizer") { app.go("equalizer") } }
        item {
            Setting("Song cache", "${mb(cacheBytes)} of songs you've played are kept for offline listening. Oldest are removed first; music on your phone is never touched.") {
                TextButton(onClick = { confirm = "cache" }) { Text("Clear") }
            }
        }
        item {
            Setting("Cache size", if (lowStorage) "Your phone is low on storage, so Nocturne keeps less than this for now." else null) {
                var open by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { open = true }) { Text(if (cacheLimit >= 1000) "${cacheLimit / 1000} GB" else "$cacheLimit MB") }
                    DropdownMenu(open, { open = false }, containerColor = N.elev2) {
                        SongCacheEvictor.CHOICES.forEach { c ->
                            DropdownMenuItem(text = { Text(if (c >= 1000) "${c / 1000} GB" else "$c MB", color = if (c == cacheLimit) LocalAccent.current else N.text) },
                                onClick = { open = false; app.scope.launch { g.prefs.set(Prefs.K.cacheLimitMb, c); delay(300); cacheBytes = withContext(Dispatchers.IO) { dirSize(File(ctx.cacheDir, "songs")) } } })
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------------- your music
        item { Group("Music on this phone") }
        item {
            Toggle("Show music on this phone", "Songs from your phone's music library appear next to Nocturne's. They play in place and are never uploaded.", deviceMusic) { v ->
                if (v) audioPerm.launch(LocalMusic.audioPermission)
                else app.scope.launch { g.prefs.set(Prefs.K.deviceMusic, false); g.local.forgetDevice() }
            }
        }
        item {
            Setting("Music folders", "Pick folders with MP3, FLAC, WAV, M4A or OGG files. Nocturne reads them where they are, nothing is copied.") {
                TextButton(onClick = { folderPicker.launch(null) }) { Text("Add") }
            }
        }
        folders.forEach { f ->
            item(key = f.uri) {
                val ok = remember(f.uri) { g.local.hasAccess(f.uri) }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Folder, null, tint = N.sub); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name, fontWeight = FontWeight.Medium)
                        Text(if (ok) plural(f.songCount, "song") else "Access lost. Remove and add it again", style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp)
                    }
                    IconButton(onClick = { app.scope.launch { scanning = "Rescanning…"; runCatching { g.local.scanFolder(f.uri) }; scanning = null } }) { Icon(Icons.Default.Refresh, "Rescan", tint = N.sub) }
                    IconButton(onClick = { app.scope.launch { g.local.removeFolder(f.uri) } }) { Icon(Icons.Default.Close, "Remove", tint = N.sub) }
                }
            }
        }

        // ---------------------------------------------------------------- discord
        item { Group("Discord") }
        item { DiscordSection() }

        // ---------------------------------------------------------------- songs
        item { Group("Songs") }
        item {
            var busy by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("New songs load by themselves while the app is open.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                OutlinedButton(enabled = !busy, onClick = {
                    busy = true
                    app.scope.launch {
                        val had = g.library.state.value.tracks.map { it.id }.toSet()
                        val ok = try { g.catalog.fetch() } finally { busy = false }
                        val new = if (ok) g.db.tracks().all().first().count { it.source == "catalog" && it.id !in had } else 0
                        app.toast(when {
                            !ok -> "Couldn't load the song list. Check your connection."
                            new > 0 -> "${plural(new, "new song")} added"
                            g.catalog.live -> "Songs are up to date"
                            else -> "No new songs yet. Brand new ones can take 5 minutes, so try again soon."
                        })
                    }
                }, shape = RoundedCornerShape(50)) { Text(if (busy) "Refreshing" else "Refresh songs") }
            }
        }

        // ---------------------------------------------------------------- updates
        item { Group("App updates") }
        item { UpdatesSection() }
        item { Toggle("Download updates automatically", "On Wi-Fi, new versions download in the background. You still confirm every install.", autoUpdate) { v -> app.scope.launch { g.prefs.set(Prefs.K.autoUpdate, v) } } }

        // ---------------------------------------------------------------- look
        item { Group("Appearance") }
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                N.accents.forEach { hex ->
                    val c = parseColor(hex)
                    Box(Modifier.padding(end = 10.dp).size(34.dp).clip(CircleShape).background(c).then(if (hex.equals(accent, true)) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                        .clickable { app.scope.launch { g.prefs.set(Prefs.K.accent, hex) } })
                }
            }
        }

        // ---------------------------------------------------------------- data
        item { Group("Your data") }
        item { SettingLink("Clear listening history") { confirm = "history" } }
        item { SettingLink("Clear Liked Songs") { confirm = "likes" } }
        item {
            val hidden by g.library.dismissed.collectAsState()
            if (hidden.isNotEmpty()) SettingLink("Show hidden suggestions again (${hidden.size})") { g.library.resetDismissed() }
        }
        item {
            Text("Nocturne ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nMusic streams from Nocturne's library and is never bundled into the app.",
                style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp, modifier = Modifier.padding(16.dp, 24.dp))
        }
    }

    if (scanning != null) AlertDialog({}, confirmButton = {}, containerColor = N.elev, text = {
        Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(16.dp)); Text(scanning!!) }
    })
    if (signIn) SignInDialog { signIn = false }
    if (changePw) ChangePasswordDialog { changePw = false }
    when (confirm) {
        "signout" -> ConfirmDialog("Sign out?", "Your account's library stays on the server. This phone goes back to the library you had before signing in.", "Sign out", { confirm = null }) {
            confirm = null; app.scope.launch { g.account.signOut(); app.toast("Signed out") }
        }
        "history" -> ConfirmDialog("Clear listening history?", "Recently played, play counts, skips and your stats will be cleared. The public totals on songs and artists stay.", "Clear", { confirm = null }) { confirm = null; app.clearHistory() }
        "likes" -> ConfirmDialog("Clear Liked Songs?", "All songs will be removed from Liked Songs.", "Clear", { confirm = null }) { confirm = null; g.library.clearLikes() }
        "cache" -> ConfirmDialog("Clear song cache?", "Songs will download again next time you play them.", "Clear", { confirm = null }) {
            confirm = null
            app.scope.launch(Dispatchers.IO) { g.mediaCache.keys.toList().forEach { runCatching { g.mediaCache.removeResource(it) } }; cacheBytes = dirSize(File(ctx.cacheDir, "songs")) }
        }
    }
}

@Composable
fun DiscordSection() {
    val app = LocalApp.current
    val d = app.graph.discord
    val ctx = LocalContext.current
    val user by d.user.collectAsState()
    val error by d.error.collectAsState()
    val on by app.graph.prefs.flow(Prefs.K.discordPresence, true).collectAsState(true)
    var confirmOff by remember { mutableStateOf(false) }
    if (user == null) {
        Setting("Show what you're playing", "Connect Discord and your profile shows \u201cListening to Nocturne\u201d with the song, artist and cover while music plays. You sign in on Discord's own page; Nocturne never sees your password.") {
            TextButton(onClick = { d.signIn(ctx) }) { Text("Connect") }
        }
    } else {
        Toggle("Show what you're playing", "Connected as $user. Your Discord profile shows the song while it plays and clears when you pause.", on) { v -> d.setEnabled(v) }
        SettingLink("Disconnect Discord") { confirmOff = true }
    }
    error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
    if (confirmOff) ConfirmDialog("Disconnect Discord?", "Your profile stops showing what you play, and Nocturne forgets the Discord sign-in.", "Disconnect", { confirmOff = false }) {
        confirmOff = false; d.signOut()
    }
}

@Composable
fun UpdatesSection() {
    val app = LocalApp.current
    val um = app.graph.updates
    val ctx = LocalContext.current
    val s by um.state.collectAsState()
    var showNotes by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(N.elev).padding(14.dp)) {
        Text("Installed: ${um.installedName}", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        when (val st = s) {
            UpdateState.Idle -> Text("Nocturne checks for updates when it opens and twice a day.", style = MaterialTheme.typography.bodyMedium)
            UpdateState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Checking…") }
            is UpdateState.UpToDate -> Text("You're up to date. Checked ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(st.checkedAt))}.", style = MaterialTheme.typography.bodyMedium)
            is UpdateState.Available -> Text("Version ${st.release.versionName} is available (${mb(st.release.size)}).", color = MaterialTheme.colorScheme.primary)
            is UpdateState.Downloading -> {
                Text("Downloading ${st.release.versionName}… ${mb(st.done)} of ${mb(st.total)}")
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { if (st.total > 0) st.done.toFloat() / st.total else 0f }, modifier = Modifier.fillMaxWidth())
            }
            is UpdateState.Ready -> Text("Version ${st.release.versionName} is downloaded and verified.", color = MaterialTheme.colorScheme.primary)
            is UpdateState.Installing -> Text("Waiting for Android's installer… Confirm the update on the next screen.")
            is UpdateState.Failed -> Text(st.message, color = androidx.compose.ui.graphics.Color(0xFFFF8A80))
        }
        val release = when (val st = s) { is UpdateState.Available -> st.release; is UpdateState.Downloading -> st.release; is UpdateState.Ready -> st.release; is UpdateState.Failed -> st.release; is UpdateState.Installing -> st.release; else -> null }
        if (release != null && release.notes.isNotBlank()) {
            TextButton(onClick = { showNotes = !showNotes }, contentPadding = PaddingValues(0.dp)) { Text(if (showNotes) "Hide what's new" else "What's new in ${release.versionName}") }
            if (showNotes) Text(release.notes, style = MaterialTheme.typography.bodyMedium, fontSize = 13.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row {
            when (val st = s) {
                is UpdateState.Available -> Button(onClick = { um.download(st.release) }, shape = RoundedCornerShape(50)) { Text("Download") }
                is UpdateState.Downloading -> OutlinedButton(onClick = { um.cancelDownload() }, shape = RoundedCornerShape(50)) { Text("Cancel") }
                is UpdateState.Ready -> Button(onClick = {
                    if (!um.canInstall()) { app.toast("Allow Nocturne to install updates, then come back and tap Install"); ctx.startActivity(um.permissionIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    else um.install(st.release)
                }, shape = RoundedCornerShape(50)) { Text("Install") }
                is UpdateState.Failed -> if (st.release != null) Button(onClick = { um.download(st.release) }, shape = RoundedCornerShape(50)) { Text("Try again") }
                else -> {}
            }
            Spacer(Modifier.width(8.dp))
            if (s !is UpdateState.Downloading && s !is UpdateState.Installing && s !is UpdateState.Checking)
                OutlinedButton(onClick = { app.scope.launch { um.check(manual = true) } }, shape = RoundedCornerShape(50)) { Text("Check for updates") }
        }
    }
}

@Composable
private fun SignInDialog(onDone: () -> Unit) {
    val app = LocalApp.current
    var mode by remember { mutableStateOf("in") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() }, containerColor = N.elev,
        title = { Text(if (mode == "in") "Sign in to Nocturne" else "Create an account") },
        text = {
            Column {
                OutlinedTextField(username, { username = it.trim() }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                if (mode == "up") { Spacer(Modifier.height(8.dp)); OutlinedTextField(code, { code = it.trim() }, label = { Text("Invite code (if you have one)") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
                if (error != null) Text(error!!, color = androidx.compose.ui.graphics.Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                TextButton(onClick = { mode = if (mode == "in") "up" else "in"; error = null }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (mode == "in") "No account? Create one" else "Have an account? Sign in", fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && username.isNotBlank() && password.isNotBlank(), onClick = {
                busy = true; error = null
                app.scope.launch {
                    try {
                        if (mode == "in") app.graph.account.signIn(username, password) else app.graph.account.signUp(username, password, code)
                        onDone(); app.toast("Signed in as $username")
                    } catch (e: Account.ApiException) { error = e.message } catch (e: Exception) { error = e.message ?: "Something went wrong" }
                    busy = false
                }
            }) { if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(if (mode == "in") "Sign in" else "Create") }
        },
        dismissButton = { TextButton(onClick = onDone, enabled = !busy) { Text("Cancel", color = N.sub) } },
    )
}

@Composable
private fun ChangePasswordDialog(onDone: () -> Unit) {
    val app = LocalApp.current
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDone, containerColor = N.elev, title = { Text("Change password") },
        text = {
            Column {
                OutlinedTextField(old, { old = it }, label = { Text("Current password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(new, { new = it }, label = { Text("New password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                if (error != null) Text(error!!, color = androidx.compose.ui.graphics.Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(enabled = old.isNotBlank() && new.length >= 6, onClick = {
            app.scope.launch { try { app.graph.account.changePassword(old, new); onDone(); app.toast("Password changed") } catch (e: Exception) { error = e.message } }
        }) { Text("Change") } },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel", color = N.sub) } },
    )
}

// ---------------------------------------------------------------- building blocks
@Composable
internal fun Group(title: String) = Text(title.uppercase(), style = T.footnote, color = N.sub, modifier = Modifier.padding(start = 20.dp, top = 28.dp, bottom = 6.dp))

@Composable
internal fun Setting(title: String, body: String?, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = T.row, color = Color.White); if (body != null) Text(body, style = T.footnote, color = N.sub, modifier = Modifier.padding(top = 2.dp)) }
        Spacer(Modifier.width(12.dp)); trailing()
    }
}

@Composable
internal fun Toggle(title: String, body: String?, checked: Boolean, onChange: (Boolean) -> Unit) = Setting(title, body) { Switch(checked, onChange, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF34C759), checkedBorderColor = Color.Transparent, uncheckedThumbColor = Color.White, uncheckedTrackColor = N.elev3, uncheckedBorderColor = Color.Transparent)) }

@Composable
internal fun SettingLink(title: String, onClick: () -> Unit) = Text(title, style = T.row, color = LocalAccent.current, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp))

private fun dirSize(f: File): Long = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
fun mb(b: Long) = if (b <= 0) "0 MB" else "%.1f MB".format(b / 1048576.0)
