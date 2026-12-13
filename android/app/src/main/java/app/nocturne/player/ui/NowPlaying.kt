package app.nocturne.player.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.palette.graphics.Palette
import app.nocturne.player.data.Prefs
import app.nocturne.player.data.TrackEntity
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Position of the current song, refreshed a few times a second while visible. */
@Composable
fun rememberPosition(interval: Long = 250): State<Long> {
    val app = LocalApp.current
    val pos = remember { mutableLongStateOf(app.player.position()) }
    LaunchedEffect(Unit) { while (true) { pos.longValue = app.player.position(); delay(interval) } }
    return pos
}

private val artColors = HashMap<String, Color>()
private var loader: ImageLoader? = null

/** A deep colour taken from the artwork, for page and player backgrounds. */
@Composable
fun rememberArtColor(url: String?): Color {
    val ctx = LocalContext.current
    var c by remember(url) { mutableStateOf(url?.let { artColors[it] } ?: Color(0xFF2A2A2E)) }
    LaunchedEffect(url) {
        if (url == null || artColors.containsKey(url)) return@LaunchedEffect
        val bmp = runCatching {
            if (url.startsWith("data:")) decodeDataUrl(url)?.asAndroidBitmap()
            else {
                val l = loader ?: ImageLoader(ctx.applicationContext).also { loader = it }
                (l.execute(ImageRequest.Builder(ctx).data(url).allowHardware(false).size(96).build()) as? SuccessResult)?.image?.toBitmap()
            }
        }.getOrNull()
        bmp?.let { b ->
            val p = Palette.from(b).generate()
            val sw = p.darkVibrantSwatch ?: p.vibrantSwatch ?: p.darkMutedSwatch ?: p.dominantSwatch ?: p.mutedSwatch
            sw?.let { s ->
                val hsv = FloatArray(3); android.graphics.Color.colorToHSV(s.rgb, hsv)
                hsv[1] = hsv[1].coerceAtMost(0.75f); hsv[2] = hsv[2].coerceIn(0.22f, 0.42f)
                c = Color(android.graphics.Color.HSVToColor(hsv)); artColors[url] = c
            }
        }
    }
    return animateColorAsState(c, tween(500), label = "art").value
}

private val quiet = MutableInteractionSource()

// ================================================================ mini player (floating, above the tab bar)
@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val ui by app.player.ui.collectAsState()
    val l = lib()
    val t = ui.currentId?.let { l.byId[it] } ?: return
    val pos by rememberPosition(500)
    var dx by remember { mutableFloatStateOf(0f) }
    Box(
        modifier.fillMaxWidth().height(58.dp).shadow(16.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black, spotColor = Color.Black)
            .clip(RoundedCornerShape(18.dp)).background(N.bar).clickable(quiet, null) { app.nowPlayingOpen = true }
            .pointerInput(Unit) { detectVerticalDragGestures { _, d -> if (d < -10) app.nowPlayingOpen = true } }
            .pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { if (dx < -120) app.player.next() else if (dx > 120) app.player.previous(); dx = 0f }) { _, d -> dx += d } },
    ) {
        Row(Modifier.fillMaxSize().padding(start = 9.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(t.artUri, 40.dp, Modifier.shadow(4.dp, RoundedCornerShape(6.dp)), RoundedCornerShape(6.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, style = T.subhead.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.artist, style = T.footnote, color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { app.player.toggle() }, modifier = Modifier.size(44.dp)) {
                if (ui.buffering && !ui.isPlaying) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                else Icon(if (ui.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (ui.isPlaying) "Pause" else "Play", modifier = Modifier.size(30.dp))
            }
            IconButton(onClick = { app.player.next() }, modifier = Modifier.size(44.dp)) { Icon(Icons.Rounded.FastForward, "Next", modifier = Modifier.size(30.dp)) }
        }
        // a hairline of progress along the bottom edge
        val f = if (ui.durationMs > 0) (pos.toFloat() / ui.durationMs).coerceIn(0f, 1f) else 0f
        Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 18.dp).fillMaxWidth().height(2.dp)) {
            Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(RoundedCornerShape(1.dp)).background(Color.White.copy(.55f)))
        }
    }
}

