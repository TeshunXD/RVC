package app.nocturne.player.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nocturne.player.BuildConfig
import app.nocturne.player.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Profiles, everyone's play counts and your own listening stats. The numbers come from the server
// (data/Social.kt); when one isn't known it isn't shown.

/** "1,204 plays" */
fun many(n: Int, w: String) = "%,d %s%s".format(n, w, if (n == 1) "" else "s")
fun countsText(x: SongNumbers) = "${many(x.plays, "play")} · ${many(x.likes, "like")}"

/** Everyone's counts, or null when they were never loaded. [fresh] asks for new ones when the page opens. */
@Composable
fun publicStats(fresh: Boolean = false): PublicStats? {
    val s = LocalApp.current.graph.social
    if (fresh) LaunchedEffect(Unit) { s.refreshStats(60_000) }
    return s.stats.collectAsState().value
}

@Composable
fun myPicture(): String? { val s = LocalApp.current.graph.social; return s.pictureUrl(s.mine.collectAsState().value?.person?.picture) }

fun AppState.user(name: String) = go("user/${Uri.encode(name)}")
/** Do something on the server and say how it went. */
fun AppState.tell(done: String, block: suspend () -> Unit) = scope.launch {
    try { block(); toast(done) } catch (e: Account.ApiException) { toast(e.message ?: "Something went wrong") }
}
fun AppState.publishPlaylist(p: PlaylistEntity) = tell("${p.name} is on your public profile") {
    graph.account.saveNow() // the server copies it from your saved library
    if (graph.social.mine.value?.public != true) graph.social.saveProfile(public = true)
    graph.social.setPlaylistPublic(p.id, true)
}
fun AppState.clearHistory() {
    graph.library.clearHistory()
    if (graph.account.user.value != null) scope.launch {
        try { graph.social.clearPlays() } catch (e: Account.ApiException) { toast("Cleared on this phone. Your stats weren't: ${e.message}") }
    }
}

internal class Loaded(val data: JSONObject?, val error: String?, val again: () -> Unit)

/** A page from the server: shows what's known, loads the rest, and loads again after you change something. */
@Composable
internal fun rememberPage(path: String?): Loaded {
    val s = LocalApp.current.graph.social
    val rev by s.revision.collectAsState()
    var tries by remember { mutableIntStateOf(0) }
    var data by remember(path) { mutableStateOf(path?.let { s.cached(it) }) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    LaunchedEffect(path, rev, tries) {
        if (path == null) return@LaunchedEffect
        try { data = s.page(path); error = null } catch (e: Account.ApiException) { error = e.message; if (e.code == 404 || e.code == 403) data = null }
    }
    return Loaded(data, error) { error = null; tries++ }
}

/** Public profiles whose name matches; a moment after you stop typing. */
@Composable
fun rememberPeople(q: String): List<Person> {
    val s = LocalApp.current.graph.social
    val r by produceState(emptyList<Person>(), q) {
        if (q.length < 2) { value = emptyList(); return@produceState }
        delay(350)
        value = runCatching { Person.list(s.page("people?q=" + Uri.encode(q.lowercase()), 300_000).optJSONArray("people")) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; emptyList() }
    }
    return r
}

@Composable
fun Face(p: Person, size: Dp) {
    val pic = LocalApp.current.graph.social.pictureUrl(p.picture)
    if (pic != null) Art(pic, size, shape = CircleShape, icon = Icons.Rounded.Person)
    else Box(Modifier.size(size).clip(CircleShape).background(N.elev3), Alignment.Center) { Text(p.name.take(1).uppercase(), fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = (size.value * .42f).sp, color = N.text) }
}

@Composable
internal fun Pill(label: String, filled: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(50)).background(if (filled) Color.White else Color.Transparent)
        .then(if (filled) Modifier else Modifier.border(1.dp, Color.White.copy(.3f), RoundedCornerShape(50))).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp, vertical = 9.dp),
    Alignment.Center,
) { Text(label, style = T.subhead.copy(fontWeight = FontWeight.SemiBold), color = if (filled) Color.Black else N.text, maxLines = 1) }

