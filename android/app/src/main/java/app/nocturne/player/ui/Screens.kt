package app.nocturne.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nocturne.player.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar

// ================================================================ Home
@Composable
fun HomeScreen() {
    val app = LocalApp.current
    val l = lib()
    val user by app.graph.account.user.collectAsState()
    val ui by app.player.ui.collectAsState()
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val greeting = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(greeting, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { app.go("recent") }) { Icon(Icons.Outlined.History, "Recently played") }
                IconButton(onClick = { app.go("settings") }) {
                    if (user != null) Box(Modifier.size(30.dp).background(MaterialTheme.colorScheme.primary, CircleShape), Alignment.Center) {
                        Text(user!!.username.take(1).uppercase(), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    } else Icon(Icons.Outlined.Settings, "Settings")
                }
            }
        }
        if (!l.loaded || l.tracks.isEmpty()) {
            item { if (l.loaded) EmptyState(Icons.Default.CloudOff, "No music yet", "Connect to the internet to load the Nocturne library, or add music from your phone in Settings.", "Settings") { app.go("settings") } else LoadingRow() }
            return@LazyColumn
        }
        // quick grid: liked + pinned/recent collections
        item {
            val tiles = ArrayList<Triple<String, @Composable () -> Unit, () -> Unit>>()
            tiles += Triple("Liked Songs", { LikedArt(56.dp) }, { app.go("liked") })
            l.playlists.take(3).forEach { p -> tiles += Triple(p.p.name, { PlaylistArt(p.p.image, p.trackIds, 56.dp) }, { app.playlist(p.p.id) }) }
            l.albumsByAdded().filter { a -> tiles.none { it.first == a.name } }.take(6 - tiles.size).forEach { a -> tiles += Triple(a.name, { Art(a.art, 56.dp, shape = RoundedCornerShape(0.dp)) }, { app.album(a.name) }) }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                tiles.chunked(2).forEach { row ->
                    Row { row.forEach { (name, art, go) ->
                        Row(Modifier.weight(1f).padding(4.dp).clip(RoundedCornerShape(6.dp)).background(N.elev).clickable(onClick = go), verticalAlignment = Alignment.CenterVertically) {
                            art(); Spacer(Modifier.width(10.dp))
                            Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }; if (row.size == 1) Spacer(Modifier.weight(1f)) }
                }
            }
        }
        // continue listening
        val last = l.history.firstOrNull()?.let { l.byId[it.trackId] }
        if (last != null && ui.currentId == null) item {
            SectionTitle("Continue listening")
            Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(N.elev).clickable { app.player.play(listOf(last.id) + l.similarTracks(last, 20).map { it.id }) }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Art(last.artUri, 64.dp); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Text(last.title, fontWeight = FontWeight.SemiBold, maxLines = 1); Text(last.artist, style = MaterialTheme.typography.bodyMedium) }
                FilledIconButton(onClick = { app.player.play(listOf(last.id) + l.similarTracks(last, 20).map { it.id }) }) { Icon(Icons.Default.PlayArrow, "Play") }
            }
        }
        val recentIds = l.history.map { it.trackId }.distinct()
        item { Shelf("Recently played", recentIds.mapNotNull { l.byId[it] }.take(15), "Show all", { app.go("recent") }) { t -> MediaCard(t.title, t.artist, t.artUri, { app.player.play(listOf(t.id)) }) } }
        item {
            val most = l.tracks.filter { l.plays(it.id) > 0 }.sortedByDescending { l.plays(it.id) }.take(15)
            Shelf("Your most played", most) { t -> MediaCard(t.title, plural(l.plays(t.id), "play"), t.artUri, { app.player.play(most.map { it.id }, most.indexOf(t)) }) }
        }
        item { Shelf("Recently added", l.albumsByAdded().take(12), "Albums", { app.go("albums") }) { a -> MediaCard(a.name, a.artist, a.art, { app.album(a.name) }) } }
        item { Shelf("Your playlists", l.playlists, "Show all", { app.go("playlists") }) { p -> MediaCard(p.p.name, plural(p.trackIds.size, "song"), null, { app.playlist(p.p.id) }, artSlot = { PlaylistArt(p.p.image, p.trackIds, 136.dp) }) } }
        item { Shelf("Artists", l.artists.filter { it.mainCount > 0 }.take(12), "Show all", { app.go("artists") }) { a -> MediaCard(a.name, "Artist", a.image, { app.artist(a.name) }, round = true, icon = Icons.Default.Person) } }
        if (l.likes.isNotEmpty()) item {
            val favs = l.likes.mapNotNull { l.byId[it.trackId] }.take(15)
            Shelf("From your Liked Songs", favs, "Open", { app.go("liked") }) { t -> MediaCard(t.title, t.artist, t.artUri, { app.player.play(favs.map { it.id }, favs.indexOf(t)) }) }
        }
    }
}