// ================================================================ now playing
@Composable
fun NowPlaying() {
    val app = LocalApp.current
    val ui by app.player.ui.collectAsState()
    val l = lib()
    val t = ui.currentId?.let { l.byId[it] }
    if (t == null) { LaunchedEffect(Unit) { app.nowPlayingOpen = false }; return }
    var page by remember { mutableStateOf("art") } // art | lyrics | queue
    BackHandler { if (page != "art") page = "art" else app.nowPlayingOpen = false }
    val color = rememberArtColor(t.artUri)
    val pos by rememberPosition()
    val lyrics = remember(t.id, l.overrides) { Lrc.parse(l.lyricsFor(t)) }
    val fav = l.isLiked(t.id)
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    val density = LocalDensity.current

    Box(
        Modifier.fillMaxSize().offset { IntOffset(0, drag.value.roundToInt()) }
            .clip(RoundedCornerShape(if (drag.value > 1f) 28.dp else 0.dp))
            .background(Brush.verticalGradient(listOf(color, lerpDark(color, .55f), lerpDark(color, .3f))))
            .pointerInput(page) {
                if (page == "art") detectVerticalDragGestures(
                    onDragEnd = { scope.launch { if (drag.value > with(density) { 140.dp.toPx() }) { app.nowPlayingOpen = false; drag.snapTo(0f) } else drag.animateTo(0f, spring()) } },
                ) { _, d -> scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } }
            },
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 28.dp)) {
            // grabber
            Box(Modifier.fillMaxWidth().height(28.dp).clickable(quiet, null) { app.nowPlayingOpen = false }, Alignment.Center) {
                Box(Modifier.width(38.dp).height(5.dp).clip(CircleShape).background(Color.White.copy(.38f)))
            }
            AnimatedContent(page == "art", transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "np", modifier = Modifier.weight(1f)) { big ->
                if (big) Column {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 26.dp), Alignment.TopCenter) {
                        val side = minOf(maxWidth, maxHeight)
                        val scale by animateFloatAsState(if (ui.isPlaying || ui.buffering) 1f else 0.8f, spring(dampingRatio = 0.72f, stiffness = 300f), label = "art")
                        Art(t.artUri, side, Modifier.graphicsLayer { scaleX = scale; scaleY = scale }.shadow((24 * scale).dp, RoundedCornerShape(10.dp), ambientColor = Color.Black, spotColor = Color.Black),
                            RoundedCornerShape(10.dp))
                    }
                    Spacer(Modifier.height(30.dp))
                    TitleRow(t, fav, big = true)
                } else Column {
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Art(t.artUri, 62.dp, Modifier.shadow(8.dp, RoundedCornerShape(6.dp)), RoundedCornerShape(6.dp))
                        Spacer(Modifier.width(14.dp))
                        Box(Modifier.weight(1f)) { TitleRow(t, fav, big = false) }
                    }
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.weight(1f)) { if (page == "lyrics") LyricsView(lyrics, pos) { app.player.seekTo(it) } else QueueView() }
                }
            }
            Spacer(Modifier.height(18.dp))
            Scrubber(ui.durationMs.takeIf { it > 0 } ?: t.durationMs, pos, ui.lossless) { app.player.seekTo(it) }
            // transport
            Row(Modifier.fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                Transport(Icons.Rounded.FastRewind, "Previous", 46.dp) { app.player.previous() }
                Transport(if (ui.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (ui.isPlaying) "Pause" else "Play", 64.dp) { app.player.toggle() }
                Transport(Icons.Rounded.FastForward, "Next", 46.dp) { app.player.next() }
            }
            VolumeBar()
            // bottom actions
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                BottomAction(Icons.Rounded.FormatQuote, "Lyrics", page == "lyrics") { page = if (page == "lyrics") "art" else "lyrics" }
                OutputButton()
                BottomAction(Icons.Rounded.FormatListBulleted, "Playing Next", page == "queue") { page = if (page == "queue") "art" else "queue" }
            }
        }
    }
}

