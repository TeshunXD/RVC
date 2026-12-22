package app.nocturne.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nocturne.player.data.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar

private fun dateOf(ms: Long): String = if (ms <= 0) "" else Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().format(DateTimeFormatter.ofPattern("MMMM d, yyyy"))
private fun yearOf(a: Album) = a.tracks.firstNotNullOfOrNull { it.year } ?: a.added.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).year.toString() }
private fun kind(a: Album) = if (a.single || a.tracks.size <= 2) "Single" else if (a.tracks.size <= 6) "EP" else "Album"

@Composable
private fun Avatar() {
    val app = LocalApp.current
    val user by app.graph.account.user.collectAsState()
    Box(Modifier.padding(end = 8.dp).size(34.dp).clip(CircleShape).background(if (user != null) LocalAccent.current else N.elev2).clickable { app.go("settings") }, Alignment.Center) {
        val pic = myPicture()
        if (user != null && pic != null) coil3.compose.AsyncImage(pic, "Account and settings", contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.matchParentSize())
        else if (user != null) Text(user!!.username.take(1).uppercase(), style = T.headline.copy(fontSize = 15.sp))
        else Icon(Icons.Rounded.Person, "Account and settings", tint = N.sub, modifier = Modifier.size(22.dp))
    }
}

// ================================================================ Home
@Composable
fun HomeScreen() {
    val app = LocalApp.current
    val l = lib()
    val ui by app.player.ui.collectAsState()
    val greeting = remember { when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" } }
    val home by app.graph.library.home.collectAsState()
    fun no(key: String, what: String) { app.graph.library.dismiss(key); app.toast("Hidden: $what. Bring it back in Settings") }
    LargeTitlePage("Home", actions = { Avatar() }) {
        if (!l.loaded || l.tracks.isEmpty()) {
            item { if (l.loaded) EmptyState(Icons.Rounded.CloudOff, "No music yet", "Connect to the internet to load the Nocturne library, or add music from your phone in Settings.", "Open Settings") { app.go("settings") } else LoadingRow() }
            return@LargeTitlePage
        }
        item { Text(greeting, style = T.subhead, color = N.sub, modifier = Modifier.padding(start = 20.dp, top = 0.dp)) }

        // Top Picks: tall cards with a caption above, artwork on top and a tinted label below
        item {
            val picks = topPicks(l, home.mix)
            SectionHeader("Top Picks for You", topPadding = 18.dp)
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(picks) { p -> PickCard(p) }
            }
        }
        if (home.continueListening.isNotEmpty()) item {
            ReasonHeader("Continue Listening", "Albums you started and haven't finished", onDismiss = null)
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(home.continueListening, key = { it.album.name }) { r ->
                    val ids = r.album.tracks.map { it.id }
                    Tile(r.album.name, "Next: ${r.next.title}", r.album.art, { app.player.play(ids, ids.indexOf(r.next.id).coerceAtLeast(0)) })
                }
            }
        }
        val recent = recentCollections(l)
        if (recent.isNotEmpty()) item {
            SectionHeader("Recently Played", onClick = { app.go("recent") })
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(recent) { c -> CollectionTile(c) } }
        }
        val heavy = home.heavyRotation
        if (heavy != null) item {
            ReasonHeader(heavy.title, heavy.reason, onDismiss = { no(heavy.key, heavy.title) }, onClick = { app.go("top") })
            SongGridShelf(heavy.tracks)
        } else {
            val most = l.tracks.filter { l.plays(it.id) > 0 }.sortedByDescending { l.plays(it.id) }.take(16)
            if (most.isNotEmpty()) item {
                SectionHeader("On Repeat", onClick = { app.go("top") })
                SongGridShelf(most)
            }
        }
        item { ChartShelf() }
        home.because.forEach { b ->
            item(key = b.key) {
                ReasonHeader(b.title, b.reason, onDismiss = { no(b.key, b.title) })
                SongGridShelf(b.tracks, suggested = true)
            }
        }
        item { Shelf("Recently Added", l.albumsByAdded().take(14), onHeader = { app.go("library/albums") }) { a -> Tile(a.name, a.artist, a.art, { app.album(a.name) }) } }
        if (ui.currentId == null && l.history.isEmpty()) item {
            SectionHeader("Start Listening")
            SongGridShelf(l.tracks.shuffled(java.util.Random(7)).take(12))
        }
        item { Shelf("Your Playlists", l.playlists, onHeader = { app.go("library/playlists") }) { p -> Tile(p.p.name, plural(p.trackIds.size, "song"), null, { app.playlist(p.p.id) }, artSlot = { PlaylistArt(p.p.image, p.trackIds, 166.dp, RoundedCornerShape(8.dp)) }) } }
        item { Shelf("Artists You Love", l.artists.filter { it.mainCount > 0 }.sortedByDescending { a -> a.tracks.sumOf { l.plays(it.id) } }.take(14), onHeader = { app.go("library/artists") }) { a ->
            Tile(a.name, null, a.image, { app.artist(a.name) }, size = 130.dp, round = true, icon = Icons.Rounded.Person)
        } }
        home.discover?.let { d -> item(key = d.key) {
            ReasonHeader(d.title, d.reason, onDismiss = { no(d.key, d.title) })
            SongGridShelf(d.tracks, suggested = true)
        } }
        home.albumsToLove?.let { a -> item(key = a.key) {
            ReasonHeader(a.title, a.reason, onDismiss = { no(a.key, a.title) })
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(a.albums, key = { it.name }) { al -> Tile(al.name, al.artist, al.art, { app.album(al.name) }) }
            }
        } }
        home.forgotten?.let { f -> item(key = f.key) {
            ReasonHeader(f.title, f.reason, onDismiss = { no(f.key, f.title) })
            SongGridShelf(f.tracks, suggested = true)
        } }
        if (l.likes.isNotEmpty()) item {
            val favs = l.likes.mapNotNull { l.byId[it.trackId] }.take(16)
            SectionHeader("From Your Favorites", onClick = { app.go("favorites") })
            SongGridShelf(favs)
        }
    }
}

@Composable
fun LoadingRow() = Box(Modifier.fillMaxWidth().padding(64.dp), Alignment.Center) { CircularProgressIndicator(color = LocalAccent.current, strokeWidth = 2.5.dp) }

private data class Pick(val caption: String, val title: String, val sub: String, val art: String?, val play: List<String>, val open: (() -> Unit)?, val starred: Boolean = false)