@Composable
internal fun Chips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, l) ->
            val on = v == selected
            Box(Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(50)).background(if (on) Color.White else N.elev2).clickable { onSelect(v) }.padding(horizontal = 16.dp, vertical = 8.dp), Alignment.Center) {
                Text(l, style = T.subhead.copy(fontWeight = FontWeight.Medium), color = if (on) Color.Black else N.text)
            }
        }
    }

@Composable
internal fun Notes(vararg lines: String?) = lines.filterNotNull().filter { it.isNotBlank() }.joinToString(" ").takeIf { it.isNotEmpty() }
    ?.let { Text(it, style = T.footnote, color = N.sub, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) } ?: Unit

/** Big number, small label, two to a row. */
@Composable
internal fun Tiles(tiles: List<Pair<Int, String>>) = Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    tiles.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { (v, label) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(N.elev).padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text("%,d".format(v), style = T.title2); Text(label, style = T.footnote, color = N.sub)
                }
            }
        }
    }
}

internal fun songsOf(l: LibraryState, rows: List<Pair<String, Int>>) = rows.mapNotNull { (id, n) -> l.byId[id]?.let { it to n } }

internal fun LazyListScope.countedSongs(app: AppState, key: String, rows: List<Pair<TrackEntity, Int>>) {
    val ids = rows.map { it.first.id }
    itemsIndexed(rows, key = { _, r -> key + r.first.id }) { i, (t, n) -> SongRowNumbered(t, i + 1, n) { app.player.play(ids, i) } }
}

private fun LazyListScope.topShelves(app: AppState, l: LibraryState, r: JSONObject) {
    val songs = songsOf(l, r.optJSONArray("songs").counts())
    if (songs.isNotEmpty()) { item { SectionHeader("Top Songs") }; countedSongs(app, "s", songs) }
    item { Shelf("Top Artists", r.optJSONArray("artists").counts().mapNotNull { (n, c) -> l.artist(n)?.let { it to c } }) { (a, c) -> Tile(a.name, many(c, "play"), a.image, { app.artist(a.name) }, size = 130.dp, round = true, icon = Icons.Rounded.Person) } }
    item { Shelf("Top Albums", r.optJSONArray("albums").counts().mapNotNull { (n, c) -> l.album(n)?.let { it to c } }) { (a, c) -> Tile(a.name, many(c, "play"), a.art, { app.album(a.name) }) } }
}

internal fun LazyListScope.waiting(p: Loaded, title: String) = item { if (p.error == null) LoadingRow() else EmptyState(Icons.Rounded.CloudOff, title, p.error, "Try Again", p.again) }

// ================================================================ chart
/** Home: what everyone plays most. Not there until somebody played something. */
@Composable
fun ChartShelf() {
    val app = LocalApp.current
    val l = lib()
    val s = publicStats() ?: return
    val songs = songsOf(l, s.chart).map { it.first }
    if (songs.isEmpty()) return
    ReasonHeader("Top Songs on Nocturne", "Most played by everyone in the last ${s.days} days", onDismiss = null, onClick = { app.go("chart") })
    SongGridShelf(songs.take(16))
}

@Composable
fun ChartScreen() {
    val app = LocalApp.current
    val l = lib()
    val s = publicStats(fresh = true)
    val rows = songsOf(l, s?.chart.orEmpty())
    LargeTitlePage("Top Songs", back = true) {
        item { Text("What everyone on Nocturne played most in the last ${s?.days ?: 28} days", style = T.subhead, color = N.sub, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp)) }
        if (rows.isEmpty()) item { EmptyState(Icons.Rounded.BarChart, "No Plays Yet", if (s != null) "Songs show up here once people signed in to an account have played them." else "The chart needs an internet connection.") }
        else item { PlayShufflePills({ app.player.play(rows.map { it.first.id }) }, { app.player.play(rows.map { it.first.id }, shuffle = true) }) }
        countedSongs(app, "c", rows)
    }
}

