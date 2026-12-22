package app.nocturne.player.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
    fun back() { if (!nav.popBackStack()) go("home") }
    fun toast(msg: String) = scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(msg) }
    fun toastUndo(msg: String, undo: () -> Unit) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        if (snackbar.showSnackbar(msg, "Undo") == androidx.compose.material3.SnackbarResult.ActionPerformed) undo()
    }
}

data class TrackMenuRequest(val track: TrackEntity, val playlistId: String? = null, val index: Int = -1, val suggested: Boolean = false)

val LocalApp = staticCompositionLocalOf<AppState> { error("no app") }
/** Space the floating mini-player and tab bar take at the bottom of every page. */
val LocalBottomInset = compositionLocalOf { 0.dp }

@Composable
fun lib(): LibraryState = LocalApp.current.graph.library.state.collectAsState().value

fun fmt(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
fun plural(n: Int, w: String) = "$n $w${if (n == 1) "" else "s"}"
fun totalLength(ts: List<TrackEntity>): String { val m = ts.sumOf { it.durationMs } / 60000; return if (m >= 60) "${m / 60} hour${if (m / 60 > 1) "s" else ""}, ${m % 60} minutes" else "$m minute${if (m == 1L) "" else "s"}" }
private val noRipple = MutableInteractionSource()

// ================================================================ artwork
@Composable
fun Art(url: String?, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(6.dp), icon: ImageVector = Icons.Rounded.MusicNote) =
    ArtBox(url, modifier.size(size), shape, icon)

@Composable
fun ArtBox(url: String?, modifier: Modifier, shape: Shape = RoundedCornerShape(6.dp), icon: ImageVector = Icons.Rounded.MusicNote) {
    Box(modifier.clip(shape).background(Brush.linearGradient(listOf(N.elev3, N.elev2))), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = N.muted, modifier = Modifier.fillMaxSize(0.36f))
        if (url != null && url.startsWith("data:")) {
            val bmp = remember(url) { decodeDataUrl(url) }
            if (bmp != null) androidx.compose.foundation.Image(bmp, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        } else if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

/** Favorite Songs gets its own cover: a star on the accent colour. */
@Composable
fun FavoritesArt(size: Dp, shape: Shape = RoundedCornerShape(6.dp)) {
    val accent = LocalAccent.current
    Box(Modifier.size(size).clip(shape).background(Brush.linearGradient(listOf(accent, accent.copy(alpha = .7f).compositeOverBlack()))), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Star, null, tint = Color.White, modifier = Modifier.size(size * 0.46f))
    }
}
private fun Color.compositeOverBlack() = Color(red * alpha, green * alpha, blue * alpha, 1f)

// ================================================================ page scaffolding
/** A page with a large title that collapses into a small centred title in a translucent bar as you scroll. */
@Composable
fun LargeTitlePage(
    title: String,
    state: LazyListState = rememberLazyListState(),
    back: Boolean = false,
    largeTitle: Boolean = true,   // false: the page shows its own heading, the bar still gets the title
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val app = LocalApp.current
    val collapsed by remember { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 90 } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current + 16.dp)) {
            item(key = "__title") {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 44.dp)) {
                    if (largeTitle) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                        Text(title, style = T.largeTitle, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            content()
        }
        // top bar: back button and actions always; the small title and the bar background once scrolled
        Box(Modifier.fillMaxWidth()) {
            AnimatedVisibility(collapsed, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.matchParentSize()) {
                Box(Modifier.fillMaxSize().background(Color(0xF0101010))) { HorizontalDivider(Modifier.align(Alignment.BottomCenter), 0.5.dp, N.line) }
            }
            Row(Modifier.fillMaxWidth().statusBarsPadding().height(44.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (back) TextButton(onClick = { app.back() }, contentPadding = PaddingValues(start = 4.dp, end = 8.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", tint = LocalAccent.current, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            }
            AnimatedVisibility(collapsed, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
                Text(title, style = T.headline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.statusBarsPadding().height(44.dp).wrapContentHeight().padding(horizontal = 96.dp))
            }
        }
    }
}

/** A suggestion shelf's header: title, why it's there, and a way to say no to it. */
@Composable
fun ReasonHeader(title: String, reason: String, onDismiss: (() -> Unit)?, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 26.dp, start = 20.dp, end = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).then(if (onClick != null) Modifier.clickable(noRipple, null, onClick = onClick) else Modifier)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = T.title2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (onClick != null) { Spacer(Modifier.width(4.dp)); Icon(Icons.AutoMirrored.Filled.ArrowForwardIos, null, tint = N.sub, modifier = Modifier.size(15.dp)) }
            }
            Text(reason, style = T.footnote, color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onDismiss != null) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreHoriz, "More for $title", tint = N.sub, modifier = Modifier.size(20.dp)) }
                DropdownMenu(open, { open = false }, containerColor = N.elev2) {
                    DropdownMenuItem(text = { Text("Not Interested", style = T.body) }, leadingIcon = { Icon(Icons.Rounded.ThumbDown, null, tint = N.text) },
                        onClick = { open = false; onDismiss() })
                }
            }
        }
    }
}