private fun lerpDark(c: Color, k: Float) = Color(c.red * k, c.green * k, c.blue * k, 1f)

@Composable
private fun TitleRow(t: TrackEntity, fav: Boolean, big: Boolean) {
    val app = LocalApp.current
    val l = lib()
    var menu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t.title, style = (if (big) T.title3 else T.headline).copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(quiet, null) { app.album(t.album) })
            Text(l.artistsOf(t).joinToString(" & "), style = if (big) T.title3.copy(fontWeight = FontWeight.Normal) else T.subhead, color = Color.White.copy(.62f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(quiet, null) { app.artist(t.artist) })
        }
        Spacer(Modifier.width(10.dp))
        CircleButton(if (fav) Icons.Rounded.Star else Icons.Outlined.StarOutline, if (fav) "Undo Favorite" else "Favorite", { app.graph.library.toggleLike(t.id) },
            30.dp, tint = Color.White, background = Color.White.copy(.16f), iconSize = 18.dp)
        Spacer(Modifier.width(12.dp))
        Box {
            CircleButton(Icons.Rounded.MoreHoriz, "More", { menu = true }, 30.dp, tint = Color.White, background = Color.White.copy(.16f), iconSize = 20.dp)
            DropdownMenu(menu, { menu = false }, containerColor = N.elev2, shape = RoundedCornerShape(14.dp)) {
                listOf(
                    Triple("Add to a Playlist…", Icons.Rounded.PlaylistAdd) { app.addToPlaylist = listOf(t.id) },
                    Triple("Create Station", Icons.Rounded.Sensors) { app.player.play(listOf(t.id) + l.similarTracks(t, 40).map { it.id }) },
                    Triple("Go to Album", Icons.Rounded.Album) { app.album(t.album) },
                    Triple("Go to Artist", Icons.Rounded.Person) { app.artist(t.artist) },
                ).forEach { (label, icon, act) ->
                    DropdownMenuItem({ Text(label, style = T.body) }, { menu = false; act() }, trailingIcon = { Icon(icon, null, modifier = Modifier.size(20.dp)) }, modifier = Modifier.widthIn(min = 230.dp))
                }
            }
        }
    }
}