// ================================================================ profiles
@Composable
fun UserScreen(name: String) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val l = lib()
    val social = app.graph.social
    val user by app.graph.account.user.collectAsState()
    val mine by social.mine.collectAsState()
    val page = rememberPage("u/" + name.lowercase())
    val p = page.data
    var busy by remember { mutableStateOf(false) }
    if (p == null) return LargeTitlePage("Profile", back = true) { waiting(page, "Can't Show This Profile") }
    val who = Person.parse(p)
    val you = p.optBoolean("you"); val public = p.optBoolean("public"); val followed = p.optBoolean("followed")
    val lists = p.optJSONArray("playlists").objects()
    val likes = p.optJSONArray("likes").strings().mapNotNull { l.byId[it] }
    val activity = p.optJSONObject("activity")
    val month = activity?.optJSONObject("month")?.takeIf { it.optInt("plays") > 0 }
    val act = month ?: activity?.optJSONObject("all")
    val songs = songsOf(l, act?.optJSONArray("songs").counts()).take(5)
    LargeTitlePage(who.name, back = true, largeTitle = false, actions = {
        if (public) CircleButton(Icons.Rounded.Share, "Share this profile", {
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${BuildConfig.SITE}/player/#/u/${who.username}"), null))
        }, 34.dp)
    }) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Face(who, 136.dp)
                Spacer(Modifier.height(14.dp))
                Text(who.name, style = T.largeTitle, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("@${who.username}", style = T.subhead, color = N.sub)
                p.str("bio")?.let { Text(it, style = T.subhead, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp)) }
                Text(listOfNotNull(many(p.optInt("followers"), "follower"), "%,d following".format(p.optInt("following")), if (lists.isNotEmpty()) many(lists.size, "public playlist") else null).joinToString(" · "),
                    style = T.footnote, color = N.sub, modifier = Modifier.padding(top = 8.dp))
                p.optJSONArray("verified").strings().filter { l.artist(it) != null }.forEach { a ->
                    Row(Modifier.padding(top = 6.dp).clickable { app.artist(a) }, verticalAlignment = Alignment.CenterVertically) { Seal(15.dp); Text("Verified artist: $a", style = T.footnote, modifier = Modifier.padding(start = 5.dp)) }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (you) { Pill("Edit Profile") { app.go("profile/edit/false") }; Pill("Your Stats", filled = false) { app.go("stats") } }
                    else Pill(if (followed) "Following" else "Follow", filled = !followed, enabled = !busy) {
                        if (user == null) app.toast("Sign in to follow people")
                        else { busy = true; app.tell(if (followed) "Unfollowed ${who.name}" else "Following ${who.name}") { social.follow(who.username, !followed) }.invokeOnCompletion { busy = false } }
                    }
                }
            }
        }
        if (you && !public) item { NoteCard("Only you can see this", "Turn on your profile so other people can find you, follow you and see the songs you like. You choose what's shown.", "Share My Profile") { app.go("profile/edit/true") } }
        else if (you && mine?.showLikes == false) item { NoteCard("Your favorite songs are hidden", "Show them here so other people can see what you like.", "Show My Favorites") {
            app.tell("Your favorite songs are on your profile") { social.saveProfile(public = true, showLikes = true) }
        } }
        if (songs.isNotEmpty()) {
            item { ReasonHeader("Top Songs", if (month != null) "Last 28 days" else "All time", onDismiss = null) }
            countedSongs(app, "t", songs)
        }
        item { Shelf("Top Artists", act?.optJSONArray("artists").counts().take(8).mapNotNull { (n, c) -> l.artist(n)?.let { it to c } }) { (a, c) -> Tile(a.name, many(c, "play"), a.image, { app.artist(a.name) }, size = 130.dp, round = true, icon = Icons.Rounded.Person) } }
        item { Shelf("Public Playlists", lists) { x ->
            val ids = x.optJSONArray("trackIds").strings()
            Tile(x.getString("name"), many(ids.count { it in l.byId }, "song"), null, { app.go("user/${Uri.encode(who.username)}/${Uri.encode(x.getString("id"))}") },
                artSlot = { PlaylistArt(social.pictureUrl(x.str("picture")), ids, 166.dp, RoundedCornerShape(8.dp)) })
        } }
        if (likes.isNotEmpty()) {
            item { ReasonHeader("Favorite Songs", many(likes.size, "song"), onDismiss = null) }
            itemsIndexed(likes, key = { _, t -> "l" + t.id }) { i, t -> SongRow(t, { app.player.play(likes.map { it.id }, i) }) }
        }
        if (you) item { Shelf("People You Follow", mine?.following.orEmpty()) { f -> Tile(f.name, null, null, { app.user(f.username) }, size = 110.dp, round = true, artSlot = { Face(f, 110.dp) }) } }
        else if (songs.isEmpty() && likes.isEmpty() && lists.isEmpty()) item { EmptyState(Icons.Rounded.MusicNote, "Nothing Shared Yet", "${who.name} hasn't shared any music here.") }
    }
}