@Composable
private fun topPicks(l: LibraryState, personal: Discovery.SongShelf?): List<Pick> {
    val app = LocalApp.current
    val seed = remember { System.currentTimeMillis() / 86_400_000 }
    return remember(l.tracks, l.likes, l.history, seed, personal) {
        buildList {
            // only called "Made for You" once there's listening to base it on; before that it's an honest shuffle
            val mix = personal?.tracks ?: l.tracks.shuffled(java.util.Random(seed)).take(40)
            add(Pick(if (personal != null) "Made for You" else "Shuffle the Library", if (personal != null) "Your Mix" else "Nocturne Mix",
                mix.take(3).map { it.artist }.distinct().joinToString(", "), mix.firstNotNullOfOrNull { it.artUri }, mix.map { it.id }, null))
            if (l.likes.isNotEmpty()) {
                val f = l.likes.mapNotNull { l.byId[it.trackId] }
                add(Pick("Your Favorites", "Favorite Songs", plural(f.size, "song"), null, f.map { it.id }, { app.go("favorites") }, starred = true))
            }
            val lastAlbum = l.history.firstNotNullOfOrNull { l.byId[it.trackId] }?.let { l.album(it.album) }
            if (lastAlbum != null) add(Pick("Listen Again", lastAlbum.name, lastAlbum.artist, lastAlbum.art, lastAlbum.tracks.map { it.id }, { app.album(lastAlbum.name) }))
            l.albumsByAdded().firstOrNull { it.name != lastAlbum?.name }?.let { a -> add(Pick("New in Your Library", a.name, a.artist, a.art, a.tracks.map { it.id }, { app.album(a.name) })) }
            val topArtist = l.artists.maxByOrNull { a -> a.tracks.sumOf { l.plays(it.id) } * 10 + a.mainCount }
            if (topArtist != null) {
                val ids = (topArtist.tracks + l.similarArtists(topArtist.name).take(4).flatMap { it.tracks.take(5) }).distinctBy { it.id }.shuffled(java.util.Random(seed + 3)).map { it.id }
                add(Pick("Because You Listen to ${topArtist.name}", "${topArtist.name} Station", "Station", topArtist.image, ids, null))
            }
        }
    }
}