/** Thin rounded timeline that thickens while you drag it; elapsed on the left, remaining on the right. */
@Composable
private fun Scrubber(dur: Long, pos: Long, lossless: Boolean, seek: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    var width by remember { mutableIntStateOf(1) }
    val h by animateDpAsState(if (dragging != null) 12.dp else 7.dp, label = "h")
    val f = dragging ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    Column {
        Box(
            Modifier.fillMaxWidth().height(24.dp).onSizeChanged { width = it.width.coerceAtLeast(1) }
                .pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = (it.x / width).coerceIn(0f, 1f) },
                        onDragEnd = { dragging?.let { seek((it * dur).toLong()) }; dragging = null },
                        onDragCancel = { dragging = null },
                    ) { ch, _ -> dragging = (ch.position.x / width).coerceIn(0f, 1f) }
                }
                .pointerInput(dur) { detectTapGestures { seek(((it.x / width).coerceIn(0f, 1f) * dur).toLong()) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(h).clip(CircleShape).background(Color.White.copy(.2f))) {
                Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(Color.White.copy(if (dragging != null) .92f else .62f)))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(fmt(((dragging ?: f) * dur).toLong()), style = T.caption.copy(fontWeight = FontWeight.Medium), color = Color.White.copy(.5f), modifier = Modifier.width(60.dp))
            Box(Modifier.weight(1f), Alignment.Center) { if (lossless) LosslessMark(Color.White.copy(.6f)) }
            Text("-" + fmt(dur - ((dragging ?: f) * dur).toLong()), style = T.caption.copy(fontWeight = FontWeight.Medium), color = Color.White.copy(.5f), modifier = Modifier.width(60.dp), textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun Transport(icon: ImageVector, label: String, size: Dp, onClick: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    val s by animateFloatAsState(if (pressed) 0.82f else 1f, spring(stiffness = 900f), label = "p")
    Box(
        Modifier.size(size + 28.dp).clip(CircleShape).pointerInput(Unit) { detectTapGestures(onPress = { pressed = true; tryAwaitRelease(); pressed = false }, onTap = { onClick() }) },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(size).graphicsLayer { scaleX = s; scaleY = s }) }
}

/** The phone's media volume, with the same thin bar as the timeline. */
@Composable
private fun VolumeBar() {
    val ctx = LocalContext.current
    val am = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val max = remember { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var vol by remember { mutableFloatStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max) }
    var dragging by remember { mutableStateOf(false) }
    var width by remember { mutableIntStateOf(1) }
    LaunchedEffect(Unit) { while (true) { if (!dragging) vol = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max; delay(400) } }
    fun set(f: Float) { vol = f.coerceIn(0f, 1f); am.setStreamVolume(AudioManager.STREAM_MUSIC, (vol * max).roundToInt(), 0) }
    val h by animateDpAsState(if (dragging) 12.dp else 7.dp, label = "vh")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.VolumeDown, "Quieter", tint = Color.White.copy(.6f), modifier = Modifier.size(18.dp).clickable(quiet, null) { set(vol - 1f / max) })
        Box(
            Modifier.weight(1f).height(28.dp).padding(horizontal = 10.dp).onSizeChanged { width = it.width.coerceAtLeast(1) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(onDragStart = { dragging = true; set(it.x / width) }, onDragEnd = { dragging = false }, onDragCancel = { dragging = false }) { ch, _ -> set(ch.position.x / width) }
                }
                .pointerInput(Unit) { detectTapGestures { set(it.x / width) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(h).clip(CircleShape).background(Color.White.copy(.2f))) {
                Box(Modifier.fillMaxWidth(vol).fillMaxHeight().background(Color.White.copy(if (dragging) .92f else .62f)))
            }
        }
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Louder", tint = Color.White.copy(.6f), modifier = Modifier.size(18.dp).clickable(quiet, null) { set(vol + 1f / max) })
    }
}

@Composable
private fun BottomAction(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Color.White.copy(.9f) else Color.Transparent).clickable(onClick = onClick), Alignment.Center) {
        Icon(icon, label, tint = if (on) lerpDark(Color.Black, 1f) else Color.White.copy(.62f), modifier = Modifier.size(24.dp))
    }
}