@Composable
internal fun NoteCard(title: String, body: String, action: String? = null, onClick: () -> Unit = {}) =
    Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(N.elev).padding(16.dp)) {
        Text(title, style = T.headline); Text(body, style = T.footnote, color = N.sub, modifier = Modifier.padding(top = 2.dp, bottom = if (action != null) 12.dp else 0.dp)); if (action != null) Pill(action, onClick = onClick)
    }

@Composable
fun PublicPlaylistScreen(user: String, id: String) {
    val app = LocalApp.current
    val l = lib()
    val page = rememberPage("u/${user.lowercase()}/playlists/$id")
    val p = page.data ?: return LargeTitlePage("Playlist", back = true) { waiting(page, "Can't Show This Playlist") }
    val owner = p.optJSONObject("owner")?.let { Person.parse(it) } ?: Person(user, user, null)
    val all = p.optJSONArray("trackIds").strings()
    val tracks = all.mapNotNull { l.byId[it] }
    val ids = tracks.map { it.id }
    val cover = app.graph.social.pictureUrl(p.str("picture"))
    CollectionPage(p.getString("name"), owner.name, { app.user(owner.username) }, "Public playlist · ${many(tracks.size, "song")}", cover ?: tracks.firstOrNull()?.artUri,
        { s -> PlaylistArt(cover, all, s, RoundedCornerShape(10.dp)) }, ids, menu = null,
        third = {
            CircleButton(Icons.Rounded.Add, "Add to your playlists", { app.scope.launch { app.graph.library.createPlaylist(p.getString("name"), ids); app.toast("Added ${p.getString("name")} to your playlists") } }, 48.dp, tint = N.text, background = N.elev2, iconSize = 24.dp)
        }, description = p.str("description")) {
        if (tracks.isEmpty()) item { EmptyState(Icons.AutoMirrored.Filled.QueueMusic, "No Songs Yet", "Songs added to this playlist show up here.") }
        itemsIndexed(tracks, key = { i, t -> "$i-${t.id}" }) { i, t -> SongRow(t, { app.player.play(ids, i) }) }
    }
}