@Composable
private fun PickCard(p: Pick) {
    val app = LocalApp.current
    val color = rememberArtColor(p.art)
    Column(Modifier.width(232.dp)) {
        Text(p.caption, style = T.footnote, color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.clip(RoundedCornerShape(12.dp)).background(if (p.starred) LocalAccent.current.copy(alpha = .9f) else color).clickable {
            if (p.open != null) p.open.invoke() else app.player.play(p.play)
        }) {
            Box {
                if (p.starred) FavoritesArt(232.dp, RoundedCornerShape(0.dp)) else ArtBox(p.art, Modifier.size(232.dp), RoundedCornerShape(0.dp))
                Box(Modifier.align(Alignment.BottomEnd).padding(10.dp)) {
                    CircleButton(Icons.Rounded.PlayArrow, "Play", { app.player.play(p.play) }, size = 34.dp, tint = Color.White, background = Color.Black.copy(.45f), iconSize = 22.dp)
                }
            }
            Column(Modifier.fillMaxWidth().height(78.dp).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(p.title, style = T.headline.copy(fontSize = 16.sp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.sub, style = T.footnote, color = Color.White.copy(.72f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private sealed interface Coll { data class A(val a: Album) : Coll; data class P(val p: Playlist) : Coll; data object Fav : Coll }

private fun recentCollections(l: LibraryState): List<Coll> {
    val out = LinkedHashSet<String>()
    val res = ArrayList<Coll>()
    for (h in l.history) {
        val t = l.byId[h.trackId] ?: continue
        if (out.add("a:" + t.album)) l.album(t.album)?.let { res += Coll.A(it) }
        if (res.size >= 14) break
    }
    return res
}

@Composable
private fun CollectionTile(c: Coll) {
    val app = LocalApp.current
    when (c) {
        is Coll.A -> Tile(c.a.name, c.a.artist, c.a.art, { app.album(c.a.name) })
        is Coll.P -> Tile(c.p.p.name, "Playlist", null, { app.playlist(c.p.p.id) }, artSlot = { PlaylistArt(c.p.p.image, c.p.trackIds, 166.dp, RoundedCornerShape(8.dp)) })
        Coll.Fav -> Tile("Favorite Songs", "Playlist", null, { app.go("favorites") }, artSlot = { FavoritesArt(166.dp, RoundedCornerShape(8.dp)) })
    }
}

/** Four rows of songs that scroll sideways in pages (the "song shelf" layout). */
@Composable
fun SongGridShelf(songs: List<TrackEntity>, suggested: Boolean = false) {
    val app = LocalApp.current
    val w = (LocalConfiguration.current.screenWidthDp - 40).dp
    val rows = minOf(4, songs.size).coerceAtLeast(1)
    LazyHorizontalGrid(
        rows = GridCells.Fixed(rows), modifier = Modifier.height(64.dp * rows),
        contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(songs.size) { i ->
            val t = songs[i]
            Box(Modifier.width(w - 24.dp)) {
                Row(Modifier.fillMaxSize().clickable { app.player.play(songs.map { it.id }, i) }, verticalAlignment = Alignment.CenterVertically) {
                    Art(t.artUri, 48.dp, shape = RoundedCornerShape(5.dp)); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(Modifier.height(63.5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.title, style = T.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${t.artist} · ${t.album}", style = T.footnote.copy(fontSize = 14.sp), color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { app.menuFor = TrackMenuRequest(t, suggested = suggested) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreHoriz, "More", tint = N.text, modifier = Modifier.size(20.dp)) }
                        }
                        if ((i + 1) % rows != 0) HorizontalDivider(thickness = 0.5.dp, color = N.line)
                    }
                }
            }
        }
    }
}

// ================================================================ New
@Composable
fun NewScreen() {
    val app = LocalApp.current
    val l = lib()
    LargeTitlePage("New", actions = { Avatar() }) {
        if (l.tracks.isEmpty()) { item { if (l.loaded) EmptyState(Icons.Rounded.NewReleases, "Nothing new yet", "New music shows up here.") else LoadingRow() }; return@LargeTitlePage }
        val latest = l.albumsByAdded()
        // featured: wide cards with a small red kicker, title and subtitle above the artwork
        item {
            val w = (LocalConfiguration.current.screenWidthDp - 40).dp
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                items(latest.take(6)) { a ->
                    Column(Modifier.width(w).clickable { app.album(a.name) }) {
                        HorizontalDivider(thickness = 0.5.dp, color = N.line)
                        Spacer(Modifier.height(8.dp))
                        Text(("New " + kind(a)).uppercase(), style = T.caption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp), color = N.sub)
                        Text(a.name, style = T.title3.copy(fontWeight = FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(a.artist, style = T.title3.copy(fontWeight = FontWeight.Normal), color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(10.dp))) {
                            val c = rememberArtColor(a.art)
                            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(c, Color.Black))))
                            Row(Modifier.matchParentSize().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                                Art(a.art, w / 2.1f, Modifier.artShadow(8.dp), RoundedCornerShape(8.dp))
                                Spacer(Modifier.width(16.dp))
                                Column {
                                    Text(plural(a.tracks.size, "song"), style = T.footnote, color = Color.White.copy(.8f))
                                    Text(totalLength(a.tracks), style = T.footnote, color = Color.White.copy(.6f))
                                    Spacer(Modifier.height(12.dp))
                                    CircleButton(Icons.Rounded.PlayArrow, "Play", { app.player.play(a.tracks.map { it.id }) }, 40.dp, Color.Black, Color.White, 26.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            val newest = l.tracks.sortedByDescending { it.added }.take(16)
            SectionHeader("New Songs", onClick = { app.go("library/songs") })
            SongGridShelf(newest)
        }
        item { Shelf("Latest Releases", latest.take(16)) { a -> Tile(a.name, a.artist, a.art, { app.album(a.name) }) } }
        item {
            val top = l.tracks.sortedByDescending { l.plays(it.id) * 1000 + (it.added / 86_400_000) }.take(16)
            SectionHeader("Top Songs", onClick = { app.go("top") })
            SongGridShelf(top)
        }
        item { Shelf("Singles", latest.filter { kind(it) == "Single" }.take(16)) { a -> Tile(a.name, a.artist, a.art, { app.album(a.name) }) } }
        if (l.genres.isNotEmpty()) item {
            SectionHeader("Browse by Genre")
            CategoryGrid(l.genres.take(10).map { it to "genre/${android.net.Uri.encode(it)}" })
        }
    }
}

/** Two-column colour tiles with a bold label in the corner (browse categories). */
@Composable
fun CategoryGrid(tiles: List<Pair<String, String>>) {
    val app = LocalApp.current
    val l = lib()
    val colors = listOf(0xFF8E3A59, 0xFF2D4F7C, 0xFF5B3E8C, 0xFF2E6B4F, 0xFF8C5A2B, 0xFF7C2D3A, 0xFF2B6E7C, 0xFF6B6B2E, 0xFF4B2E7C, 0xFF7C4B2E)
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(2).forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEachIndexed { i, (name, route) ->
                    val art = l.tracks.firstOrNull { it.genre == name }?.artUri
                    Box(Modifier.weight(1f).aspectRatio(1.45f).clip(RoundedCornerShape(10.dp)).background(Color(colors[(r * 2 + i) % colors.size])).clickable { app.go(route) }) {
                        if (art != null && route.startsWith("genre/")) Art(art, 74.dp, Modifier.align(Alignment.BottomEnd).offset(14.dp, 8.dp).graphicsRotate(22f), RoundedCornerShape(6.dp))
                        Text(name, style = T.headline, maxLines = 2, modifier = Modifier.align(Alignment.BottomStart).padding(12.dp))
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun Modifier.graphicsRotate(deg: Float) = this.rotate(deg)

// ================================================================ Radio
@Composable
fun RadioScreen() {
    val app = LocalApp.current
    val l = lib()
    val seed = remember { System.currentTimeMillis() / 3_600_000 }
    LargeTitlePage("Radio", actions = { Avatar() }) {
        if (l.tracks.isEmpty()) { item { if (l.loaded) EmptyState(Icons.Rounded.Sensors, "No stations yet", "Stations are made from your music.") else LoadingRow() }; return@LargeTitlePage }
        item {
            val all = l.tracks.shuffled(java.util.Random(seed)).map { it.id }
            val w = (LocalConfiguration.current.screenWidthDp - 40).dp
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                HorizontalDivider(thickness = 0.5.dp, color = N.line)
                Spacer(Modifier.height(8.dp))
                Text("LIVE STATION", style = T.caption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp), color = N.sub)
                Text("Nocturne Radio", style = T.title3.copy(fontWeight = FontWeight.Normal))
                Text("Everything in the library, shuffled", style = T.title3.copy(fontWeight = FontWeight.Normal), color = N.sub)
                Spacer(Modifier.height(10.dp))
                Box(Modifier.width(w).aspectRatio(1.6f).clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(listOf(LocalAccent.current, Color(0xFF2A0710)))).clickable { app.player.play(all) }) {
                    Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy((-28).dp)) {
                        l.albumsByAdded().take(4).forEach { a -> Art(a.art, 96.dp, Modifier.artShadow(8.dp), RoundedCornerShape(8.dp)) }
                    }
                    Text("Nocturne", style = T.title1, color = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(14.dp))
                    Box(Modifier.align(Alignment.BottomEnd).padding(12.dp)) { CircleButton(Icons.Rounded.PlayArrow, "Play", { app.player.play(all) }, 40.dp, Color.Black, Color.White, 26.dp) }
                }
            }
        }
        item {
            val stations = l.artists.filter { it.mainCount > 0 }.sortedByDescending { a -> a.tracks.sumOf { l.plays(it.id) } * 10 + a.tracks.size }.take(12)
            Shelf("Artist Stations", stations) { a ->
                val ids = (a.tracks + l.similarArtists(a.name).take(5).flatMap { it.tracks.take(6) }).distinctBy { it.id }.shuffled(java.util.Random(seed + a.name.hashCode())).map { it.id }
                StationTile(a.name + " Station", a.image) { app.player.play(ids) }
            }
        }
        if (l.genres.isNotEmpty()) item {
            Shelf("Genre Stations", l.genres) { g ->
                val ts = l.tracks.filter { it.genre == g }
                StationTile(g, ts.firstOrNull()?.artUri) { app.player.play(ts.shuffled(java.util.Random(seed)).map { it.id }) }
            }
        }
        item {
            val albums = l.albums.filter { it.tracks.size > 2 }.shuffled(java.util.Random(seed + 9)).take(10)
            Shelf("Album Stations", albums) { a ->
                StationTile(a.name, a.art) { app.player.play((a.tracks + a.tracks.flatMap { l.similarTracks(it, 3) }).distinctBy { it.id }.map { it.id }) }
            }
        }
        if (l.likes.size >= 3) item {
            SectionHeader("Your Stations")
            ListRow("Favorites Station", "Your favorite songs and songs like them", {
                val fav = l.likes.mapNotNull { l.byId[it.trackId] }
                app.player.play((fav + fav.flatMap { l.similarTracks(it, 2) }).distinctBy { it.id }.shuffled().map { it.id })
            }, { FavoritesArt(56.dp) }, trailing = { Icon(Icons.Rounded.PlayArrow, null, tint = LocalAccent.current) })
        }
    }
}

@Composable
private fun StationTile(title: String, art: String?, onPlay: () -> Unit) {
    Column(Modifier.width(166.dp).clickable(onClick = onPlay)) {
        Box {
            Art(art, 166.dp, shape = RoundedCornerShape(8.dp), icon = Icons.Rounded.Sensors)
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(8.dp)).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.55f)))))
            Icon(Icons.Rounded.Sensors, null, tint = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(10.dp).size(20.dp))
        }
        Spacer(Modifier.height(7.dp))
        Text(title, style = T.footnote.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("Station", style = T.footnote, color = N.sub)
    }
}

// ================================================================ Library
@Composable
fun LibraryScreen() {
    val app = LocalApp.current
    val l = lib()
    LargeTitlePage("Library", actions = { Avatar() }) {
        item {
            Spacer(Modifier.height(4.dp))
            NavRow(Icons.AutoMirrored.Filled.QueueMusic, "Playlists", { app.go("library/playlists") })
            NavRow(Icons.Rounded.MicExternalOn, "Artists", { app.go("library/artists") })
            NavRow(Icons.Rounded.Album, "Albums", { app.go("library/albums") })
            NavRow(Icons.Rounded.MusicNote, "Songs", { app.go("library/songs") })
            NavRow(Icons.Rounded.Star, "Favorite Songs", { app.go("favorites") })
            NavRow(Icons.Rounded.History, "Recently Played", { app.go("recent") })
            if (l.genres.isNotEmpty()) NavRow(Icons.Rounded.Category, "Genres", { app.go("library/genres") })
            NavRow(Icons.Rounded.Folder, "Music on This Phone", { app.go("settings") })
        }
        val added = l.albumsByAdded().take(24)
        if (added.isNotEmpty()) {
            item { SectionHeader("Recently Added") }
            items(added.chunked(2)) { row ->
                val w = ((LocalConfiguration.current.screenWidthDp - 40 - 14) / 2).dp
                Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { a -> Tile(a.name, a.artist, a.art, { app.album(a.name) }, size = w) }
                }
            }
        }
    }
}

@Composable
fun LibraryPlaylists() {
    val app = LocalApp.current
    val l = lib()
    var creating by remember { mutableStateOf(false) }
    LargeTitlePage("Playlists", back = true) {
        item {
            ListRow("New Playlist…", null, { creating = true }, {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)).background(N.elev2), Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = LocalAccent.current, modifier = Modifier.size(28.dp)) }
            }, trailing = {})
            ListRow("Favorite Songs", "Playlist", { app.go("favorites") }, { FavoritesArt(56.dp) })
        }
        items(l.playlists, key = { it.p.id }) { p -> ListRow(p.p.name, (if (p.p.pinned) "Pinned · " else "") + plural(p.trackIds.size, "song"), { app.playlist(p.p.id) }, { PlaylistArt(p.p.image, p.trackIds, 56.dp) }) }
    }
    if (creating) NameDialog("New Playlist", "My Playlist #${l.playlists.size + 1}", "Create", onDismiss = { creating = false }) { name ->
        creating = false; app.scope.launch { app.playlist(app.graph.library.createPlaylist(name)) }
    }
}

