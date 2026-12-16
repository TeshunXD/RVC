package app.nocturne.player.ui

import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.ui.text.withStyle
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
                val l = coil3.SingletonImageLoader.get(ctx) // the app's one loader and its caches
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
                if (page == "art") {
                    val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    detectVerticalDragGestures(
                        onDragStart = { tracker.resetTracking() },
                        onDragEnd = {
                            // a quick flick down closes it even when short; a slow drag needs 140 dp
                            val v = tracker.calculateVelocity().y
                            val far = drag.value > with(density) { 140.dp.toPx() }
                            val flung = v > with(density) { 1200.dp.toPx() } && drag.value > with(density) { 24.dp.toPx() }
                            scope.launch { if (far || flung) { app.nowPlayingOpen = false; drag.snapTo(0f) } else drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f), initialVelocity = v) }
                        },
                    ) { change, d -> tracker.addPosition(change.uptimeMillis, change.position + androidx.compose.ui.geometry.Offset(0f, drag.value)); scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } }
                }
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

internal fun speedLabel(s: Float) = (if (s % 1f == 0f) "%.0f" else if ((s * 10) % 1f == 0f) "%.1f" else "%.2f").format(s) + "×"

private fun lerpDark(c: Color, k: Float) = Color(c.red * k, c.green * k, c.blue * k, 1f)