/** "Title  >" section header; the chevron appears when it opens a page. */
@Composable
fun SectionHeader(title: String, onClick: (() -> Unit)? = null, topPadding: Dp = 26.dp) {
    Row(
        Modifier.fillMaxWidth().padding(top = topPadding).then(if (onClick != null) Modifier.clickable(noRipple, null, onClick = onClick) else Modifier)
            .padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = T.title2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (onClick != null) { Spacer(Modifier.width(4.dp)); Icon(Icons.AutoMirrored.Filled.ArrowForwardIos, null, tint = N.sub, modifier = Modifier.size(15.dp)) }
    }
}

/** Square artwork with one or two lines of text under it, for horizontal shelves and grids. */
@Composable
fun Tile(title: String, subtitle: String?, art: String?, onClick: () -> Unit, size: Dp = 166.dp, round: Boolean = false, icon: ImageVector = Icons.Rounded.Album, artSlot: (@Composable () -> Unit)? = null) {
    Column(Modifier.width(size).clickable(noRipple, null, onClick = onClick), horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
        if (artSlot != null) artSlot() else Art(art, size, shape = if (round) CircleShape else RoundedCornerShape(8.dp), icon = icon)
        Spacer(Modifier.height(7.dp))
        Text(title, style = T.footnote.copy(fontWeight = FontWeight.Medium, fontSize = 13.sp), color = N.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = if (round) TextAlign.Center else TextAlign.Start)
        if (subtitle != null) Text(subtitle, style = T.footnote, color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = if (round) TextAlign.Center else TextAlign.Start)
    }
}

@Composable
fun <T> Shelf(title: String, items: List<T>, onHeader: (() -> Unit)? = null, spacing: Dp = 12.dp, card: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    SectionHeader(title, onHeader)
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(spacing)) { items(items) { card(it) } }
}

// ================================================================ song rows
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    t: TrackEntity, onClick: () -> Unit, number: Int? = null, showArt: Boolean = true, playlistId: String? = null, index: Int = -1,
    subtitle: String? = null, divider: Boolean = true, trailing: (@Composable () -> Unit)? = null,
) {
    val app = LocalApp.current
    val accent = LocalAccent.current
    val ui by app.player.ui.collectAsState()
    val current = ui.currentId == t.id
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = { app.menuFor = TrackMenuRequest(t, playlistId, index) }).padding(start = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showArt) { Art(t.artUri, 48.dp, shape = RoundedCornerShape(5.dp)); Spacer(Modifier.width(14.dp)) }
        if (number != null) Box(Modifier.width(if (showArt) 26.dp else 30.dp)) {
            if (current) EqualizerGlyph(ui.isPlaying, accent) else Text("$number", style = T.row, color = N.sub)
        }
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().height(if (showArt) 64.dp else 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (current && number == null) { EqualizerGlyph(ui.isPlaying, accent); Spacer(Modifier.width(6.dp)) }
                        Text(t.title, style = T.row, color = N.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (t.losslessUri != null && showArt) { Spacer(Modifier.width(6.dp)); LosslessMark() }
                    }
                    val sub = subtitle ?: if (showArt) (listOf(t.artist) + listOfNotNull(t.featuring)).joinToString(" & ") else null
                    if (sub != null) Text(sub, style = T.footnote.copy(fontSize = 14.sp), color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (trailing != null) trailing()
                IconButton(onClick = { app.menuFor = TrackMenuRequest(t, playlistId, index) }, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Rounded.MoreHoriz, "More", tint = N.text, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(6.dp))
            }
            if (divider) HorizontalDivider(thickness = 0.5.dp, color = N.line)
        }
    }
}