@Composable
fun LoadingRow() = Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { CircularProgressIndicator(color = MaterialTheme.colorScheme.primary) }

// ================================================================ Discover
@Composable
fun DiscoverScreen() {
    val app = LocalApp.current
    val l = lib()
    val seed = remember { (System.currentTimeMillis() / 86_400_000).toInt() } // changes daily
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { PageTitle("Discover") }
        if (l.tracks.isEmpty()) { item { EmptyState(Icons.Outlined.Explore, "Nothing to discover yet", "Your library is empty.") }; return@LazyColumn }
        val unplayed = l.tracks.filter { l.plays(it.id) == 0 }.shuffled(java.util.Random(seed.toLong())).take(15)
        item { Shelf("Haven't heard yet", unplayed) { t -> MediaCard(t.title, t.artist, t.artUri, { app.player.play(unplayed.map { it.id }, unplayed.indexOf(t)) }) } }
        val mix = l.tracks.shuffled(java.util.Random(seed + 1L)).take(30)
        item {
            SectionTitle("Daily mix")
            Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary.copy(alpha = .8f), Color(0xFF2A1040)))).clickable { app.player.play(mix.map { it.id }) }.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Today's mix", style = MaterialTheme.typography.titleLarge)
                    Text(mix.take(4).map { it.artist }.distinct().joinToString(", ") + " and more", color = Color.White.copy(.8f), maxLines = 2, fontSize = 13.sp)
                }
                Icon(Icons.Default.PlayCircle, "Play", modifier = Modifier.size(48.dp))
            }
        }
        val favArtists = l.favArtists.mapNotNull { l.artist(it) }
        val basis = (favArtists + l.artists.sortedByDescending { a -> a.tracks.sumOf { l.plays(it.id) } }).distinct().take(3)
        basis.forEach { a ->
            val sim = l.similarArtists(a.name).take(10)
            if (sim.isNotEmpty()) item { Shelf("Because you like ${a.name}", sim) { s -> MediaCard(s.name, "Artist", s.image, { app.artist(s.name) }, round = true, icon = Icons.Default.Person) } }
        }
        if (l.genres.isNotEmpty()) item {
            SectionTitle("Browse by genre")
            val colors = listOf(0xFFE13300, 0xFF1E3264, 0xFF8D67AB, 0xFF148A08, 0xFFBA5D07, 0xFF503750, 0xFF0D73EC, 0xFFDC148C)
            Column(Modifier.padding(horizontal = 12.dp)) {
                l.genres.take(12).chunked(2).forEachIndexed { r, row ->
                    Row { row.forEachIndexed { i, g ->
                        Box(Modifier.weight(1f).padding(4.dp).height(84.dp).clip(RoundedCornerShape(8.dp)).background(Color(colors[(r * 2 + i) % colors.size])).clickable { app.genre(g) }.padding(12.dp)) {
                            Text(g, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        }
                    }; if (row.size == 1) Spacer(Modifier.weight(1f)) }
                }
            }
        }
        item { Shelf("Albums to revisit", l.albums.filter { a -> a.tracks.sumOf { l.plays(it.id) } == 0 }.shuffled(java.util.Random(seed + 2L)).take(10)) { a -> MediaCard(a.name, a.artist, a.art, { app.album(a.name) }) } }
    }
}