/** Opens Android's own audio output picker (speaker, Bluetooth, cast) where the phone has one; otherwise Bluetooth settings. */
@Composable
private fun OutputButton() {
    val ctx = LocalContext.current
    BottomAction(Icons.Rounded.SpeakerGroup, "Audio output", false) {
        val opened = Build.VERSION.SDK_INT >= 34 && runCatching { android.media.MediaRouter2.getInstance(ctx).showSystemOutputSwitcher() }.getOrDefault(false)
        if (!opened) runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

// ================================================================ lyrics and queue pages
@Composable
private fun LyricsView(lyrics: Lrc, pos: Long, seek: (Long) -> Unit) {
    if (lyrics.lines.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Lyrics aren't available for this song.", style = T.headline, color = Color.White.copy(.6f)) }; return }
    val state = rememberLazyListState()
    val cur = if (lyrics.synced) lyrics.lines.indexOfLast { it.at <= pos + 250 } else -1
    LaunchedEffect(cur) { if (cur >= 0) state.animateScrollToItem((cur - 1).coerceAtLeast(0)) }
    LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 220.dp)) {
        itemsIndexed(lyrics.lines) { i, line ->
            val active = !lyrics.synced || i == cur
            val alpha by animateFloatAsState(if (active) 1f else 0.32f, tween(300), label = "a")
            val scale by animateFloatAsState(if (active || !lyrics.synced) 1f else 0.96f, tween(300), label = "s")
            Text(
                line.text.ifBlank { "• • •" }, style = T.title1.copy(fontSize = 28.sp, lineHeight = 34.sp, fontFamily = Inter, fontWeight = FontWeight.Bold),
                color = Color.White.copy(alpha = alpha),
                modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) }
                    .then(if (lyrics.synced) Modifier.clickable(quiet, null) { seek(line.at) } else Modifier).padding(vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun QueueView() {
    val app = LocalApp.current
    val ui by app.player.ui.collectAsState()
    val l = lib()
    val accent = LocalAccent.current
    val upNext = ui.queue.withIndex().drop(ui.index + 1)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QueueToggle(Icons.Rounded.Shuffle, "Shuffle", ui.shuffle, Modifier.weight(1f)) { app.player.setShuffle(!ui.shuffle) }
            QueueToggle(if (ui.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, if (ui.repeat == Player.REPEAT_MODE_ONE) "Repeat One" else "Repeat",
                ui.repeat != Player.REPEAT_MODE_OFF, Modifier.weight(1f)) { app.player.cycleRepeat() }
        }
        Row(Modifier.padding(top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
            Text("Playing Next", style = T.headline, color = Color.White, modifier = Modifier.weight(1f))
            if (upNext.isNotEmpty()) Text("${upNext.size}", style = T.footnote, color = Color.White.copy(.5f))
        }
        if (upNext.isEmpty()) Text("Nothing is queued after this song.", style = T.subhead, color = Color.White.copy(.55f))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
            itemsIndexed(upNext, key = { _, iv -> "${iv.index}-${iv.value}" }) { _, iv ->
                val t = l.byId[iv.value] ?: return@itemsIndexed
                Row(Modifier.fillMaxWidth().clickable { app.player.jumpTo(iv.index) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Art(t.artUri, 46.dp, shape = RoundedCornerShape(5.dp)); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.title, style = T.row, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t.artist, style = T.footnote, color = Color.White.copy(.55f), maxLines = 1)
                    }
                    IconButton(onClick = { if (iv.index > ui.index + 1) app.player.move(iv.index, iv.index - 1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.KeyboardArrowUp, "Move up", tint = Color.White.copy(.6f)) }
                    IconButton(onClick = { app.player.removeAt(iv.index) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.RemoveCircleOutline, "Remove", tint = Color.White.copy(.6f)) }
                }
            }
        }
    }
    accent.hashCode()
}

@Composable
private fun QueueToggle(icon: ImageVector, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(36.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Color.White.copy(.9f) else Color.White.copy(.14f)).clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val c = if (on) Color.Black.copy(.85f) else Color.White
        Icon(icon, null, tint = c, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
        Text(label, style = T.subhead.copy(fontWeight = FontWeight.SemiBold), color = c)
    }
}

/** LRC ("[mm:ss.xx] line") or plain lyrics. */
data class Lrc(val lines: List<Line>, val synced: Boolean) {
    data class Line(val at: Long, val text: String)
    companion object {
        private val TAG = Regex("""\[(\d+):(\d+(?:[.:]\d+)?)]""")
        fun parse(text: String?): Lrc {
            if (text.isNullOrBlank()) return Lrc(emptyList(), false)
            val out = ArrayList<Line>()
            for (raw in text.lines()) {
                val tags = TAG.findAll(raw).toList()
                if (tags.isEmpty()) continue
                val body = raw.substring(tags.last().range.last + 1).trim()
                for (m in tags) {
                    val ms = (m.groupValues[1].toLong() * 60_000 + (m.groupValues[2].replace(':', '.').toDouble() * 1000)).toLong()
                    out += Line(ms, body)
                }
            }
            return if (out.isNotEmpty()) Lrc(out.sortedBy { it.at }, true)
            else Lrc(text.lines().filter { !it.trim().matches(Regex("""\[[a-z]+:.*]""")) }.map { Line(0, it.trim()) }.dropWhile { it.text.isEmpty() }, false)
        }
    }
}
