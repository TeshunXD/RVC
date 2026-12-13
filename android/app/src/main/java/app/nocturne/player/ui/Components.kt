package app.nocturne.player.ui

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import app.nocturne.player.Graph
import app.nocturne.player.data.LibraryState
import app.nocturne.player.data.TrackEntity
import app.nocturne.player.playback.PlayerConnection
import coil3.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Everything a screen needs. */
class AppState(val graph: Graph, val player: PlayerConnection, val nav: NavHostController, val scope: CoroutineScope, val snackbar: SnackbarHostState) {
    var menuFor by mutableStateOf<TrackMenuRequest?>(null)
    var addToPlaylist by mutableStateOf<List<String>?>(null)
    var nowPlayingOpen by mutableStateOf(false)

    fun go(route: String) { nowPlayingOpen = false; nav.navigate(route) { launchSingleTop = true } }
    fun album(name: String) = go("album/${Uri.encode(name)}")
    fun artist(name: String) = go("artist/${Uri.encode(name)}")
    fun playlist(id: String) = go("playlist/${Uri.encode(id)}")
    fun genre(name: String) = go("genre/${Uri.encode(name)}")
    fun toast(msg: String) = scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(msg) }
}

data class TrackMenuRequest(val track: TrackEntity, val playlistId: String? = null, val index: Int = -1)

val LocalApp = staticCompositionLocalOf<AppState> { error("no app") }

@Composable
fun lib(): LibraryState = LocalApp.current.graph.library.state.collectAsState().value

fun fmt(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
fun plural(n: Int, w: String) = "$n $w${if (n == 1) "" else "s"}"
fun totalLength(ts: List<TrackEntity>): String { val m = ts.sumOf { it.durationMs } / 60000; return if (m >= 60) "${m / 60} hr ${m % 60} min" else "$m min" }

// ---------------------------------------------------------------- artwork
@Composable
fun Art(url: String?, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(6.dp), icon: ImageVector = Icons.Default.MusicNote) {
    Box(modifier.size(size).clip(shape).background(N.elev2), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = N.muted, modifier = Modifier.size(size * 0.4f))
        if (url != null && url.startsWith("data:")) {
            val bmp = remember(url) { decodeDataUrl(url) }
            if (bmp != null) androidx.compose.foundation.Image(bmp, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        } else if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

@Composable
fun LikedArt(size: Dp) = Box(
    Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(Brush.linearGradient(listOf(Color(0xFF450AF5), Color(0xFFC4EFD9)))),
    contentAlignment = Alignment.Center,
) { Icon(Icons.Default.Favorite, null, tint = Color.White, modifier = Modifier.size(size * 0.42f)) }

// ---------------------------------------------------------------- rows
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    t: TrackEntity, onClick: () -> Unit, number: Int? = null, showArt: Boolean = true, playlistId: String? = null, index: Int = -1,
    subtitle: String? = null,
) {
    val app = LocalApp.current
    val playing = app.player.ui.collectAsState().value.currentId == t.id
    val liked = lib().isLiked(t.id)
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = { app.menuFor = TrackMenuRequest(t, playlistId, index) })
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) Text(
            if (playing) "♪" else "$number", Modifier.width(28.dp), color = if (playing) MaterialTheme.colorScheme.primary else N.sub,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (showArt) { Art(t.artUri, 48.dp, shape = RoundedCornerShape(4.dp)); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (playing) MaterialTheme.colorScheme.primary else N.text, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (t.losslessUri != null) { LosslessBadge(); Spacer(Modifier.width(5.dp)) }
                Text(subtitle ?: (listOf(t.artist) + listOfNotNull(t.featuring)).joinToString(", "), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontSize = 13.sp)
            }
        }
        if (liked) Icon(Icons.Default.Favorite, "Liked", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        IconButton(onClick = { app.menuFor = TrackMenuRequest(t, playlistId, index) }) { Icon(Icons.Default.MoreVert, "More", tint = N.sub) }
    }
}

@Composable
fun LosslessBadge() = Text(
    "LOSSLESS", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = N.sub,
    modifier = Modifier.background(N.elev2, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
)

@Composable
fun ListRow(title: String, subtitle: String?, onClick: () -> Unit, leading: @Composable () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        leading(); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontSize = 13.sp)
        }
        trailing?.invoke()
    }
}

// ---------------------------------------------------------------- cards and shelves
@Composable
fun MediaCard(title: String, subtitle: String?, art: String?, onClick: () -> Unit, round: Boolean = false, width: Dp = 148.dp, icon: ImageVector = Icons.Default.Album, artSlot: (@Composable () -> Unit)? = null) {
    Column(Modifier.width(width).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(6.dp)) {
        if (artSlot != null) artSlot() else Art(art, width - 12.dp, shape = if (round) CircleShape else RoundedCornerShape(6.dp), icon = icon)
        Spacer(Modifier.height(8.dp))
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
            modifier = if (round) Modifier.fillMaxWidth() else Modifier)
        if (subtitle != null) Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontSize = 12.5.sp)
    }
}

@Composable
fun SectionTitle(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 22.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action, color = N.sub, fontSize = 13.sp) }
    }
}

@Composable
fun <T> Shelf(title: String, items: List<T>, action: String? = null, onAction: () -> Unit = {}, card: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    SectionTitle(title, action, onAction)
    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(items) { card(it) } }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = N.muted, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(18.dp)); Button(onClick = onAction, shape = RoundedCornerShape(50)) { Text(action) } }
    }
}