@Composable
fun PageTitle(text: String, back: Boolean = false) {
    val app = LocalApp.current
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = if (back) 4.dp else 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back) IconButton(onClick = { app.nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Text(text, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ================================================================ Search
@Composable
fun SearchScreen() {
    val app = LocalApp.current
    val l = lib()
    var q by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    val recentJson by app.graph.prefs.flow(Prefs.K.searches, "[]").collectAsState("[]")
    val recent = remember(recentJson) { runCatching { JSONArray(recentJson).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList()) }
    val focus = remember { FocusRequester() }
    fun remember(term: String) = app.scope.launch {
        if (term.isBlank()) return@launch
        app.graph.prefs.set(Prefs.K.searches, JSONArray((listOf(term) + recent.filter { !it.equals(term, true) }).take(10)).toString())
    }
    val needle = q.trim().lowercase()
    val songs = remember(needle, l) { if (needle.isEmpty()) emptyList() else l.tracks.filter { t -> listOfNotNull(t.title, t.artist, t.featuring, t.album, t.genre).any { needle in it.lowercase() } }.sortedByDescending { score(it.title, needle) + l.plays(it.id) / 50.0 } }
    val artists = remember(needle, l) { if (needle.isEmpty()) emptyList() else l.artists.filter { needle in it.name.lowercase() }.sortedByDescending { score(it.name, needle) } }
    val albums = remember(needle, l) { if (needle.isEmpty()) emptyList() else l.albums.filter { needle in it.name.lowercase() || needle in it.artist.lowercase() }.sortedByDescending { score(it.name, needle) } }
    val playlists = remember(needle, l) { if (needle.isEmpty()) emptyList() else l.playlists.filter { needle in it.p.name.lowercase() } }

    Column(Modifier.fillMaxSize()) {
        PageTitle("Search")
        OutlinedTextField(
            q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
            placeholder = { Text("What do you want to listen to?") }, singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Default.Close, "Clear") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { remember(q.trim()) }),
            shape = RoundedCornerShape(8.dp), colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = N.elev, unfocusedContainerColor = N.elev, unfocusedBorderColor = Color.Transparent),
        )
        if (needle.isNotEmpty()) Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            listOf("All", "Songs", "Artists", "Albums", "Playlists").forEach { f ->
                FilterChip(filter == f, { filter = f }, { Text(f) }, Modifier.padding(horizontal = 4.dp), shape = RoundedCornerShape(50))
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (needle.isEmpty()) {
                if (recent.isNotEmpty()) {
                    item { SectionTitle("Recent searches", "Clear") { app.scope.launch { app.graph.prefs.set(Prefs.K.searches, "[]") } } }
                    items(recent) { r -> ListRow(r, null, { q = r }, { Icon(Icons.Outlined.History, null, tint = N.sub) }) }
                }
                item { SectionTitle("Browse all") }
                item {
                    val tiles = listOf("Albums" to "albums", "Artists" to "artists", "Playlists" to "playlists", "Liked Songs" to "liked", "Recently played" to "recent", "Discover" to "discover") +
                        l.genres.take(6).map { it to "genre/${android.net.Uri.encode(it)}" }
                    val colors = listOf(0xFF8D67AB, 0xFF1E3264, 0xFFE8115B, 0xFF148A08, 0xFFBA5D07, 0xFF503750, 0xFF0D73EC, 0xFFDC148C, 0xFFE13300, 0xFF27856A, 0xFF8C1932, 0xFF477D95)
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        tiles.chunked(2).forEachIndexed { r, row ->
                            Row { row.forEachIndexed { i, (name, route) ->
                                Box(Modifier.weight(1f).padding(4.dp).height(84.dp).clip(RoundedCornerShape(8.dp)).background(Color(colors[(r * 2 + i) % colors.size])).clickable { app.go(route) }.padding(12.dp)) {
                                    Text(name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                }
                            }; if (row.size == 1) Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            } else if (songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty()) {
                item { EmptyState(Icons.Default.SearchOff, "No results for \"${q.trim()}\"", "Check the spelling, or search for something else.") }
            } else {
                val all = filter == "All"
                if ((all || filter == "Artists") && artists.isNotEmpty()) {
                    if (all) item { SectionTitle("Artists") }
                    items(if (all) artists.take(3) else artists) { a -> ListRow(a.name, "Artist", { remember(q.trim()); app.artist(a.name) }, { Art(a.image, 48.dp, shape = CircleShape, icon = Icons.Default.Person) }) }
                }
                if ((all || filter == "Songs") && songs.isNotEmpty()) {
                    if (all) item { SectionTitle("Songs") }
                    val shown = if (all) songs.take(8) else songs
                    items(shown, key = { "s" + it.id }) { t -> TrackRow(t, { remember(q.trim()); app.player.play(shown.map { it.id }, shown.indexOf(t)) }) }
                }
                if ((all || filter == "Albums") && albums.isNotEmpty()) {
                    if (all) item { SectionTitle("Albums") }
                    items(if (all) albums.take(4) else albums) { a -> ListRow(a.name, (if (a.single) "Single" else "Album") + " • " + a.artist, { remember(q.trim()); app.album(a.name) }, { Art(a.art, 48.dp) }) }
                }
                if ((all || filter == "Playlists") && playlists.isNotEmpty()) {
                    if (all) item { SectionTitle("Playlists") }
                    items(playlists) { p -> ListRow(p.p.name, plural(p.trackIds.size, "song"), { app.playlist(p.p.id) }, { PlaylistArt(p.p.image, p.trackIds, 48.dp) }) }
                }
            }
        }
    }
}

private fun score(s: String, n: String): Double { val l = s.lowercase(); return when { l == n -> 3.0; l.startsWith(n) -> 2.0; l.split(' ').any { it.startsWith(n) } -> 1.5; else -> 1.0 } }

// ================================================================ Library
@Composable
fun LibraryScreen() {
    val app = LocalApp.current
    val l = lib()
    var tab by rememberSaveable { mutableStateOf("Playlists") }
    var sort by rememberSaveable { mutableStateOf("Recent") }
    var creating by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Your Library", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { creating = true }) { Icon(Icons.Default.Add, "New playlist") }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            listOf("Playlists", "Albums", "Artists", "Songs").forEach { f -> FilterChip(tab == f, { tab = f }, { Text(f) }, Modifier.padding(horizontal = 4.dp), shape = RoundedCornerShape(50)) }
        }
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            var open by remember { mutableStateOf(false) }
            TextButton(onClick = { open = true }) { Icon(Icons.Default.SwapVert, null, tint = N.sub, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(sort, color = N.sub) }
            DropdownMenu(open, { open = false }, containerColor = N.elev2) {
                listOf("Recent", "Alphabetical", "Most played").forEach { s -> DropdownMenuItem({ Text(s) }, { sort = s; open = false }) }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            when (tab) {
                "Playlists" -> {
                    item { ListRow("Liked Songs", "Playlist • ${plural(l.likes.size, "song")}", { app.go("liked") }, { LikedArt(56.dp) }) }
                    val ps = when (sort) { "Alphabetical" -> l.playlists.sortedBy { it.p.name.lowercase() }; "Most played" -> l.playlists.sortedByDescending { p -> p.trackIds.sumOf { l.plays(it) } }; else -> l.playlists }
                    items(ps, key = { it.p.id }) { p -> ListRow(p.p.name, (if (p.p.pinned) "📌 " else "") + "Playlist • ${plural(p.trackIds.size, "song")}", { app.playlist(p.p.id) }, { PlaylistArt(p.p.image, p.trackIds, 56.dp) }) }
                    if (l.playlists.isEmpty()) item { EmptyState(Icons.AutoMirrored.Filled.QueueMusic, "Create your first playlist", "It's easy, we'll help you.", "Create playlist") { creating = true } }
                }
                "Albums" -> {
                    val list = when (sort) { "Alphabetical" -> l.albums; "Most played" -> l.albums.sortedByDescending { a -> a.tracks.sumOf { l.plays(it.id) } }; else -> l.albumsByAdded() }
                    items(list, key = { "a" + it.name }) { a -> ListRow(a.name, (if (a.single) "Single" else "Album") + " • " + a.artist, { app.album(a.name) }, { Art(a.art, 56.dp) }) }
                }
                "Artists" -> {
                    val list = when (sort) { "Alphabetical" -> l.artists.sortedBy { it.name.lowercase() }; "Most played" -> l.artists.sortedByDescending { a -> a.tracks.sumOf { l.plays(it.id) } }; else -> l.artists }
                    items(list, key = { "r" + it.name }) { a -> ListRow(a.name, "Artist" + if (a.name in l.favArtists) " • Following" else "", { app.artist(a.name) }, { Art(a.image, 56.dp, shape = CircleShape, icon = Icons.Default.Person) }) }
                }
                else -> {
                    val list = when (sort) { "Alphabetical" -> l.tracks.sortedBy { it.title.lowercase() }; "Most played" -> l.tracks.sortedByDescending { l.plays(it.id) }; else -> l.tracks.sortedByDescending { it.added } }
                    item { PlayButtons({ app.player.play(list.map { it.id }) }, { app.player.play(list.map { it.id }, shuffle = true) }) { Text(plural(list.size, "song"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 4.dp)) } }
                    items(list, key = { "t" + it.id }) { t -> TrackRow(t, { app.player.play(list.map { it.id }, list.indexOf(t)) }) }
                }
            }
        }
    }
    if (creating) NameDialog("New playlist", "My Playlist #${l.playlists.size + 1}", "Create", onDismiss = { creating = false }) { name ->
        creating = false; app.scope.launch { app.playlist(app.graph.library.createPlaylist(name)) }
    }
}

// ================================================================ Grids (Albums / Artists / Playlists pages)
@Composable
fun GridPage(kind: String) {
    val app = LocalApp.current
    val l = lib()
    Column(Modifier.fillMaxSize()) {
        PageTitle(kind.replaceFirstChar { it.uppercase() }, back = true)
        LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(10.dp, 4.dp, 10.dp, 24.dp)) {
            when (kind) {
                "albums" -> items(l.albumsByAdded()) { a -> MediaCard(a.name, (if (a.single) "Single" else "Album") + " • " + a.artist, a.art, { app.album(a.name) }, width = 170.dp) }
                "artists" -> items(l.artists) { a -> MediaCard(a.name, "Artist", a.image, { app.artist(a.name) }, round = true, width = 170.dp, icon = Icons.Default.Person) }
                else -> items(l.playlists) { p -> MediaCard(p.p.name, plural(p.trackIds.size, "song"), null, { app.playlist(p.p.id) }, width = 170.dp, artSlot = { PlaylistArt(p.p.image, p.trackIds, 158.dp) }) }
            }
        }
    }
}

// ================================================================ Collection header (album / playlist / liked / artist)
@Composable
fun CollectionHeader(title: String, kicker: String, sub: String, art: @Composable () -> Unit) {
    val app = LocalApp.current
    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.primary.copy(alpha = .35f), Color.Transparent)))) {
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            IconButton(onClick = { app.nav.popBackStack() }, modifier = Modifier.padding(4.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Box(Modifier.fillMaxWidth(), Alignment.Center) { art() }
            Spacer(Modifier.height(16.dp))
            Text(kicker.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = N.sub, modifier = Modifier.padding(horizontal = 16.dp))
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 16.dp))
            Text(sub, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
    }
}