/** The small "now playing" bars shown in place of a track number. */
@Composable
fun EqualizerGlyph(playing: Boolean, color: Color) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "eq")
    val h = (0..2).map { i ->
        if (playing) t.animateFloat(0.25f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(380 + i * 110), androidx.compose.animation.core.RepeatMode.Reverse), label = "b$i").value
        else listOf(.45f, .8f, .55f)[i]
    }
    Row(Modifier.size(14.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        h.forEach { Box(Modifier.width(3.dp).fillMaxHeight(it).background(color, RoundedCornerShape(1.dp))) }
    }
}

@Composable
fun LosslessMark(color: Color = N.sub) = Text(
    "LOSSLESS", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = color, letterSpacing = 0.3.sp, fontFamily = Inter,
    modifier = Modifier.background(color.copy(alpha = .16f), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
)

/** Library-style navigation row: red icon, label, chevron, hairline. */
@Composable
fun NavRow(icon: ImageVector, label: String, onClick: () -> Unit, value: String? = null) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = LocalAccent.current, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(Modifier.height(50.dp).padding(end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = T.title3.copy(fontWeight = FontWeight.Normal), modifier = Modifier.weight(1f))
                if (value != null) { Text(value, style = T.body, color = N.sub); Spacer(Modifier.width(8.dp)) }
                Icon(Icons.AutoMirrored.Filled.ArrowForwardIos, null, tint = N.muted, modifier = Modifier.size(14.dp))
            }
            HorizontalDivider(thickness = 0.5.dp, color = N.line)
        }
    }
}

@Composable
fun ListRow(title: String, subtitle: String?, onClick: () -> Unit, leading: @Composable () -> Unit, trailing: @Composable (() -> Unit)? = null, divider: Boolean = true) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        leading(); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = T.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = T.footnote.copy(fontSize = 14.sp), color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (trailing != null) trailing() else Icon(Icons.AutoMirrored.Filled.ArrowForwardIos, null, tint = N.muted, modifier = Modifier.size(14.dp))
            }
            if (divider) HorizontalDivider(thickness = 0.5.dp, color = N.line)
        }
    }
}

// ================================================================ buttons
/** Round translucent button used over artwork and in headers (back, more, shuffle, add). */
@Composable
fun CircleButton(icon: ImageVector, description: String, onClick: () -> Unit, size: Dp = 36.dp, tint: Color = LocalAccent.current, background: Color = N.fill, iconSize: Dp = size * 0.5f) {
    Box(Modifier.size(size).clip(CircleShape).background(background).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/** Shuffle circle, wide Play pill, and a third circle, as on album and playlist pages. */
@Composable
fun PlayRow(onPlay: () -> Unit, onShuffle: () -> Unit, third: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        CircleButton(Icons.Rounded.Shuffle, "Shuffle", onShuffle, size = 48.dp, tint = N.text, background = N.elev2, iconSize = 22.dp)
        Spacer(Modifier.width(14.dp))
        Row(
            Modifier.width(150.dp).height(48.dp).clip(RoundedCornerShape(24.dp)).background(Color.White).clickable(onClick = onPlay),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(4.dp))
            Text("Play", style = T.headline.copy(fontSize = 18.sp), color = Color.Black)
        }
        Spacer(Modifier.width(14.dp))
        if (third != null) third() else Spacer(Modifier.size(48.dp))
    }
}