/** Name, picture, bio and who sees what. [share] starts with the profile and favorites switched on, for you to check and save. */
@Composable
fun EditProfileScreen(share: Boolean) {
    val app = LocalApp.current
    val social = app.graph.social
    val user by app.graph.account.user.collectAsState()
    val mine by social.mine.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(user) { if (user != null) try { social.loadMine() } catch (e: Account.ApiException) { error = e.message } }
    val title = if (share) "Share Your Profile" else "Edit Profile"
    val me = mine
    if (user == null || me == null) return LargeTitlePage(title, back = true) {
        item { if (user == null) EmptyState(Icons.Rounded.Person, "Sign In First", "Your profile belongs to your account.", "Open Settings") { app.go("settings") }
            else if (error != null) EmptyState(Icons.Rounded.CloudOff, "Can't Load Your Profile", error!!) else LoadingRow() }
    }
    var name by rememberSaveable { mutableStateOf(me.person.name) }
    var bio by rememberSaveable { mutableStateOf(me.bio) }
    var public by rememberSaveable { mutableStateOf(share || me.public) }
    var likes by rememberSaveable { mutableStateOf(share || me.showLikes) }
    var activity by rememberSaveable { mutableStateOf(me.showActivity) }
    var picture by rememberSaveable { mutableStateOf<String?>(null) }   // a new one, not saved yet
    var removed by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberImagePicker { picture = it; removed = false }
    LargeTitlePage(title, back = true) {
        item {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(CircleShape).clickable { picker() }.semantics { contentDescription = "Choose a picture" }) { Face(me.person.copy(name = name.ifBlank { me.person.username }, picture = if (removed) null else picture ?: me.person.picture), 92.dp) }
                Spacer(Modifier.width(18.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Choose Picture") { picker() }
                    if (picture != null || (me.person.picture != null && !removed)) Pill("Remove", filled = false) { picture = null; removed = true }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(30) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), textStyle = T.body)
                OutlinedTextField(bio, { bio = it.take(160) }, label = { Text("Bio") }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth(), textStyle = T.body)
            }
        }
        item { Group("What other people see") }
        item { Toggle("Public profile", "Your name, picture, bio, follower counts and the playlists you make public", public) { public = it } }
        if (public) item {
            Column {
                Toggle("Favorite songs", "The songs in your Favorite Songs, on your profile", likes) { likes = it }
                Toggle("Listening activity", "Your top songs and artists, on your profile", activity) { activity = it }
            }
        }
        item { Notes("Songs and artists show how many plays and likes they have in total, never who they came from.") }
        if (error != null) item { Text(error!!, style = T.footnote, color = Color(0xFFFF8A80), modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
        item {
            Button(enabled = !busy, onClick = {
                busy = true; error = null
                app.scope.launch {
                    try {
                        if (picture != null) social.setPicture(picture) else if (removed && me.person.picture != null) social.setPicture(null)
                        social.saveProfile(name.trim(), bio.trim(), public, likes, activity)
                        app.toast(if (public) "Your profile is public" else "Profile saved. Only you can see it")
                        app.nav.popBackStack()
                    } catch (e: Account.ApiException) { error = e.message }
                    busy = false
                }
            }, modifier = Modifier.fillMaxWidth().padding(20.dp).height(48.dp), shape = RoundedCornerShape(50)) { Text(if (busy) "Saving…" else "Save", style = T.headline) }
        }
    }
}

// ================================================================ your stats
internal val longDate = DateTimeFormatter.ofPattern("MMMM d, yyyy")
internal fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
private val ranges = listOf("month" to "4 weeks", "half" to "6 months", "all" to "All time")