@Composable
fun AlbumScreen(name: String) {
    val app = LocalApp.current
    val l = lib()
    val a = l.album(name) ?: return Missing("This album isn't in your library")
    val ids = a.tracks.map { it.id }
    val allLiked = ids.all { l.isLiked(it) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            CollectionHeader(a.name, if (a.single) "Single" else "Album", listOfNotNull(a.artist, a.tracks.firstNotNullOfOrNull { it.year }, plural(a.tracks.size, "song"), totalLength(a.tracks)).joinToString(" • ")) { Art(a.art, 230.dp) }
            PlayButtons({ app.player.play(ids) }, { app.player.play(ids, shuffle = true) }) {
                IconButton(onClick = { ids.filter { allLiked || !l.isLiked(it) }.forEach { app.graph.library.toggleLike(it) }; app.toast(if (allLiked) "Removed from Liked Songs" else "Added to Liked Songs") }) {
                    Icon(if (allLiked) Icons.Default.CheckCircle else Icons.Outlined.AddCircleOutline, "Save", tint = if (allLiked) MaterialTheme.colorScheme.primary else N.sub)
                }
                IconButton(onClick = { app.addToPlaylist = ids }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to playlist", tint = N.sub) }
                TextButton(onClick = { app.artist(a.artist) }) { Text(a.artist, color = N.text) }
            }
        }
        itemsIndexed(a.tracks, key = { _, t -> t.id }) { i, t -> TrackRow(t, { app.player.play(ids, i) }, number = t.trackNo ?: (i + 1), showArt = false) }
        item {
            val more = l.albums.filter { it.artist == a.artist && it.name != a.name }
            Shelf("More by ${a.artist}", more) { o -> MediaCard(o.name, o.tracks.firstNotNullOfOrNull { it.year } ?: "", o.art, { app.album(o.name) }) }
        }
    }
}