@Composable
fun PillButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.height(48.dp).clip(RoundedCornerShape(10.dp)).background(N.elev2).clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = LocalAccent.current, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
        Text(label, style = T.headline, color = LocalAccent.current)
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = N.muted, modifier = Modifier.size(52.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, style = T.title3, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, style = T.subhead, color = N.sub, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            Text(action, style = T.headline, color = LocalAccent.current, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onAction).padding(10.dp))
        }
    }
}

// ================================================================ song menu (context menu style)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackMenu() {
    val app = LocalApp.current
    val req = app.menuFor ?: return
    val t = req.track
    val l = lib()
    val fav = l.isLiked(t.id)
    ModalBottomSheet(onDismissRequest = { app.menuFor = null }, containerColor = Color.Transparent, dragHandle = null, scrimColor = Color.Black.copy(.55f)) {
        Column(Modifier.padding(horizontal = 12.dp).navigationBarsPadding().padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(N.elev2).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(t.artUri, 52.dp); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = T.headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${t.artist} — ${t.album}", style = T.footnote, color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    publicStats()?.song(t)?.let { Text(countsText(it), style = T.footnote, color = N.sub) }
                }
            }
            Spacer(Modifier.height(8.dp))
            fun act(f: () -> Unit) { f(); app.menuFor = null }
            MenuGroup {
                MenuItem(if (fav) Icons.Rounded.Star else Icons.Outlined.StarOutline, if (fav) "Undo Favorite" else "Favorite") {
                    act { app.graph.library.toggleLike(t.id); app.toast(if (fav) "Removed from Favorite Songs" else "Added to Favorite Songs") }
                }
                MenuItem(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to a Playlist…") { act { app.addToPlaylist = listOf(t.id) } }
                if (req.playlistId != null && req.index >= 0) MenuItem(Icons.Rounded.RemoveCircleOutline, "Remove from Playlist", tint = Color(0xFFFF453A)) {
                    act { app.graph.library.removeFromPlaylist(req.playlistId, req.index) }
                }
            }
            Spacer(Modifier.height(8.dp))
            MenuGroup {
                MenuItem(Icons.Rounded.LowPriority, "Play Next") { act { app.player.playNext(listOf(t.id)); app.toast("Playing Next") } }
                MenuItem(Icons.AutoMirrored.Filled.QueueMusic, "Play Last") { act { app.player.addToQueue(listOf(t.id)); app.toast("Added to Queue") } }
                MenuItem(Icons.Rounded.Sensors, "Create Station") { act { val ids = listOf(t.id) + l.similarTracks(t, 40).map { it.id }; app.player.play(ids) } }
            }
            if (req.suggested) {
                Spacer(Modifier.height(8.dp))
                MenuGroup {
                    MenuItem(Icons.Rounded.ThumbDown, "Not Interested") {
                        act { app.graph.library.dismiss(t.id); app.toast("You won't see ${t.title} in suggestions") }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            MenuGroup {
                MenuItem(Icons.Rounded.Album, "Go to Album") { act { app.album(t.album) } }
                l.artistsOf(t).forEach { a -> MenuItem(Icons.Rounded.Person, if (l.artistsOf(t).size > 1) "Go to $a" else "Go to Artist") { act { app.artist(a) } } }
            }
        }
    }
}

@Composable
private fun MenuGroup(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(N.elev2), content = content)

@Composable
fun MenuItem(icon: ImageVector, label: String, tint: Color = N.text, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = T.body, color = tint, modifier = Modifier.weight(1f))
        Icon(icon, null, tint = tint, modifier = Modifier.size(21.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet() {
    val app = LocalApp.current
    val ids = app.addToPlaylist ?: return
    val l = lib()
    var naming by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = { app.addToPlaylist = null }, containerColor = N.elev, dragHandle = { BottomSheetDefaults.DragHandle(color = N.muted) }) {
        Text("Add to a Playlist", style = T.headline, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
        ListRow("New Playlist…", null, { naming = true }, { Box(Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)).background(N.elev2), Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = LocalAccent.current) } }, trailing = {})
        l.playlists.forEach { p ->
            val has = ids.all { it in p.trackIds }
            ListRow(p.p.name, plural(p.trackIds.size, "song"), {
                app.graph.library.addToPlaylist(p.p.id, ids); app.addToPlaylist = null
                app.toast(if (has) "Already in ${p.p.name}" else "Added to ${p.p.name}")
            }, { PlaylistArt(p.p.image, p.trackIds, 52.dp) }, trailing = { if (has) Icon(Icons.Rounded.CheckCircle, null, tint = LocalAccent.current) })
        }
        Spacer(Modifier.height(32.dp))
    }
    if (naming) NameDialog("New Playlist", "My Playlist #${l.playlists.size + 1}", onDismiss = { naming = false }) { name ->
        naming = false
        app.scope.launch { app.graph.library.createPlaylist(name, ids); app.addToPlaylist = null; app.toast("Added to $name") }
    }
}