@Composable
fun LibraryArtists() {
    val app = LocalApp.current
    val l = lib()
    var sort by rememberSaveable { mutableStateOf("Name") }
    val list = remember(l, sort) { LibrarySort.artists(l, sort) }
    LargeTitlePage("Artists", back = true, actions = { SortMenu(sort, LibrarySort.ARTISTS) { sort = it } }) {
        items(list, key = { it.name }) { a ->
            ListRow(a.name, null, { app.artist(a.name) }, { Art(a.image, 48.dp, shape = CircleShape, icon = Icons.Rounded.Person) })
        }
    }
}

@Composable
fun LibraryAlbums() {
    val app = LocalApp.current
    val l = lib()
    var sort by rememberSaveable { mutableStateOf("Recently Added") }
    val list = remember(l, sort) { LibrarySort.albums(l, sort) }
    LargeTitlePage("Albums", back = true, actions = { SortMenu(sort, LibrarySort.ALBUMS) { sort = it } }) {
        items(list.chunked(2)) { row ->
            val w = ((LocalConfiguration.current.screenWidthDp - 40 - 14) / 2).dp
            Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { row.forEach { a -> Tile(a.name, a.artist, a.art, { app.album(a.name) }, size = w) } }
        }
    }
}

@Composable
fun LibrarySongs() {
    val app = LocalApp.current
    val l = lib()
    var sort by rememberSaveable { mutableStateOf("Recently Added") }
    val list = remember(l, sort) { LibrarySort.songs(l, sort) }
    LargeTitlePage("Songs", back = true, actions = { SortMenu(sort, LibrarySort.SONGS) { sort = it } }) {
        item { PlayShufflePills({ app.player.play(list.map { it.id }) }, { app.player.play(list.map { it.id }, shuffle = true) }) }
        itemsIndexed(list, key = { _, t -> t.id }) { i, t -> SongRow(t, { app.player.play(list.map { it.id }, i) }) }
    }
}

@Composable
fun LibraryGenres() {
    val l = lib()
    LargeTitlePage("Genres", back = true) { item { Spacer(Modifier.height(8.dp)); CategoryGrid(l.genres.map { it to "genre/${android.net.Uri.encode(it)}" }) } }
}

@Composable
fun SortMenu(current: String, options: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("Sort", style = T.body, color = LocalAccent.current) }
        DropdownMenu(open, { open = false }, containerColor = N.elev2) {
            options.forEach { o -> DropdownMenuItem({ Text(o, style = T.body) }, { onPick(o); open = false }, trailingIcon = { if (o == current) Icon(Icons.Rounded.Check, null) }) }
        }
    }
}

/** Two grey pills, "Play" and "Shuffle", as at the top of song lists. */
@Composable
fun PlayShufflePills(onPlay: () -> Unit, onShuffle: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PillButton(Icons.Rounded.PlayArrow, "Play", onPlay, Modifier.weight(1f))
        PillButton(Icons.Rounded.Shuffle, "Shuffle", onShuffle, Modifier.weight(1f))
    }
}