@Composable
fun ArtistScreen(name: String) {
    val app = LocalApp.current
    val l = lib()
    val a = l.artist(name) ?: return Missing("This artist isn't in your library")
    val following = name in l.favArtists
    val popular = a.tracks.take(10)
    val albums = l.albums.filter { al -> al.tracks.any { name in l.artistsOf(it) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            CollectionHeader(a.name, "Artist", "${plural(a.tracks.size, "song")} • ${plural(a.tracks.sumOf { l.plays(it.id) }, "play")}") { Art(a.image, 200.dp, shape = CircleShape, icon = Icons.Default.Person) }
            PlayButtons({ app.player.play(a.tracks.map { it.id }) }, { app.player.play(a.tracks.map { it.id }, shuffle = true) }) {
                OutlinedButton(onClick = { app.graph.library.toggleFavArtist(name) }, shape = RoundedCornerShape(50)) { Text(if (following) "Following" else "Follow") }
            }
            SectionTitle("Popular")
        }
        itemsIndexed(popular, key = { _, t -> t.id }) { i, t -> TrackRow(t, { app.player.play(a.tracks.map { it.id }, i) }, number = i + 1, subtitle = if (l.plays(t.id) > 0) plural(l.plays(t.id), "play") else t.album) }
        item { Shelf("Discography", albums) { al -> MediaCard(al.name, (if (al.single) "Single" else "Album") + (al.tracks.firstNotNullOfOrNull { it.year }?.let { " • $it" } ?: ""), al.art, { app.album(al.name) }) } }
        item { Shelf("Fans also like", l.similarArtists(name).take(10)) { s -> MediaCard(s.name, "Artist", s.image, { app.artist(s.name) }, round = true, icon = Icons.Default.Person) } }
    }
}

