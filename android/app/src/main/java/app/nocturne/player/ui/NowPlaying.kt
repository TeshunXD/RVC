package app.nocturne.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.palette.graphics.Palette
import app.nocturne.player.data.Prefs
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.delay

/** Position of the current song, refreshed a few times a second while visible. */
@Composable
fun rememberPosition(interval: Long = 250): State<Long> {
    val app = LocalApp.current
    val pos = remember { mutableLongStateOf(app.player.position()) }
    LaunchedEffect(Unit) { while (true) { pos.longValue = app.player.position(); delay(interval) } }
    return pos
}

/** A dark colour from the cover art, like the website's now-playing background. */
@Composable
fun rememberArtColor(url: String?): Color {
    val ctx = LocalContext.current
    var c by remember { mutableStateOf(Color(0xFF333333)) }
    LaunchedEffect(url) {
        if (url == null) { c = Color(0xFF333333); return@LaunchedEffect }
        val bmp = if (url.startsWith("data:")) decodeDataUrl(url)?.asAndroidBitmap() else
            (ImageLoader(ctx).execute(ImageRequest.Builder(ctx).data(url).allowHardware(false).size(96).build()) as? SuccessResult)?.image?.toBitmap()
        bmp?.let { b ->
            val p = Palette.from(b).generate()
            val sw = p.darkVibrantSwatch ?: p.vibrantSwatch ?: p.darkMutedSwatch ?: p.dominantSwatch
            sw?.let { s -> val hsv = FloatArray(3); android.graphics.Color.colorToHSV(s.rgb, hsv); hsv[2] = hsv[2].coerceAtMost(0.45f); c = Color(android.graphics.Color.HSVToColor(hsv)) }
        }
    }
    return animateColorAsState(c, tween(600), label = "art").value
}

// ================================================================ mini player
@Composable
fun MiniPlayer() {
    val app = LocalApp.current
    val ui by app.player.ui.collectAsState()
    val l = lib()
    val t = ui.currentId?.let { l.byId[it] } ?: return
    val color = rememberArtColor(t.artUri)
    val pos by rememberPosition(500)
    Column(Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp)).background(color).clickable { app.nowPlayingOpen = true }
        .pointerInput(Unit) { detectVerticalDragGestures { _, d -> if (d < -12) app.nowPlayingOpen = true } }) {
        Row(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(t.artUri, 40.dp, shape = RoundedCornerShape(4.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.5.sp, color = Color.White.copy(.75f))
            }
            val liked = l.isLiked(t.id)
            IconButton(onClick = { app.graph.library.toggleLike(t.id) }) { Icon(if (liked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder, "Like", tint = if (liked) MaterialTheme.colorScheme.primary else Color.White) }
            IconButton(onClick = { app.player.toggle() }) {
                if (ui.buffering && !ui.isPlaying) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                else Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (ui.isPlaying) "Pause" else "Play", modifier = Modifier.size(30.dp))
            }
        }
        LinearProgressIndicator(
            progress = { if (ui.durationMs > 0) (pos.toFloat() / ui.durationMs).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(2.dp).clip(RoundedCornerShape(1.dp)),
            color = Color.White, trackColor = Color.White.copy(.25f), drawStopIndicator = {},
        )
        Spacer(Modifier.height(2.dp))
    }
}