// ================================================================ Search
@Composable
fun SearchScreen() {
    val app = LocalApp.current
    val l = lib()
    var q by rememberSaveable { mutableStateOf("") }
    var scope by rememberSaveable { mutableStateOf("Top Results") }
    val recentJson by app.graph.prefs.flow(Prefs.K.searches, "[]").collectAsState("[]")
    val recent = remember(recentJson) { runCatching { JSONArray(recentJson).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList()) }
    fun keep(term: String) = app.scope.launch {
        if (term.isBlank()) return@launch
        app.graph.prefs.set(Prefs.K.searches, JSONArray((listOf(term) + recent.filter { !it.equals(term, true) }).take(10)).toString())
    }
    val needle = q.trim()
    // searched off the main thread, a moment after you stop typing; a newer keystroke cancels the older search
    val res by produceState(Search.Results(), needle, l) {
        if (needle.isEmpty()) { value = Search.Results(); return@produceState }
        delay(120)
        value = withContext(Dispatchers.Default) { Search.run(l, needle) }
    }
    val people = rememberPeople(needle)
    val settled = res.query == needle  // results on screen are for what's typed now
    val songs = res.songs; val artists = res.artists; val albums = res.albums; val playlists = res.playlists

    LargeTitlePage("Search", actions = { Avatar() }) {
        item {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).background(N.elev2).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Search, null, tint = N.sub, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (q.isEmpty()) Text("Artists, Songs, Lyrics, and More", style = T.body, color = N.sub)
                    BasicTextField(q, { q = it }, singleLine = true, textStyle = T.body.copy(color = N.text), cursorBrush = SolidColor(LocalAccent.current),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keep(q.trim()) }), modifier = Modifier.fillMaxWidth())
                }
                if (q.isNotEmpty()) Icon(Icons.Rounded.Cancel, "Clear", tint = N.sub, modifier = Modifier.size(18.dp).clickable { q = "" })
            }
        }
        if (needle.isEmpty()) {
            if (recent.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Recently Searched", style = T.title3, modifier = Modifier.weight(1f))
                        TextButton(onClick = { app.scope.launch { app.graph.prefs.set(Prefs.K.searches, "[]") } }) { Text("Clear", style = T.body, color = LocalAccent.current) }
                    }
                }
                items(recent) { r -> ListRow(r, null, { q = r }, { Icon(Icons.Rounded.Search, null, tint = N.sub, modifier = Modifier.size(22.dp)) }, trailing = {}) }
            }
            item {
                SectionHeader("Browse Categories")
                CategoryGrid(listOf("New" to "new", "Radio" to "radio", "Top Songs" to "top", "Albums" to "library/albums", "Artists" to "library/artists", "Favorite Songs" to "favorites") +
                    l.genres.take(6).map { it to "genre/${android.net.Uri.encode(it)}" })
            }
            return@LargeTitlePage
        }
        if (res.suggestions.isNotEmpty()) items(res.suggestions, key = { "sug" + it.first + it.second }) { (k, name) ->
            ListRow(name, k.name, { q = name; keep(name) }, { Icon(Icons.Rounded.Search, null, tint = N.sub, modifier = Modifier.size(22.dp)) }, trailing = {}, divider = false)
        }
        item {
            SegmentedControl(listOf("Top Results", "Songs", "Artists", "Albums"), scope) { scope = it }
        }
        if (!settled && res.isEmpty) return@LargeTitlePage   // first results still coming: no "No Results" flash
        if (res.isEmpty && people.isEmpty()) {
            item { EmptyState(Icons.Rounded.SearchOff, "No Results", "Try a new search.") }
            return@LargeTitlePage
        }
        val all = scope == "Top Results"
        if ((all || scope == "Artists") && artists.isNotEmpty()) items(if (all) artists.take(3) else artists) { a ->
            ListRow(a.name, "Artist", { keep(q.trim()); app.artist(a.name) }, { Art(a.image, 56.dp, shape = CircleShape, icon = Icons.Rounded.Person) })
        }
        if ((all || scope == "Albums") && albums.isNotEmpty()) items(if (all) albums.take(3) else albums) { a ->
            ListRow(a.name, kind(a) + " · " + a.artist, { keep(q.trim()); app.album(a.name) }, { Art(a.art, 56.dp) })
        }
        if (all && playlists.isNotEmpty()) items(playlists) { p -> ListRow(p.p.name, "Playlist", { app.playlist(p.p.id) }, { PlaylistArt(p.p.image, p.trackIds, 56.dp) }) }
        if (all) items(people, key = { "u" + it.username }) { p -> ListRow(p.name, "Profile", { keep(q.trim()); app.user(p.username) }, { Face(p, 56.dp) }) }
        if (all && res.genres.isNotEmpty()) items(res.genres.take(3), key = { "g$it" }) { gname ->
            ListRow(gname, "Genre", { keep(q.trim()); app.go("genre/${android.net.Uri.encode(gname)}") }, { Art(l.tracks.firstOrNull { it.genre == gname }?.artUri, 56.dp, icon = Icons.Rounded.Category) })
        }
        if ((all || scope == "Songs") && songs.isNotEmpty()) {
            val shown = if (all) songs.take(12) else songs
            itemsIndexed(shown, key = { _, t -> "s" + t.id }) { i, t ->
                val from = Search.sourceLabel(t.source) + (res.alsoIn[t.id]?.let { " · also in " + it.joinToString() } ?: "")
                SongRow(t, { keep(q.trim()); app.player.play(shown.map { it.id }, i) }, subtitle = "Song · ${t.artist} · $from")
            }
        }
    }
}

@Composable
fun SegmentedControl(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp).fillMaxWidth().height(32.dp).clip(RoundedCornerShape(9.dp)).background(N.elev2).padding(2.dp)) {
        options.forEach { o ->
            val on = o == selected
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(7.dp)).background(if (on) N.elev3 else Color.Transparent).clickable { onSelect(o) }, Alignment.Center) {
                Text(o, style = T.footnote.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
            }
        }
    }
}


// ================================================================ album / playlist / favorites
/**
 * The collection page: artwork centred near the top on a wash of its own colour, title, a red subtitle line,
 * small metadata, the Shuffle / Play / third-button row, then the numbered song list and a footer.
 */
@Composable
fun CollectionPage(
    title: String, red: String?, onRed: (() -> Unit)?, meta: String?, artColorUrl: String?,
    art: @Composable (Dp) -> Unit, ids: List<String>, menu: (@Composable () -> Unit)?, third: (@Composable () -> Unit)?,
    description: String? = null, body: LazyListScope.() -> Unit,
) {
    val app = LocalApp.current
    val state = rememberLazyListState()
    val color = rememberArtColor(artColorUrl)
    val collapsed by remember { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 560 } }
    val artSize = (LocalConfiguration.current.screenWidthDp * 0.64f).dp
    Box(Modifier.fillMaxSize().background(N.bg)) {
        Box(Modifier.fillMaxWidth().height(560.dp).background(Brush.verticalGradient(listOf(color.copy(alpha = .9f), color.copy(alpha = .35f), Color.Transparent))))
        LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current + 16.dp)) {
            item {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.artShadow(10.dp, 24.dp)) { art(artSize) }
                    Spacer(Modifier.height(18.dp))
                    Text(title, style = T.title2.copy(fontSize = 21.sp), textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (red != null) Text(red, style = T.title2.copy(fontSize = 21.sp, fontWeight = FontWeight.Normal), color = LocalAccent.current, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 32.dp).then(if (onRed != null) Modifier.clickable(onClick = onRed) else Modifier), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (meta != null) { Spacer(Modifier.height(4.dp)); Text(meta, style = T.caption.copy(fontWeight = FontWeight.Medium), color = N.sub, textAlign = TextAlign.Center) }
                    PlayRow({ app.player.play(ids) }, { app.player.play(ids, shuffle = true) }, third)
                    if (description != null) Text(description, style = T.footnote, color = N.sub, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp))
                    Spacer(Modifier.height(4.dp))
                }
            }
            body()
        }
        // fixed header: round back and more buttons; a bar with the title once the artwork scrolls away
        AnimatedVisibility(collapsed, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxWidth().background(Color(0xF0101010)).statusBarsPadding().height(52.dp)) {
                Text(title, style = T.headline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(horizontal = 72.dp))
                HorizontalDivider(Modifier.align(Alignment.BottomCenter), 0.5.dp, N.line)
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            CircleButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", { app.back() }, 34.dp, iconSize = 16.dp, background = Color.Black.copy(.28f))
            Spacer(Modifier.weight(1f))
            menu?.invoke()
        }
    }
}