@Composable
fun PlaylistArt(image: String?, ids: List<String>, size: Dp, shape: Shape = RoundedCornerShape(6.dp)) {
    val l = lib()
    val arts = ids.mapNotNull { l.byId[it]?.artUri }.distinct().take(4)
    when {
        image != null -> Art(image, size, shape = shape, icon = Icons.AutoMirrored.Filled.QueueMusic)
        arts.size >= 4 -> Column(Modifier.size(size).clip(shape)) {
            Row { Art(arts[0], size / 2, shape = RoundedCornerShape(0.dp)); Art(arts[1], size / 2, shape = RoundedCornerShape(0.dp)) }
            Row { Art(arts[2], size / 2, shape = RoundedCornerShape(0.dp)); Art(arts[3], size / 2, shape = RoundedCornerShape(0.dp)) }
        }
        else -> Art(arts.firstOrNull(), size, shape = shape, icon = Icons.AutoMirrored.Filled.QueueMusic)
    }
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String = "Save", description: String? = null, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = N.elev2, title = { Text(title, style = T.headline) },
        text = {
            Column {
                if (description != null) Text(description, style = T.footnote, color = N.sub, modifier = Modifier.padding(bottom = 10.dp))
                OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), textStyle = T.body)
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onSave(text.trim()) }) { Text(confirm, style = T.headline) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", style = T.body) } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, containerColor = N.elev2, title = { Text(title, style = T.headline) }, text = { Text(body, style = T.footnote, color = N.sub) },
    confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, style = T.headline, color = Color(0xFFFF453A)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", style = T.body) } },
)

fun decodeDataUrl(url: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    val bytes = android.util.Base64.decode(url.substringAfter(","), android.util.Base64.DEFAULT)
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

/** Pick a picture; it's shrunk to 400 px and stored as a data: URL, the same way the website stores playlist covers (so it syncs). */
@Composable
fun rememberImagePicker(onPicked: (String) -> Unit): () -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val app = LocalApp.current
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching {
            val src = decodePicture(ctx, uri)
            val side = minOf(src.width, src.height)
            val sq = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            val small = android.graphics.Bitmap.createScaledBitmap(sq, 400, 400, true)
            val out = java.io.ByteArrayOutputStream()
            small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
            onPicked("data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP))
        }.onFailure { app.toast("Couldn't open that picture") }
    }
    return { launcher.launch("image/*") }
}

/** Upright (photos remember how the phone was held) and not much bigger than needed. */
private fun decodePicture(ctx: android.content.Context, uri: Uri): android.graphics.Bitmap =
    if (android.os.Build.VERSION.SDK_INT >= 28) android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
        d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        d.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 800))
    } else ctx.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }

/** Soft shadow under floating artwork. */
fun Modifier.artShadow(radius: Dp = 10.dp, elevation: Dp = 18.dp) = this.shadow(elevation, RoundedCornerShape(radius), ambientColor = Color.Black, spotColor = Color.Black)