@Composable
fun PlaylistScreen(id: String) {
    val app = LocalApp.current
    val l = lib()
    val p = l.playlist(id) ?: return Missing("This playlist was deleted")
    val tracks = p.trackIds.mapIndexedNotNull { i, tid -> l.byId[tid]?.let { i to it } }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val picker = rememberImagePicker { uri -> app.graph.library.updatePlaylist(id) { it.copy(image = uri) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            CollectionHeader(p.p.name, "Playlist", listOf(plural(tracks.size, "song"), totalLength(tracks.map { it.second })).joinToString(" • ") + (p.p.description.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: "")) {
                Box(Modifier.clickable { picker() }) { PlaylistArt(p.p.image, p.trackIds, 210.dp) }
            }
            PlayButtons({ app.player.play(tracks.map { it.second.id }) }, { app.player.play(tracks.map { it.second.id }, shuffle = true) }) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More", tint = N.sub) }
                    DropdownMenu(menu, { menu = false }, containerColor = N.elev2) {
                        DropdownMenuItem({ Text("Rename") }, { menu = false; renaming = true }, leadingIcon = { Icon(Icons.Default.Edit, null) })
                        DropdownMenuItem({ Text("Change cover") }, { menu = false; picker() }, leadingIcon = { Icon(Icons.Default.Image, null) })
                        if (p.p.image != null) DropdownMenuItem({ Text("Remove cover") }, { menu = false; app.graph.library.updatePlaylist(id) { it.copy(image = null) } }, leadingIcon = { Icon(Icons.Default.HideImage, null) })
                        DropdownMenuItem({ Text(if (p.p.pinned) "Unpin" else "Pin to top") }, { menu = false; app.graph.library.updatePlaylist(id) { it.copy(pinned = !it.pinned) } }, leadingIcon = { Icon(Icons.Default.PushPin, null) })
                        DropdownMenuItem({ Text(if (editing) "Done reordering" else "Reorder songs") }, { menu = false; editing = !editing }, leadingIcon = { Icon(Icons.Default.Reorder, null) })
                        DropdownMenuItem({ Text("Add to queue") }, { menu = false; app.player.addToQueue(tracks.map { it.second.id }) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) })
                        DropdownMenuItem({ Text("Delete playlist", color = Color(0xFFFF6B6B)) }, { menu = false; deleting = true }, leadingIcon = { Icon(Icons.Default.Delete, null, tint = Color(0xFFFF6B6B)) })
                    }
                }
            }
        }
        if (tracks.isEmpty()) item { EmptyState(Icons.AutoMirrored.Filled.QueueMusic, "Let's find something for your playlist", "Long-press any song, or use its ⋮ menu, and choose Add to playlist.", "Search") { app.go("search") } }
        itemsIndexed(tracks, key = { _, it -> "${it.first}-${it.second.id}" }) { n, (i, t) ->
            if (editing) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { TrackRow(t, {}, showArt = true) }
                IconButton(enabled = n > 0, onClick = { app.graph.library.movePlaylistTrack(id, i, tracks[n - 1].first) }) { Icon(Icons.Default.KeyboardArrowUp, "Up") }
                IconButton(enabled = n < tracks.size - 1, onClick = { app.graph.library.movePlaylistTrack(id, i, tracks[n + 1].first) }) { Icon(Icons.Default.KeyboardArrowDown, "Down") }
            } else TrackRow(t, { app.player.play(tracks.map { it.second.id }, n) }, playlistId = id, index = i)
        }
        if (tracks.isNotEmpty()) item {
            val recs = tracks.flatMap { l.similarTracks(it.second, 4) }.distinctBy { it.id }.filter { it.id !in p.trackIds }.take(8)
            if (recs.isNotEmpty()) {
                SectionTitle("Recommended")
                recs.forEach { t -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TrackRow(t, { app.player.play(recs.map { it.id }, recs.indexOf(t)) }) }
                    TextButton(onClick = { app.graph.library.addToPlaylist(id, listOf(t.id)) }) { Text("Add") }
                } }
            }
        }
    }
    if (renaming) NameDialog("Edit details", p.p.name, onDismiss = { renaming = false }) { n -> renaming = false; app.graph.library.updatePlaylist(id) { it.copy(name = n) } }
    if (deleting) ConfirmDialog("Delete playlist?", "This will delete ${p.p.name} from your library.", "Delete", { deleting = false }) {
        deleting = false; app.nav.popBackStack(); app.graph.library.deletePlaylist(id)
    }
}