@Composable
internal fun MoreCircle(content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        CircleButton(Icons.Rounded.MoreHoriz, "More", { open = true }, 34.dp, iconSize = 22.dp, background = Color.Black.copy(.28f))
        DropdownMenu(open, { open = false }, containerColor = N.elev2, shape = RoundedCornerShape(14.dp)) { content { open = false } }
    }
}

@Composable
internal fun MenuEntry(label: String, icon: ImageVector, destructive: Boolean = false, onClick: () -> Unit) =
    DropdownMenuItem({ Text(label, style = T.body, color = if (destructive) Color(0xFFFF453A) else N.text) }, onClick,
        trailingIcon = { Icon(icon, null, tint = if (destructive) Color(0xFFFF453A) else N.text, modifier = Modifier.size(20.dp)) }, modifier = Modifier.widthIn(min = 240.dp))

@Composable
private fun Footer(lines: List<String>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) { lines.filter { it.isNotBlank() }.forEach { Text(it, style = T.footnote, color = N.sub) } }
}

@Composable
fun AlbumScreen(name: String) {
    val app = LocalApp.current
    val l = lib()
    val a = l.album(name) ?: return Missing("This album isn't in your library")
    val ids = a.tracks.map { it.id }
    val allFav = ids.isNotEmpty() && ids.all { l.isLiked(it) }
    val numbers = publicStats(fresh = true)
    val meta = listOfNotNull(a.tracks.firstNotNullOfOrNull { it.genre }, yearOf(a), if (a.tracks.any { it.losslessUri != null }) "Lossless" else null).joinToString(" · ") +
        (numbers?.total(a.tracks)?.let { "\n" + countsText(it) } ?: "")
    CollectionPage(
        a.name, a.artist, { app.artist(a.artist) }, meta, a.art, { s -> Art(a.art, s, shape = RoundedCornerShape(10.dp)) }, ids,
        menu = {
            MoreCircle { close ->
                MenuEntry("Add to a Playlist…", Icons.AutoMirrored.Filled.PlaylistAdd) { close(); app.addToPlaylist = ids }
                MenuEntry("Play Next", Icons.Rounded.LowPriority) { close(); app.player.playNext(ids) }
                MenuEntry("Play Last", Icons.AutoMirrored.Filled.QueueMusic) { close(); app.player.addToQueue(ids) }
                MenuEntry("Go to Artist", Icons.Rounded.Person) { close(); app.artist(a.artist) }
            }
        },
        third = {
            CircleButton(if (allFav) Icons.Rounded.Check else Icons.Rounded.Add, if (allFav) "In Favorites" else "Add to Favorites", {
                ids.filter { allFav || !l.isLiked(it) }.forEach { app.graph.library.toggleLike(it) }
                app.toast(if (allFav) "Removed from Favorite Songs" else "Added to Favorite Songs")
            }, 48.dp, tint = N.text, background = N.elev2, iconSize = 24.dp)
        },
    ) {
        itemsIndexed(a.tracks, key = { _, t -> t.id }) { i, t ->
            val feat = t.featuring?.takeUnless { t.title.contains("feat", ignoreCase = true) }?.let { "feat. $it" }
            val plays = numbers?.song(t)?.plays?.takeIf { it > 0 }?.let { many(it, "play") }
            SongRow(t, { app.player.play(ids, i) }, number = t.trackNo?.let { it % 1000 } ?: (i + 1), showArt = false, subtitle = listOfNotNull(feat, plays).joinToString(" · ").ifEmpty { null })
        }
        item {
            Footer(listOf(dateOf(a.added), "${plural(a.tracks.size, "song")}, ${totalLength(a.tracks)}"))
            val more = l.albums.filter { it.artist == a.artist && it.name != a.name }
            Shelf("More by ${a.artist}", more) { o -> Tile(o.name, yearOf(o), o.art, { app.album(o.name) }) }
            Shelf("You Might Also Like", l.similarArtists(a.artist).flatMap { s -> l.albums.filter { it.artist == s.name } }.distinctBy { it.name }.take(10)) { o -> Tile(o.name, o.artist, o.art, { app.album(o.name) }) }
        }
    }
}

@Composable
fun PlaylistScreen(id: String) {
    val app = LocalApp.current
    val l = lib()
    val p = l.playlist(id) ?: return Missing("This playlist was deleted")
    val tracks = p.trackIds.mapIndexedNotNull { i, tid -> l.byId[tid]?.let { i to it } }
    val ids = tracks.map { it.second.id }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val profile by app.graph.social.mine.collectAsState()
    val isPublic = profile?.let { it.public && id in it.publicPlaylists } == true
    val picker = rememberImagePicker { uri -> app.graph.library.updatePlaylist(id) { it.copy(image = uri) } }
    CollectionPage(
        p.p.name, "Nocturne", null, plural(tracks.size, "song") + if (isPublic) " · On your public profile" else "", p.p.image ?: tracks.firstOrNull()?.second?.artUri,
        { s -> Box(Modifier.clickable { picker() }) { PlaylistArt(p.p.image, p.trackIds, s, RoundedCornerShape(10.dp)) } }, ids,
        menu = {
            MoreCircle { close ->
                MenuEntry("Rename", Icons.Rounded.Edit) { close(); renaming = true }
                MenuEntry("Change Cover", Icons.Rounded.Image) { close(); picker() }
                if (p.p.image != null) MenuEntry("Remove Cover", Icons.Rounded.HideImage) { close(); app.graph.library.updatePlaylist(id) { it.copy(image = null) } }
                MenuEntry(if (p.p.pinned) "Unpin" else "Pin", Icons.Rounded.PushPin) { close(); app.graph.library.updatePlaylist(id) { it.copy(pinned = !it.pinned) } }
                MenuEntry(if (editing) "Done Reordering" else "Reorder Songs", Icons.Rounded.Reorder) { close(); editing = !editing }
                MenuEntry("Play Last", Icons.AutoMirrored.Filled.QueueMusic) { close(); app.player.addToQueue(ids) }
                profile?.let { me ->
                    if (isPublic) MenuEntry("Make Private", Icons.Rounded.Lock) { close(); app.tell("${p.p.name} is private") { app.graph.social.setPlaylistPublic(id, false) } }
                    else MenuEntry("Make Public", Icons.Rounded.Public) { close(); if (me.public) app.publishPlaylist(p.p) else sharing = true }
                }
                MenuEntry("Delete from Library", Icons.Rounded.Delete, destructive = true) { close(); deleting = true }
            }
        },
        third = { CircleButton(Icons.Rounded.Edit, "Edit", { editing = !editing }, 48.dp, tint = if (editing) LocalAccent.current else N.text, background = N.elev2, iconSize = 22.dp) },
        description = p.p.description.takeIf { it.isNotBlank() },
    ) {
        if (tracks.isEmpty()) item { EmptyState(Icons.AutoMirrored.Filled.QueueMusic, "Add Music", "Long-press any song, or use its ··· menu, and choose Add to a Playlist.", "Search") { app.go("search") } }
        itemsIndexed(tracks, key = { _, it -> "${it.first}-${it.second.id}" }) { n, (i, t) ->
            if (editing) SongRow(t, {}, playlistId = id, index = i, trailing = {
                IconButton(enabled = n > 0, onClick = { app.graph.library.movePlaylistTrack(id, i, tracks[n - 1].first) }) { Icon(Icons.Rounded.KeyboardArrowUp, "Move up", tint = N.sub) }
                IconButton(enabled = n < tracks.size - 1, onClick = { app.graph.library.movePlaylistTrack(id, i, tracks[n + 1].first) }) { Icon(Icons.Rounded.KeyboardArrowDown, "Move down", tint = N.sub) }
            })
            else SongRow(t, { app.player.play(ids, n) }, playlistId = id, index = i)
        }
        if (tracks.isNotEmpty()) item {
            Footer(listOf("${plural(tracks.size, "song")}, ${totalLength(tracks.map { it.second })}"))
            val recs = tracks.flatMap { l.similarTracks(it.second, 4) }.distinctBy { it.id }.filter { it.id !in p.trackIds }.take(8)
            if (recs.isNotEmpty()) {
                SectionHeader("Suggested Songs")
                recs.forEachIndexed { i, t -> SongRow(t, { app.player.play(recs.map { it.id }, i) }, trailing = {
                    IconButton(onClick = { app.graph.library.addToPlaylist(id, listOf(t.id)) }) { Icon(Icons.Rounded.AddCircleOutline, "Add", tint = LocalAccent.current) }
                }) }
            }
        }
    }
    if (sharing) ConfirmDialog("Make this playlist public?", "This also turns on your public profile, so anyone can see your name, picture, bio and ${p.p.name}. Your likes and listening stay private unless you turn them on.", "Make Public", { sharing = false }) {
        sharing = false; app.publishPlaylist(p.p)
    }
    if (renaming) NameDialog("Rename Playlist", p.p.name, onDismiss = { renaming = false }) { n -> renaming = false; app.graph.library.updatePlaylist(id) { it.copy(name = n) } }
    if (deleting) ConfirmDialog("Delete Playlist?", "${p.p.name} will be removed from your library.", "Delete", { deleting = false }) {
        deleting = false; app.back(); app.graph.library.deletePlaylist(id)
    }
}