@Composable
fun StatsScreen() {
    val app = LocalApp.current
    val l = lib()
    val user by app.graph.account.user.collectAsState()
    val page = rememberPage(if (user != null) "me/stats?tz=${app.graph.social.tz()}" else null)
    var range by rememberSaveable { mutableStateOf("month") }
    LargeTitlePage("Your Stats", back = true) {
        if (user == null) { item { EmptyState(Icons.Rounded.BarChart, "Sign In to See This", "Your listening is counted on your account, so it follows you to every device.", "Open Settings") { app.go("settings") } }; return@LargeTitlePage }
        val s = page.data
        if (s == null) { waiting(page, "Can't Load Your Stats"); return@LargeTitlePage }
        val r = s.getJSONObject("ranges").getJSONObject(range)
        val since = s.optLong("since"); val measured = s.optLong("minutesSince")
        item { Text("Songs from the Nocturne library you played while signed in. Only you see this page.", style = T.footnote, color = N.sub, modifier = Modifier.padding(horizontal = 20.dp)) }
        if (since > 0) item { Row(Modifier.padding(start = 20.dp, top = 12.dp)) { Pill("Your Recap") { app.go("recap/" + YearMonth.now()) } } }
        item { Chips(ranges, range) { range = it } }
        if (r.optInt("plays") == 0) { item { EmptyState(Icons.Rounded.BarChart, "Nothing Played in This Time", "Play a song for 30 seconds and it counts here.") }; return@LargeTitlePage }
        val now = s.getJSONObject("streak").optInt("now"); val longest = s.getJSONObject("streak").optInt("longest")
        item {
            Tiles(listOfNotNull(
                (r.optInt("minutes") to if (r.optInt("minutes") == 1) "minute" else "minutes").takeIf { measured > 0 },
                r.optInt("plays") to if (r.optInt("plays") == 1) "play" else "plays",
                r.optInt("songCount") to if (r.optInt("songCount") == 1) "song" else "songs",
                r.optInt("artistCount") to if (r.optInt("artistCount") == 1) "artist" else "artists",
                now to "day streak", (longest to "longest streak, days").takeIf { longest > now }))
        }
        val days = when (range) { "month" -> 28L; "half" -> 183L; else -> 0L }
        item {
            Notes(if (days > 0 && since > System.currentTimeMillis() - days * 86_400_000L) "Counted from ${day(since).format(longDate)}." else null,
                if (measured > 0) "Minutes are measured from ${day(measured).format(longDate)}." else null)
        }
        val daily = s.optJSONArray("daily")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()
        if (range == "month" && daily.any { it > 0 }) item { SectionHeader("Plays per Day"); DayBars(daily) }
        topShelves(app, l, r)
    }
}