@Composable
private fun TitleRow(t: TrackEntity, fav: Boolean, big: Boolean) {
    val app = LocalApp.current
    val l = lib()
    val ui by app.player.ui.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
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
                    Triple("Playback Speed (${speedLabel(ui.speed)})", Icons.Rounded.Speed) { speedMenu = true },
                ).forEach { (label, icon, act) ->
                    DropdownMenuItem({ Text(label, style = T.body) }, { menu = false; act() }, trailingIcon = { Icon(icon, null, modifier = Modifier.size(20.dp)) }, modifier = Modifier.widthIn(min = 230.dp))
                }
            }
            DropdownMenu(speedMenu, { speedMenu = false }, containerColor = N.elev2, shape = RoundedCornerShape(14.dp)) {
                listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { s ->
                    DropdownMenuItem({ Text(speedLabel(s), style = T.body) }, { speedMenu = false; app.player.setSpeed(s) },
                        trailingIcon = { if (kotlin.math.abs(ui.speed - s) < 0.01f) Icon(Icons.Rounded.Check, null, modifier = Modifier.size(20.dp)) }, modifier = Modifier.widthIn(min = 180.dp))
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
            Box(Modifier.weight(1f), Alignment.Center) {
                val q by LocalApp.current.graph.audioQuality.collectAsState()
                when {
                    q != null -> Text(if (lossless) "LOSSLESS · ${q!!.substringAfter(" · ", "")}".trimEnd(' ', '·') else q!!, style = T.caption, color = Color.White.copy(.6f), maxLines = 1)
                    lossless -> LosslessMark(Color.White.copy(.6f))
                }
            }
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
            // word-timed lines fill in word by word while they're sung
            val shown: androidx.compose.ui.text.AnnotatedString =
                if (i == cur && line.words.isNotEmpty()) androidx.compose.ui.text.buildAnnotatedString {
                    line.words.forEach { (at, w) -> withStyle(androidx.compose.ui.text.SpanStyle(color = Color.White.copy(if (at <= pos + 150) 1f else 0.45f))) { append(w) } }
                } else androidx.compose.ui.text.AnnotatedString(line.text.ifBlank { "• • •" })
            Text(
                shown, style = T.title1.copy(fontSize = 28.sp, lineHeight = 34.sp, fontFamily = Inter, fontWeight = FontWeight.Bold),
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
    val haptic = LocalHapticFeedback.current
    val autoplay by app.graph.prefs.flow(Prefs.K.autoplay, true).collectAsState(true)
    // what actually plays next, in order (follows shuffle)
    val upNext = ui.upNext.mapNotNull { i -> ui.queue.getOrNull(i)?.let { IndexedValue(i, it) } }
    val canDrag = !ui.shuffle
    val rowPx = with(LocalDensity.current) { 58.dp.toPx() }
    var dragFrom by remember { mutableIntStateOf(-1) }   // position in upNext being dragged
    var dragDy by remember { mutableFloatStateOf(0f) }
    val dragTo = if (dragFrom < 0) -1 else (dragFrom + (dragDy / rowPx).roundToInt()).coerceIn(0, (upNext.size - 1).coerceAtLeast(0))
    // a light tick each time the dragged song passes another one
    var lastTo by remember { mutableIntStateOf(-1) }
    LaunchedEffect(dragTo) { if (dragTo >= 0 && lastTo >= 0 && dragTo != lastTo) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); lastTo = dragTo }
    fun remove(iv: IndexedValue<String>, title: String) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        app.player.removeAt(iv.index)
        app.toastUndo("Removed \u201c$title\u201d") { app.player.restore(listOf(iv.index to iv.value)) }
    }
    val drag: (Int) -> Modifier = { pos ->
        Modifier.pointerInput(pos, upNext.size) {
            detectDragGesturesAfterLongPress(
                onDragStart = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); dragFrom = pos; dragDy = 0f; lastTo = pos },
                onDragEnd = {
                    val to = dragTo
                    if (dragFrom >= 0 && to >= 0 && to != dragFrom) { app.player.move(upNext[dragFrom].index, upNext[to].index); haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                    dragFrom = -1; dragDy = 0f
                },
                onDragCancel = { dragFrom = -1; dragDy = 0f },
            ) { change, d -> change.consume(); dragDy += d.y }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QueueToggle(Icons.Rounded.Shuffle, "Shuffle", ui.shuffle, Modifier.weight(1f)) { app.player.setShuffle(!ui.shuffle) }
            QueueToggle(if (ui.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, if (ui.repeat == Player.REPEAT_MODE_ONE) "Repeat One" else "Repeat",
                ui.repeat != Player.REPEAT_MODE_OFF, Modifier.weight(1f)) { app.player.cycleRepeat() }
            QueueToggle(Icons.Rounded.AllInclusive, "Autoplay", autoplay, Modifier.weight(1f)) {
                app.scope.launch { app.graph.prefs.set(Prefs.K.autoplay, !autoplay) }
            }
        }
        Row(Modifier.padding(top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Playing Next", style = T.headline, color = Color.White, modifier = Modifier.weight(1f))
            if (upNext.isNotEmpty()) {
                Text("${upNext.size}", style = T.footnote, color = Color.White.copy(.5f))
                Text("Clear", style = T.subhead.copy(fontWeight = FontWeight.SemiBold), color = Color.White.copy(.85f),
                    modifier = Modifier.padding(start = 14.dp).clip(RoundedCornerShape(8.dp)).clickable {
                        val gone = upNext.map { it.index to it.value }
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        for ((i, _) in gone.sortedByDescending { it.first }) app.player.removeAt(i)
                        app.toastUndo("Cleared ${plural(gone.size, "song")}") { app.player.restore(gone) }
                    }.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
        if (upNext.isEmpty()) Text(if (autoplay) "Nothing is queued. Autoplay will continue with similar songs." else "Nothing is queued after this song.", style = T.subhead, color = Color.White.copy(.55f))
        else Text(if (canDrag) "Swipe left to remove \u00b7 hold to move" else "Swipe left to remove", style = T.footnote, color = Color.White.copy(.4f), modifier = Modifier.padding(bottom = 4.dp))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp), userScrollEnabled = dragFrom < 0) {
            itemsIndexed(upNext, key = { _, iv -> "${iv.index}-${iv.value}" }) { pos, iv ->
                val t = l.byId[iv.value] ?: return@itemsIndexed
                // rows between the dragged one and where it's going slide over to make room
                val shift = when {
                    dragFrom < 0 || pos == dragFrom -> 0f
                    dragFrom < dragTo && pos in (dragFrom + 1)..dragTo -> -rowPx
                    dragFrom > dragTo && pos in dragTo until dragFrom -> rowPx
                    else -> 0f
                }
                val slide by animateFloatAsState(shift, tween(160), label = "q")
                // swipe left to remove: the row follows the finger over a red strip, and goes past 40% of its width
                val swipe = remember(iv.index, iv.value) { Animatable(0f) }
                var widthPx by remember { mutableFloatStateOf(1f) }
                val armed = swipe.value < -widthPx * .4f
                LaunchedEffect(armed) { if (armed) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                Box(
                    Modifier.fillMaxWidth().height(58.dp)
                        .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                        .zIndex(if (pos == dragFrom) 1f else 0f)
                        .graphicsLayer { translationY = if (pos == dragFrom) dragDy else slide; if (pos == dragFrom) { scaleX = 1.02f; scaleY = 1.02f } },
                ) {
                    if (swipe.value < 0f) Box(
                        Modifier.matchParentSize().clip(RoundedCornerShape(8.dp)).background(Color(0xFFE5484D).copy(if (armed) 1f else .55f)).padding(end = 18.dp),
                        contentAlignment = Alignment.CenterEnd,
                    ) { Icon(Icons.Rounded.RemoveCircleOutline, null, tint = Color.White) }
                    Row(
                        Modifier.matchParentSize()
                            .graphicsLayer { translationX = swipe.value }
                            .background(if (swipe.value < 0f || pos == dragFrom) Color(0xFF1C1C1E) else Color.Transparent, RoundedCornerShape(8.dp))
                            .pointerInput(iv.index, iv.value) {
                                detectHorizontalDragGestures(
                                    onDragEnd = { app.scope.launch {
                                        if (swipe.value < -widthPx * .4f) { swipe.animateTo(-widthPx, tween(140)); remove(iv, t.title) }
                                        else swipe.animateTo(0f, spring())
                                    } },
                                    onDragCancel = { app.scope.launch { swipe.animateTo(0f, spring()) } },
                                ) { change, d -> change.consume(); app.scope.launch { swipe.snapTo((swipe.value + d).coerceIn(-widthPx, 0f)) } }
                            }
                            .then(if (canDrag) drag(pos) else Modifier)
                            .clickable { app.player.jumpTo(iv.index) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Art(t.artUri, 46.dp, shape = RoundedCornerShape(5.dp)); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.title, style = T.row, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(t.artist, style = T.footnote, color = Color.White.copy(.55f), maxLines = 1)
                        }
                        IconButton(onClick = { remove(iv, t.title) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.RemoveCircleOutline, "Remove", tint = Color.White.copy(.6f)) }
                        if (canDrag) Box(
                            Modifier.size(40.dp).pointerInput(pos, upNext.size) {
                                detectDragGestures(
                                    onDragStart = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); dragFrom = pos; dragDy = 0f; lastTo = pos },
                                    onDragEnd = {
                                        val to = dragTo
                                        if (dragFrom >= 0 && to >= 0 && to != dragFrom) { app.player.move(upNext[dragFrom].index, upNext[to].index); haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                                        dragFrom = -1; dragDy = 0f
                                    },
                                    onDragCancel = { dragFrom = -1; dragDy = 0f },
                                ) { change, d -> change.consume(); dragDy += d.y }
                            },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.DragHandle, "Drag to reorder", tint = Color.White.copy(.6f)) }
                    }
                }
            }
        }
    }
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

/** LRC ("[mm:ss.xx] line"), word-timed LRC ("[mm:ss.xx] <mm:ss.xx>word <mm:ss.xx>word"), or plain lyrics.
 *  Honours the [offset:±ms] tag. */
data class Lrc(val lines: List<Line>, val synced: Boolean) {
    /** [words] holds (start, text) for each word when the file times words; empty otherwise. */
    data class Line(val at: Long, val text: String, val words: List<Pair<Long, String>> = emptyList())
    companion object {
        private val TAG = Regex("""\[(\d+):(\d+(?:[.:]\d+)?)]""")
        private val WORD = Regex("""<(\d+):(\d+(?:[.:]\d+)?)>""")
        private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
        private fun ms(min: String, sec: String) = (min.toLong() * 60_000 + (sec.replace(':', '.').toDouble() * 1000)).toLong()

        fun parse(text: String?): Lrc {
            if (text.isNullOrBlank()) return Lrc(emptyList(), false)
            // a positive offset means the lyrics should come sooner
            val offset = OFFSET.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val out = ArrayList<Line>()
            for (raw in text.lines()) {
                val tags = TAG.findAll(raw).toList()
                if (tags.isEmpty()) continue
                val body = raw.substring(tags.last().range.last + 1).trim()
                val marks = WORD.findAll(body).toList()
                val words = marks.mapIndexed { i, m ->
                    val end = if (i + 1 < marks.size) marks[i + 1].range.first else body.length
                    (ms(m.groupValues[1], m.groupValues[2]) - offset).coerceAtLeast(0) to body.substring(m.range.last + 1, end)
                }.filter { it.second.isNotBlank() }
                val plain = WORD.replace(body, "").replace(Regex("""\s+"""), " ").trim()
                for (m in tags) out += Line((ms(m.groupValues[1], m.groupValues[2]) - offset).coerceAtLeast(0), plain, words)
            }
            return if (out.isNotEmpty()) Lrc(out.sortedBy { it.at }, true)
            else Lrc(text.lines().filter { !it.trim().matches(Regex("""\[[a-z]+:.*]""")) }.map { Line(0, it.trim()) }.dropWhile { it.text.isEmpty() }, false)
        }
    }
}