@Composable
fun FavoritesScreen() {
    val app = LocalApp.current
    val l = lib()
    val tracks = l.likes.mapNotNull { l.byId[it.trackId] }
    val ids = tracks.map { it.id }
    val profile by app.graph.social.mine.collectAsState()
    CollectionPage("Favorite Songs", "Nocturne", null, plural(tracks.size, "song") + (profile?.let { if (it.public && it.showLikes) " · On your public profile" else " · Only you can see this" } ?: ""), null, { s -> FavoritesArt(s, RoundedCornerShape(10.dp)) }, ids, menu = profile?.let { me -> {
        MoreCircle { close ->
            if (me.public && me.showLikes) MenuEntry("Hide from My Profile", Icons.Rounded.VisibilityOff) { close(); app.tell("Your favorite songs are private") { app.graph.social.saveProfile(showLikes = false) } }
            else MenuEntry("Show on My Profile", Icons.Rounded.Visibility) { close(); app.go("profile/edit/true") }
        }
    } },
        third = { CircleButton(Icons.Rounded.Sensors, "Station", {
            app.player.play((tracks + tracks.flatMap { l.similarTracks(it, 2) }).distinctBy { it.id }.shuffled().map { it.id })
        }, 48.dp, tint = N.text, background = N.elev2, iconSize = 22.dp) }) {
        if (tracks.isEmpty()) item { EmptyState(Icons.Outlined.StarOutline, "No Favorites Yet", "Tap the star on any song to add it here.") }
        itemsIndexed(tracks, key = { _, t -> t.id }) { i, t -> SongRow(t, { app.player.play(ids, i) }) }
        if (tracks.isNotEmpty()) item { Footer(listOf("${plural(tracks.size, "song")}, ${totalLength(tracks)}")) }
    }
}

// ================================================================ artist
@Composable
fun ArtistScreen(name: String) {
    val app = LocalApp.current
    val l = lib()
    val a = l.artist(name) ?: return Missing("This artist isn't in your library")
    val following = name in l.favArtists
    val albums = l.albums.filter { al -> al.tracks.any { name in l.artistsOf(it) } }.sortedByDescending { it.added }
    val state = rememberLazyListState()
    val collapsed by remember { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 380 } }
    val heroH = (LocalConfiguration.current.screenWidthDp * 1.05f).dp
    val numbers = publicStats(fresh = true)
    val page = numbers?.artists?.get(name)
    // most played by everyone first; your own plays while that isn't known
    val top = if (numbers != null) a.tracks.sortedByDescending { numbers.song(it)?.plays ?: 0 } else a.tracks
    val ids = top.map { it.id }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current + 16.dp)) {
            item {
                Box(Modifier.fillMaxWidth().height(heroH)) {
                    ArtBox(a.image ?: albums.firstOrNull()?.art, Modifier.matchParentSize(), RoundedCornerShape(0.dp), Icons.Rounded.Person)
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Black.copy(.25f), 0.25f to Color.Transparent, 0.6f to Color.Transparent, 1f to Color.Black)))
                    Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(a.name, style = T.largeTitle, textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false), maxLines = 2)
                            if (page?.verified == true) { Spacer(Modifier.width(8.dp)); Seal(24.dp) }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                            CircleButton(Icons.Rounded.Shuffle, "Shuffle", { app.player.play(ids, shuffle = true) }, 40.dp, Color.White, Color.White.copy(.18f), 20.dp)
                            CircleButton(Icons.Rounded.PlayArrow, "Play", { app.player.play(ids) }, 58.dp, Color.Black, Color.White, 36.dp)
                            CircleButton(if (following) Icons.Rounded.Star else Icons.Outlined.StarOutline, if (following) "Unfollow" else "Follow",
                                { app.graph.library.toggleFavArtist(name) }, 40.dp, if (following) LocalAccent.current else Color.White, Color.White.copy(.18f), 21.dp)
                        }
                    }
                }
            }
            page?.let { x ->
                item {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(many(x.listeners, "monthly listener"), style = T.headline)
                        Text("${many(x.plays, "total play")} · ${many(x.followers, "follower")}", style = T.footnote, color = N.sub, modifier = Modifier.padding(top = 2.dp))
                        ArtistTools(name)
                    }
                }
            }
            albums.firstOrNull()?.let { latest ->
                item {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(N.elev).clickable { app.album(latest.name) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Art(latest.art, 92.dp, shape = RoundedCornerShape(6.dp)); Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(dateOf(latest.added).uppercase(), style = T.caption.copy(fontWeight = FontWeight.SemiBold), color = N.sub)
                            Text(latest.name, style = T.headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(plural(latest.tracks.size, "song"), style = T.footnote, color = N.sub)
                        }
                        CircleButton(Icons.Rounded.PlayArrow, "Play ${latest.name}", { app.player.play(latest.tracks.map { it.id }) }, 34.dp, LocalAccent.current, N.elev2, 22.dp)
                    }
                }
            }
            (page?.bio ?: a.bio)?.let { bio ->
                item { SectionHeader("About", topPadding = 8.dp) }
                item { Text(bio, style = T.subhead, color = N.sub, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp)) }
            }
            item { SectionHeader("Top Songs", onClick = { app.go("top/${android.net.Uri.encode(name)}") }, topPadding = 8.dp) }
            item { SongGridShelf(top.take(12)) }
            item { Shelf("Albums", albums.filter { kind(it) != "Single" }) { al -> Tile(al.name, yearOf(al), al.art, { app.album(al.name) }) } }
            item { Shelf("Singles & EPs", albums.filter { kind(it) == "Single" }) { al -> Tile(al.name, yearOf(al), al.art, { app.album(al.name) }) } }
            item { Shelf("Appears On", l.albums.filter { al -> al.artist != name && al.tracks.any { name in l.artistsOf(it) } }) { al -> Tile(al.name, al.artist, al.art, { app.album(al.name) }) } }
            item { Shelf("Similar Artists", l.similarArtists(name).take(12)) { s -> Tile(s.name, null, s.image, { app.artist(s.name) }, size = 130.dp, round = true, icon = Icons.Rounded.Person) } }
            if (page != null) item { ArtistClaim(name, page) }
            item { Footer(listOf("${plural(a.tracks.size, "song")} · ${plural(a.tracks.sumOf { l.plays(it.id) }, "play")} by you")) }
        }
        AnimatedVisibility(collapsed, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxWidth().background(Color(0xF0101010)).statusBarsPadding().height(52.dp)) {
                Text(a.name, style = T.headline, maxLines = 1, modifier = Modifier.align(Alignment.Center))
                HorizontalDivider(Modifier.align(Alignment.BottomCenter), 0.5.dp, N.line)
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            CircleButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", { app.back() }, 34.dp, Color.White, Color.Black.copy(.3f), 16.dp)
        }
    }
}