// ================================================================ full now playing
@Composable
fun NowPlaying() {
    val app = LocalApp.current
    val ui by app.player.ui.collectAsState()
    val l = lib()
    val t = ui.currentId?.let { l.byId[it] }
    if (t == null) { LaunchedEffect(Unit) { app.nowPlayingOpen = false }; return }
    BackHandler { app.nowPlayingOpen = false }
    var page by remember { mutableStateOf("art") } // art | lyrics | queue
    val color = rememberArtColor(t.artUri)
    val pos by rememberPosition()
    val lyrics = remember(t.id, l.overrides) { Lrc.parse(l.lyricsFor(t)) }
    val liked = l.isLiked(t.id)
    val lossless by app.graph.prefs.flow(Prefs.K.lossless, true).collectAsState(true)

    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(color, Color(0xFF0A0A0A)))).statusBarsPadding().navigationBarsPadding()
            .pointerInput(Unit) { detectVerticalDragGestures { _, d -> if (d > 25 && page == "art") app.nowPlayingOpen = false } },
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { app.nowPlayingOpen = false }) { Icon(Icons.Default.KeyboardArrowDown, "Close", modifier = Modifier.size(30.dp)) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("PLAYING FROM", fontSize = 10.sp, color = Color.White.copy(.7f), fontWeight = FontWeight.Bold)
                Text(t.album, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { app.album(t.album) })
            }
            IconButton(onClick = { app.menuFor = TrackMenuRequest(t) }) { Icon(Icons.Default.MoreVert, "More") }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp), Alignment.Center) {
            when (page) {
                "lyrics" -> LyricsView(lyrics, pos) { app.player.seekTo(it) }
                "queue" -> QueueView()
                else -> BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) { Art(t.artUri, minOf(maxWidth, maxHeight), shape = RoundedCornerShape(8.dp)) }
            }
        }
        Column(Modifier.padding(horizontal = 24.dp)) {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(l.artistsOf(t).joinToString(", "), color = Color.White.copy(.75f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { app.artist(t.artist) })
                }
                IconButton(onClick = { app.graph.library.toggleLike(t.id) }) { Icon(if (liked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder, "Like", tint = if (liked) MaterialTheme.colorScheme.primary else Color.White, modifier = Modifier.size(28.dp)) }
            }
            // seek bar
            var dragging by remember { mutableStateOf<Float?>(null) }
            val dur = ui.durationMs.takeIf { it > 0 } ?: t.durationMs
            Slider(
                value = dragging ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                onValueChange = { dragging = it }, onValueChangeFinished = { dragging?.let { app.player.seekTo((it * dur).toLong()) }; dragging = null },
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(.25f)),
            )
            Row {
                Text(fmt(dragging?.let { (it * dur).toLong() } ?: pos), fontSize = 11.sp, color = Color.White.copy(.7f))
                Spacer(Modifier.weight(1f))
                if (ui.lossless) { LosslessBadge(); Spacer(Modifier.weight(1f)) } else if (t.losslessUri != null && lossless) { Text("MP3 (FLAC unavailable)", fontSize = 10.sp, color = Color.White.copy(.5f)); Spacer(Modifier.weight(1f)) }
                Text(fmt(dur), fontSize = 11.sp, color = Color.White.copy(.7f))
            }
            // controls
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { app.player.setShuffle(!ui.shuffle) }) { Icon(Icons.Default.Shuffle, "Shuffle", tint = if (ui.shuffle) MaterialTheme.colorScheme.primary else Color.White) }
                IconButton(onClick = { app.player.previous() }, Modifier.size(56.dp)) { Icon(Icons.Default.SkipPrevious, "Previous", modifier = Modifier.size(40.dp)) }
                FilledIconButton(onClick = { app.player.toggle() }, Modifier.size(70.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Color.Black)) {
                    if (ui.buffering && !ui.isPlaying) CircularProgressIndicator(Modifier.size(28.dp), color = Color.Black, strokeWidth = 3.dp)
                    else Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (ui.isPlaying) "Pause" else "Play", modifier = Modifier.size(40.dp))
                }
                IconButton(onClick = { app.player.next() }, Modifier.size(56.dp)) { Icon(Icons.Default.SkipNext, "Next", modifier = Modifier.size(40.dp)) }
                IconButton(onClick = { app.player.cycleRepeat() }) {
                    Icon(if (ui.repeat == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, "Repeat", tint = if (ui.repeat != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else Color.White)
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = { page = if (page == "lyrics") "art" else "lyrics" }) { Icon(Icons.Default.Lyrics, "Lyrics", tint = if (page == "lyrics") MaterialTheme.colorScheme.primary else Color.White.copy(.8f)) }
                IconButton(onClick = { app.addToPlaylist = listOf(t.id) }) { Icon(Icons.Default.Add, "Add to playlist", tint = Color.White.copy(.8f)) }
                IconButton(onClick = { page = if (page == "queue") "art" else "queue" }) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "Queue", tint = if (page == "queue") MaterialTheme.colorScheme.primary else Color.White.copy(.8f)) }
            }
        }
    }
}

@Composable
private fun LyricsView(lyrics: Lrc, pos: Long, seek: (Long) -> Unit) {
    if (lyrics.lines.isEmpty()) { Text("No lyrics for this song", color = Color.White.copy(.6f)); return }
    val state = rememberLazyListState()
    val cur = if (lyrics.synced) lyrics.lines.indexOfLast { it.at <= pos + 250 } else -1
    LaunchedEffect(cur) { if (cur >= 0) state.animateScrollToItem((cur - 2).coerceAtLeast(0)) }
    LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 24.dp)) {
        itemsIndexed(lyrics.lines) { i, line ->
            Text(
                line.text.ifBlank { "♪" }, fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp,
                color = when { !lyrics.synced -> Color.White; i == cur -> Color.White; i < cur -> Color.White.copy(.55f); else -> Color.White.copy(.35f) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp).then(if (lyrics.synced) Modifier.clickable { seek(line.at) } else Modifier),
            )
        }
    }
}

@Composable
private fun QueueView() {
    val app = LocalApp.current
    val ui by app.player.ui.collectAsState()
    val l = lib()
    val state = rememberLazyListState(initialFirstVisibleItemIndex = ui.index.coerceAtLeast(0))
    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(ui.queue) { i, id ->
            val t = l.byId[id] ?: return@itemsIndexed
            val current = i == ui.index
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (current) Color.White.copy(.1f) else Color.Transparent).clickable { app.player.jumpTo(i) }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Art(t.artUri, 42.dp, shape = RoundedCornerShape(4.dp)); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (current) MaterialTheme.colorScheme.primary else Color.White, fontWeight = FontWeight.Medium)
                    Text(t.artist, maxLines = 1, fontSize = 12.sp, color = Color.White.copy(.65f))
                }
                if (!current) {
                    IconButton(onClick = { if (i > 0) app.player.move(i, i - 1) }) { Icon(Icons.Default.KeyboardArrowUp, "Move up", tint = Color.White.copy(.7f)) }
                    IconButton(onClick = { app.player.removeAt(i) }) { Icon(Icons.Default.Close, "Remove", tint = Color.White.copy(.7f)) }
                }
            }
        }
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