/** The last days as bars, today on the right. The busiest one is labelled; tap another to read it. */
@Composable
internal fun DayBars(daily: List<Int>, today: LocalDate = LocalDate.now()) {
    val max = daily.max()
    var picked by remember(daily) { mutableIntStateOf(daily.indexOf(max)) }
    val fmt = DateTimeFormatter.ofPattern("EEE, MMM d")
    fun date(i: Int) = today.minusDays((daily.size - 1 - i).toLong()).format(fmt)
    Column(Modifier.padding(horizontal = 20.dp)) {
        Text("${date(picked)}: ${many(daily[picked], "play")}", style = T.footnote, color = N.sub, modifier = Modifier.padding(bottom = 8.dp))
        Row(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = "Plays per day, last ${daily.size} days. Most in one day: $max." }, verticalAlignment = Alignment.Bottom) {
            daily.forEachIndexed { i, v ->
                Box(Modifier.weight(1f).fillMaxHeight().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { picked = i }.padding(horizontal = 1.dp), Alignment.BottomCenter) {
                    if (v > 0) Box(Modifier.fillMaxWidth().fillMaxHeight((v.toFloat() / max).coerceAtLeast(.04f)).background(LocalAccent.current.copy(alpha = if (i == picked) 1f else .6f), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = N.line)
        Row(Modifier.padding(top = 4.dp)) { Text(date(0), style = T.caption, color = N.sub, modifier = Modifier.weight(1f)); Text("Today", style = T.caption, color = N.sub) }
    }
}

// ================================================================ recap
private fun periodName(p: String) = if (p.length == 4) p else YearMonth.parse(p).format(DateTimeFormatter.ofPattern("MMMM yyyy"))

/** The years and months there's anything to look back on, newest first. */
internal fun periods(since: LocalDate, today: LocalDate): List<String> = (today.year downTo since.year).flatMap { y ->
    listOf("$y") + ((if (y == today.year) today.monthValue else 12) downTo (if (y == since.year) since.monthValue else 1)).map { YearMonth.of(y, it).toString() }
}.take(40)

@Composable
fun RecapScreen(start: String) {
    val app = LocalApp.current
    val l = lib()
    val user by app.graph.account.user.collectAsState()
    var p by rememberSaveable { mutableStateOf(start) }
    val page = rememberPage(if (user != null) "me/recap?${if (p.length == 4) "year" else "month"}=$p&tz=${app.graph.social.tz()}" else null)
    // the choices stay put while another month loads
    var since by rememberSaveable { mutableLongStateOf(0) }
    LaunchedEffect(page.data) { page.data?.optLong("since")?.takeIf { it > 0 }?.let { since = it } }
    LargeTitlePage(periodName(p), back = true) {
        item { Text("Your recap", style = T.subhead, color = N.sub, modifier = Modifier.padding(horizontal = 20.dp)) }
        if (user == null) { item { EmptyState(Icons.Rounded.BarChart, "Sign In to See This", "Your recap is made from what you play while signed in.", "Open Settings") { app.go("settings") } }; return@LargeTitlePage }
        item { Chips(periods(if (since > 0) day(since) else LocalDate.now(), LocalDate.now()).map { it to periodName(it) }, p) { p = it } }
        val r = page.data
        if (r == null) { waiting(page, "Can't Load Your Recap"); return@LargeTitlePage }
        val plays = r.optInt("plays")
        if (plays == 0) { item { EmptyState(Icons.Rounded.BarChart, "Nothing Played", "You didn't play anything from the Nocturne library in ${periodName(p)}.") }; return@LargeTitlePage }
        val song = songsOf(l, r.optJSONArray("songs").counts()).firstOrNull()
        val artist = r.optJSONArray("artists").counts().firstOrNull()?.let { (n, c) -> l.artist(n)?.let { it to c } }
        song?.let { (t, c) -> item { RecapCard("Your top song", t.title, many(c, "play"), t.artUri, false) { app.album(t.album) } } }
        artist?.let { (a, c) -> item { RecapCard("Your top artist", a.name, many(c, "play"), a.image, true) { app.artist(a.name) } } }
        val min = r.optInt("minutes"); val days = r.optInt("days"); val new = r.optJSONArray("discovered").strings().count { it in l.byId }
        item {
            Tiles(listOfNotNull((min to if (min == 1) "minute" else "minutes").takeIf { min > 0 }, plays to if (plays == 1) "play" else "plays", days to if (days == 1) "day with music" else "days with music",
                (new to if (new == 1) "song for the first time" else "songs for the first time").takeIf { new > 0 }))
        }
        item {
            val best = r.optJSONObject("bestDay")
            Notes(if (System.currentTimeMillis() < r.optLong("to")) "So far." else null,
                if (best != null && days > 1) "Your biggest day was ${LocalDate.parse(best.getString("day")).format(DateTimeFormatter.ofPattern("EEEE, MMMM d"))}, with ${many(best.optInt("plays"), "play")}." else null,
                if (r.optLong("since") > r.optLong("from")) "Counted from ${day(r.optLong("since")).format(longDate)}." else null,
                if (r.optBoolean("partMinutes") && min > 0) "Minutes don't include plays from before listening time was measured." else null)
        }
        topShelves(app, l, r)
    }
}

@Composable
private fun RecapCard(label: String, title: String, sub: String, art: String?, round: Boolean, onClick: () -> Unit) =
    Row(Modifier.padding(horizontal = 20.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(N.elev).clickable(onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(art, 84.dp, shape = if (round) CircleShape else RoundedCornerShape(8.dp), icon = if (round) Icons.Rounded.Person else Icons.Rounded.MusicNote); Spacer(Modifier.width(16.dp))
        Column { Text(label, style = T.footnote, color = N.sub); Text(title, style = T.title3, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(sub, style = T.footnote, color = N.sub) }
    }