@Composable
fun LikedScreen() {
    val app = LocalApp.current
    val l = lib()
    val tracks = l.likes.mapNotNull { l.byId[it.trackId] }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            CollectionHeader("Liked Songs", "Playlist", plural(tracks.size, "song")) { LikedArt(210.dp) }
            PlayButtons({ app.player.play(tracks.map { it.id }) }, { app.player.play(tracks.map { it.id }, shuffle = true) })
        }
        if (tracks.isEmpty()) item { EmptyState(Icons.Outlined.FavoriteBorder, "Songs you like will appear here", "Save songs by tapping the heart icon.") }
        itemsIndexed(tracks, key = { _, t -> t.id }) { i, t -> TrackRow(t, { app.player.play(tracks.map { it.id }, i) }) }
    }
}

@Composable
fun GenreScreen(name: String) {
    val app = LocalApp.current
    val l = lib()
    val tracks = l.tracks.filter { it.genre == name }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            PageTitle(name, back = true)
            PlayButtons({ app.player.play(tracks.map { it.id }) }, { app.player.play(tracks.map { it.id }, shuffle = true) }) { Text(plural(tracks.size, "song"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 4.dp)) }
        }
        itemsIndexed(tracks, key = { _, t -> t.id }) { i, t -> TrackRow(t, { app.player.play(tracks.map { it.id }, i) }) }
    }
}

@Composable
fun RecentScreen() {
    val app = LocalApp.current
    val l = lib()
    var clearing by remember { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    val groups = l.history.mapNotNull { h -> l.byId[h.trackId]?.let { h to it } }.groupBy { java.time.Instant.ofEpochMilli(it.first.at).atZone(zone).toLocalDate() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PageTitle("Recently played", back = true) }
                if (l.history.isNotEmpty()) TextButton(onClick = { clearing = true }, modifier = Modifier.statusBarsPadding()) { Text("Clear", color = N.sub) }
            }
        }
        if (groups.isEmpty()) item { EmptyState(Icons.Outlined.History, "Nothing played yet", "Songs you listen to will show up here.") }
        groups.forEach { (day, entries) ->
            item(key = "d$day") {
                Text(when (day) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEEE, MMM d" else "MMM d, yyyy")) },
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 4.dp))
            }
            items(entries, key = { "h" + it.first.rowId }) { (_, t) -> TrackRow(t, { app.player.play(entries.map { it.second.id }.distinct(), entries.map { it.second.id }.distinct().indexOf(t.id)) }) }
        }
    }
    if (clearing) ConfirmDialog("Clear listening history?", "This clears Recently played and your play counts.", "Clear", { clearing = false }) { clearing = false; app.graph.library.clearHistory() }
}

@Composable
fun Missing(text: String) {
    Column(Modifier.fillMaxSize()) { PageTitle("", back = true); EmptyState(Icons.Default.SearchOff, text, "It may have been removed or renamed.") }
}