// ================================================================ lists
@Composable
fun TopSongsScreen(artist: String?) {
    val app = LocalApp.current
    val l = lib()
    // an artist's top songs are everyone's; without an artist these are yours
    val numbers = if (artist != null) publicStats(fresh = true) else null
    val list = (if (artist != null) l.artist(artist)?.tracks.orEmpty() else l.tracks).sortedByDescending { (numbers?.song(it)?.plays ?: l.plays(it.id)) * 1000L + it.added / 86_400_000 }.take(100)
    LargeTitlePage(if (artist != null) "Top Songs" else "Top Songs", back = true) {
        if (artist != null) item { Text(artist, style = T.subhead, color = N.sub, modifier = Modifier.padding(start = 20.dp, bottom = 6.dp)) }
        itemsIndexed(list, key = { _, t -> t.id }) { i, t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    SongRowNumbered(t, i + 1, numbers?.song(t)?.plays) { app.player.play(list.map { it.id }, i) }
                }
            }
        }
    }
}

/** Artwork, then the chart number, then title and artist (chart layout). */
@Composable
internal fun SongRowNumbered(t: TrackEntity, n: Int, plays: Int? = null, onClick: () -> Unit) {
    val app = LocalApp.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(t.artUri, 48.dp, shape = RoundedCornerShape(5.dp)); Spacer(Modifier.width(14.dp))
        Text("$n", style = T.title3.copy(fontWeight = FontWeight.Normal), modifier = Modifier.width(34.dp))
        Column(Modifier.weight(1f)) {
            Row(Modifier.height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = T.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text((listOf(t.artist) + listOfNotNull(t.featuring)).joinToString(" & "), style = T.footnote.copy(fontSize = 14.sp), color = N.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (plays != null) Text(many(plays, "play"), style = T.footnote, color = N.sub, modifier = Modifier.padding(start = 8.dp))
                IconButton(onClick = { app.menuFor = TrackMenuRequest(t) }) { Icon(Icons.Rounded.MoreHoriz, "More", tint = N.text, modifier = Modifier.size(22.dp)) }
                Spacer(Modifier.width(6.dp))
            }
            HorizontalDivider(thickness = 0.5.dp, color = N.line)
        }
    }
}

@Composable
fun GenreScreen(name: String) {
    val app = LocalApp.current
    val l = lib()
    val tracks = l.tracks.filter { it.genre == name }
    LargeTitlePage(name, back = true) {
        item { PlayShufflePills({ app.player.play(tracks.map { it.id }) }, { app.player.play(tracks.map { it.id }, shuffle = true) }) }
        item { Shelf("Albums", l.albums.filter { a -> a.tracks.any { it.genre == name } }) { a -> Tile(a.name, a.artist, a.art, { app.album(a.name) }) } }
        item { SectionHeader("Songs") }
        itemsIndexed(tracks, key = { _, t -> t.id }) { i, t -> SongRow(t, { app.player.play(tracks.map { it.id }, i) }) }
    }
}

@Composable
fun RecentScreen() {
    val app = LocalApp.current
    val l = lib()
    var clearing by remember { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    val groups = l.history.mapNotNull { h -> l.byId[h.trackId]?.let { h to it } }.groupBy { Instant.ofEpochMilli(it.first.at).atZone(zone).toLocalDate() }
    LargeTitlePage("Recently Played", back = true, actions = { if (l.history.isNotEmpty()) TextButton(onClick = { clearing = true }) { Text("Clear", style = T.body, color = LocalAccent.current) } }) {
        if (groups.isEmpty()) item { EmptyState(Icons.Rounded.History, "Nothing Played Yet", "Songs you listen to will show up here.") }
        groups.forEach { (day, entries) ->
            item(key = "d$day") {
                Text(when (day) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEEE, MMMM d" else "MMMM d, yyyy")) },
                    style = T.title3, modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp))
            }
            val dayIds = entries.map { it.second.id }.distinct()
            items(entries, key = { "h" + it.first.rowId }) { (_, t) -> SongRow(t, { app.player.play(dayIds, dayIds.indexOf(t.id)) }) }
        }
    }
    if (clearing) ConfirmDialog("Clear Listening History?", "Recently Played, your play counts and your stats will be cleared. The public totals on songs and artists stay.", "Clear", { clearing = false }) { clearing = false; app.clearHistory() }
}

@Composable
fun Missing(text: String) {
    LargeTitlePage("", back = true) { item { EmptyState(Icons.Rounded.SearchOff, text, "It may have been removed or renamed.") } }
}