@Composable
fun PlayButtons(onPlay: () -> Unit, onShuffle: () -> Unit, extra: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        extra()
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onShuffle) { Icon(Icons.Default.Shuffle, "Shuffle", tint = N.sub, modifier = Modifier.size(26.dp)) }
        Spacer(Modifier.width(8.dp))
        FilledIconButton(onClick = onPlay, modifier = Modifier.size(54.dp)) { Icon(Icons.Default.PlayArrow, "Play", modifier = Modifier.size(32.dp)) }
    }
}

// ---------------------------------------------------------------- song menu
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackMenu() {
    val app = LocalApp.current
    val req = app.menuFor ?: return
    val t = req.track
    val l = lib()
    val liked = l.isLiked(t.id)
    ModalBottomSheet(onDismissRequest = { app.menuFor = null }, containerColor = N.elev, dragHandle = { BottomSheetDefaults.DragHandle(color = N.muted) }) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(t.artUri, 52.dp); Spacer(Modifier.width(12.dp))
            Column { Text(t.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(t.artist, style = MaterialTheme.typography.bodyMedium) }
        }
        HorizontalDivider(color = N.line, modifier = Modifier.padding(vertical = 8.dp))
        fun act(f: () -> Unit) { f(); app.menuFor = null }
        MenuItem(if (liked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder, if (liked) "Remove from Liked Songs" else "Save to Liked Songs") {
            act { app.graph.library.toggleLike(t.id); app.toast(if (liked) "Removed from Liked Songs" else "Added to Liked Songs") }
        }
        MenuItem(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to playlist") { act { app.addToPlaylist = listOf(t.id) } }
        if (req.playlistId != null && req.index >= 0) MenuItem(Icons.Default.RemoveCircleOutline, "Remove from this playlist") {
            act { app.graph.library.removeFromPlaylist(req.playlistId, req.index) }
        }
        MenuItem(Icons.Default.SkipNext, "Play next") { act { app.player.playNext(listOf(t.id)); app.toast("Playing next") } }
        MenuItem(Icons.AutoMirrored.Filled.QueueMusic, "Add to queue") { act { app.player.addToQueue(listOf(t.id)); app.toast("Added to queue") } }
        MenuItem(Icons.Default.Album, "Go to album") { act { app.album(t.album) } }
        l.artistsOf(t).forEach { a -> MenuItem(Icons.Default.Person, "Go to $a") { act { app.artist(a) } } }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun MenuItem(icon: ImageVector, label: String, tint: Color = N.text, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = N.sub); Spacer(Modifier.width(18.dp)); Text(label, color = tint, fontSize = 15.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet() {
    val app = LocalApp.current
    val ids = app.addToPlaylist ?: return
    val l = lib()
    var naming by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = { app.addToPlaylist = null }, containerColor = N.elev) {
        Text("Add to playlist", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        ListRow("New playlist", null, { naming = true }, { Box(Modifier.size(48.dp).background(N.elev2, RoundedCornerShape(4.dp)), Alignment.Center) { Icon(Icons.Default.Add, null) } })
        l.playlists.forEach { p ->
            val has = ids.all { it in p.trackIds }
            ListRow(p.p.name, plural(p.trackIds.size, "song"), {
                app.graph.library.addToPlaylist(p.p.id, ids); app.addToPlaylist = null
                app.toast(if (has) "Already in ${p.p.name}" else "Added to ${p.p.name}")
            }, { PlaylistArt(p.p.image, p.trackIds, 48.dp) }, trailing = { if (has) Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) })
        }
        Spacer(Modifier.height(24.dp))
    }
    if (naming) NameDialog("New playlist", "My Playlist #${l.playlists.size + 1}", onDismiss = { naming = false }) { name ->
        naming = false
        app.scope.launch { app.graph.library.createPlaylist(name, ids); app.addToPlaylist = null; app.toast("Added to $name") }
    }
}

@Composable
fun PlaylistArt(image: String?, ids: List<String>, size: Dp) {
    val l = lib()
    val arts = ids.mapNotNull { l.byId[it]?.artUri }.distinct().take(4)
    when {
        image != null -> Art(image, size, icon = Icons.AutoMirrored.Filled.QueueMusic)
        arts.size >= 4 -> Column(Modifier.size(size).clip(RoundedCornerShape(6.dp))) {
            Row { Art(arts[0], size / 2, shape = RoundedCornerShape(0.dp)); Art(arts[1], size / 2, shape = RoundedCornerShape(0.dp)) }
            Row { Art(arts[2], size / 2, shape = RoundedCornerShape(0.dp)); Art(arts[3], size / 2, shape = RoundedCornerShape(0.dp)) }
        }
        else -> Art(arts.firstOrNull(), size, icon = Icons.AutoMirrored.Filled.QueueMusic)
    }
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String = "Save", description: String? = null, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = N.elev, title = { Text(title) },
        text = {
            Column {
                if (description != null) Text(description, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 10.dp))
                OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onSave(text.trim()) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = N.sub) } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, containerColor = N.elev, title = { Text(title) }, text = { Text(body, color = N.sub) },
    confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = N.sub) } },
)

fun decodeDataUrl(url: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    val bytes = android.util.Base64.decode(url.substringAfter(","), android.util.Base64.DEFAULT)
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { it.asImageBitmap() }
}.getOrNull()

/** Pick a picture; it's shrunk to 400 px and stored as a data: URL, the same way the website stores playlist covers (so it syncs). */
@Composable
fun rememberImagePicker(onPicked: (String) -> Unit): () -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching {
            val src = ctx.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }
            val side = minOf(src.width, src.height)
            val sq = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            val small = android.graphics.Bitmap.createScaledBitmap(sq, 400, 400, true)
            val out = java.io.ByteArrayOutputStream()
            small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
            onPicked("data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP))
        }
    }
    return { launcher.launch("image/*") }
}
