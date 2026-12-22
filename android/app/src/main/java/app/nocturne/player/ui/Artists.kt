package app.nocturne.player.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.nocturne.player.data.*
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset

// Verified artists: asking for an artist page, the owner's stats and bio, and the admin's requests.
// The server decides who may do what (worker/artists.js); these screens show what it answers.

private const val MINE = "artists/mine"
private const val ADMIN = "admin/artists"
private const val WEEK = 7 * 86_400_000L
private fun path(name: String, what: String) = "artists/${Uri.encode(name)}/$what"
private fun AppState.artistPage(name: String, what: String) = go("artist/${Uri.encode(name)}/$what")
private fun date(ms: Long) = day(ms).format(longDate)

@Composable
fun Seal(size: Dp) = Icon(Icons.Rounded.Verified, "Verified artist", tint = Color(0xFF4CB3FF), modifier = Modifier.size(size))

/** Your artist pages and requests; null when signed out or not known yet. */
@Composable
private fun myArtists(): JSONObject? {
    val user by LocalApp.current.graph.account.user.collectAsState()
    return rememberPage(if (user != null) MINE else null).data
}
private fun JSONObject?.owns(name: String) = this?.optJSONArray("owned").objects().any { it.optString("artist") == name }
private fun JSONObject?.claim(name: String) = this?.optJSONArray("claims").objects().firstOrNull { it.optString("artist") == name }

/** On the artist page, for its owner and the admin. */
@Composable
fun ArtistTools(name: String) {
    val app = LocalApp.current
    val user by app.graph.account.user.collectAsState()
    if (!myArtists().owns(name) && user?.admin != true) return
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Pill("Artist Stats", filled = false) { app.artistPage(name, "stats") }
        Pill("Edit Bio", filled = false) { app.artistPage(name, "bio") }
    }
}

/** At the end of the artist page: who runs it (public profiles only), your request, or asking for it. */
@Composable
fun ArtistClaim(name: String, page: ArtistNumbers) {
    val app = LocalApp.current
    val user by app.graph.account.user.collectAsState()
    val mine = myArtists()
    var busy by remember { mutableStateOf(false) }
    page.owners.forEach { p -> TextButton(onClick = { app.user(p.username) }, modifier = Modifier.padding(start = 8.dp)) { Text("Page run by ${p.name}", style = T.footnote, color = N.sub) } }
    val c = mine.claim(name)
    val again = (c?.optLong("decided") ?: 0) + WEEK
    when {
        mine.owns(name) -> {}
        c?.optString("status") == "pending" -> NoteCard("You asked for this page", "Sent ${date(c.optLong("created"))}. The Nocturne admin checks every request by hand, so it can take a while.", "Cancel Request") {
            if (!busy) { busy = true; app.tell("Request cancelled") { app.graph.social.change(path(name, "claim"), "DELETE", null, MINE) }.invokeOnCompletion { busy = false } }
        }
        c != null -> {
            val open = System.currentTimeMillis() >= again
            NoteCard(if (c.optString("status") == "declined") "Your request was declined" else "This page isn't linked to your account anymore",
                "Answered ${date(c.optLong("decided"))}. ${if (open) "You can ask again." else "You can ask again from ${date(again)}."}", if (open) "Ask Again" else null) { app.artistPage(name, "claim") }
        }
        !page.verified -> NoteCard("Are you $name?", "Ask for this page to get a verified mark, see its stats and write its bio.", "Request This Page") {
            if (user != null) app.artistPage(name, "claim") else { app.toast("Sign in first, then ask for the page"); app.go("settings") }
        }
    }
}

/** A page with one text and a button; goes back once it's saved. */
@Composable
private fun TextPage(title: String, intro: String, label: String, start: String, max: Int, note: String?, button: String, done: String, other: Pair<String, suspend () -> Unit>? = null, save: suspend (String) -> Unit) {
    val app = LocalApp.current
    var text by rememberSaveable { mutableStateOf(start) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun run(message: String, block: suspend () -> Unit) {
        busy = true; error = null
        app.scope.launch {
            try { block(); app.toast(message); app.nav.popBackStack() } catch (e: Account.ApiException) { error = e.message }
            busy = false
        }
    }
    LargeTitlePage(title, back = true) {
        item { Text(intro, style = T.subhead, color = N.sub, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
        item { OutlinedTextField(text, { text = it.take(max) }, label = { Text(label) }, minLines = 3, maxLines = 10, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), textStyle = T.body) }
        item { Notes(note) }
        if (error != null) item { Text(error!!, style = T.footnote, color = Color(0xFFFF8A80), modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
        item {
            Button(enabled = !busy, onClick = { run(done) { save(text.trim()) } }, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp).height(48.dp), shape = RoundedCornerShape(50)) { Text(button, style = T.headline) }
            if (other != null) TextButton(enabled = !busy, onClick = { run("Bio reset", other.second) }, modifier = Modifier.fillMaxWidth()) { Text(other.first) }
        }
    }
}

@Composable
fun ArtistClaimScreen(name: String) {
    val social = LocalApp.current.graph.social
    TextPage("Request This Page", "Ask for the page of $name. The Nocturne admin decides, and only says yes when they know it's you.", "Note (optional)", "", 300,
        "How can we tell it's you? A link to your page somewhere else helps. The admin sees your username, this note and when your account was made.", "Send Request", "Request sent") {
        social.change(path(name, "claim"), "PUT", JSONObject().put("note", it), MINE)
    }
}

@Composable
fun ArtistBioScreen(name: String) {
    val social = LocalApp.current.graph.social
    val original = lib().artist(name)?.bio.orEmpty()
    val own = social.stats.collectAsState().value?.artists?.get(name)?.bio
    val reset: suspend () -> Unit = { social.change(path(name, "bio"), "DELETE", null, ADMIN) }
    TextPage("Artist Bio", "Everyone sees this on the page of $name.", "Bio", own ?: original, 600, null, "Save", "Bio saved",
        if (own != null) (if (original.isNotBlank()) "Go Back to the Original Bio" else "Remove This Bio") to reset else null) {
        if (it == original) reset() else social.change(path(name, "bio"), "PUT", JSONObject().put("bio", it), ADMIN)
    }
}

// ================================================================ artist stats
@Composable
fun ArtistStatsScreen(name: String) {
    val app = LocalApp.current
    val l = lib()
    val user by app.graph.account.user.collectAsState()
    val page = rememberPage(if (user != null) path(name, "stats") else null)
    val owned = myArtists()?.optJSONArray("owned").objects().map { it.getString("artist") }
    var range by rememberSaveable { mutableStateOf("recent") }
    LargeTitlePage("Artist Stats", back = true) {
        if (user == null) { item { EmptyState(Icons.Rounded.BarChart, "Sign In to See This", "Only the account linked to an artist page can see its stats.", "Open Settings") { app.go("settings") } }; return@LargeTitlePage }
        val s = page.data
        if (s == null) { waiting(page, "Can't Show These Stats"); return@LargeTitlePage }
        val t = s.getJSONObject("totals"); val p = s.getJSONObject("period"); val was = s.optJSONObject("previous"); val days = s.optInt("days"); val min = s.optInt("minListeners")
        fun n(v: Int, one: String, more: String = one + "s") = if (v == 1) one else more
        fun tile(k: String, one: String): Pair<Int, String> {
            val v = p.optInt(k); val b = was?.optInt(k)
            return v to n(v, one) + when { b == null -> ""; v == b -> "\nSame as before"; else -> "\n%s%,d from %,d".format(if (v > b) "+" else "\u2212", kotlin.math.abs(v - b), b) }
        }
        item {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) { Text(name, style = T.title2); if (name in owned || app.graph.social.stats.value?.artists?.get(name)?.verified == true) { Spacer(Modifier.width(6.dp)); Seal(20.dp) } }
            Notes("Only accounts linked to this page and the Nocturne admin can see these numbers.")
        }
        if (owned.size > 1) item { Chips(owned.map { it to it }, name) { if (it != name) { app.nav.popBackStack(); app.artistPage(it, "stats") } } }
        item { SectionHeader("All Time", topPadding = 8.dp) }
        item { Tiles(listOf(t.optInt("plays") to n(t.optInt("plays"), "play"), t.optInt("followers") to n(t.optInt("followers"), "follower"), t.optInt("likes") to n(t.optInt("likes"), "like"))) }
        val undated = t.optInt("undated")
        item { Notes(if (undated > 0) "%,d of these plays %s from before Nocturne kept dates, so %s in this total.".format(undated, n(undated, "is", "are"), n(undated, "it only counts", "they only count")) else null, "Followers have no dates, so there's no change to show for them.") }
        item { SectionHeader("Last $days Days") }
        item { Tiles(listOf(tile("plays", "play"), tile("listeners", "monthly listener"), tile("likes", "new like"))) }
        item {
            val from = s.optLong("compareFrom")
            Notes(when {
                was != null -> "Compared with the $days days before."
                s.optBoolean("previousFew") -> "No comparison: fewer than $min people listened in the $days days before, and it could show what one person did."
                from > 0 -> "Compared with the $days days before from ${date(from)}. Dates have been kept since ${date(s.optLong("since"))}."
                else -> "Plays with a date show up here once people listen."
            })
        }
        val daily = s.optJSONArray("daily")
        if (daily == null) item { NoteCard("Plays per day are hidden for now", "They show up once at least $min different people listened in the last $days days. With fewer, they would tell when one person listened.") }
        else if (p.optInt("plays") > 0) item {
            SectionHeader("Plays per Day")
            DayBars((0 until daily.length()).map { daily.optInt(it) }, Instant.ofEpochMilli(s.optLong("from")).atZone(ZoneOffset.UTC).toLocalDate().plusDays(daily.length() - 1L)) // the server's days are UTC
        }
        val songs = s.getJSONObject("songs")
        if (songs.optJSONArray("all").counts().isEmpty()) { item { EmptyState(Icons.Rounded.BarChart, "No Plays Yet", "Songs show up here once people signed in to an account have played them.") }; return@LargeTitlePage }
        item { SectionHeader("Top Songs"); Chips(listOf("recent" to "Last $days days", "all" to "All time"), range) { range = it } }
        val rows = songsOf(l, songs.optJSONArray(range).counts())
        if (rows.isEmpty()) item { Notes("No plays in the last $days days.") }
        countedSongs(app, range, rows)
    }
}

// ================================================================ settings
@Composable
fun ArtistSettings(admin: Boolean) {
    val app = LocalApp.current
    val m = myArtists()
    val owned = m?.optJSONArray("owned").objects(); val claims = m?.optJSONArray("claims").objects()
    owned.forEach { o -> val a = o.getString("artist"); Setting(a, "Your artist page") { TextButton(onClick = { app.artistPage(a, "stats") }) { Text("Stats") } } }
    claims.forEach { c ->
        val a = c.getString("artist")
        Setting(a, "Artist page request: " + when (c.optString("status")) { "pending" -> "waiting for an answer"; "declined" -> "declined"; else -> "not linked anymore" }) { TextButton(onClick = { app.artist(a) }) { Text("View") } }
    }
    if (m != null && owned.isEmpty() && claims.isEmpty()) Setting("Artist pages", "Make music that's on here? Open your artist page and request it.") { TextButton(onClick = { app.go("library/artists") }) { Text("Artists") } }
    if (admin) {
        val a = rememberPage(ADMIN).data
        val waiting = a?.optJSONArray("claims")?.length()
        Setting("Artist requests", when (waiting) { null -> "Approve requests and link accounts to artist pages"; 0 -> "None waiting"; else -> "%,d waiting".format(waiting) }) { TextButton(onClick = { app.go("artist-requests") }) { Text("Open") } }
    }
}

// ================================================================ the admin's page
private class Ask(val title: String, val body: String, val button: String, val done: String, val path: String, val method: String, val json: JSONObject? = null)

@Composable
fun ArtistRequestsScreen() {
    val app = LocalApp.current
    val user by app.graph.account.user.collectAsState()
    val admin = user?.admin == true
    val page = rememberPage(if (admin) ADMIN else null)
    val numbers = publicStats()
    var ask by remember { mutableStateOf<Ask?>(null) }
    var artist by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    fun run(a: Ask) = app.tell(a.done) {
        // a request that was cancelled meanwhile: load the list again too
        try { app.graph.social.change(a.path, a.method, a.json, "artists/", ADMIN, "u/") } catch (e: Account.ApiException) { app.graph.social.stale(ADMIN); throw e }
    }
    fun owner(a: String, u: String) = "$ADMIN/${Uri.encode(a)}/owners/${Uri.encode(u)}"
    ask?.let { a ->
        AlertDialog(onDismissRequest = { ask = null }, containerColor = N.elev2, title = { Text(a.title) }, text = { Text(a.body) },
            confirmButton = { TextButton(onClick = { ask = null; run(a) }) { Text(a.button) } }, dismissButton = { TextButton(onClick = { ask = null }) { Text("Cancel") } })
    }
    LargeTitlePage("Artist Requests", back = true) {
        if (!admin) { item { EmptyState(Icons.Rounded.Lock, "Only for the Admin", "Sign in with the Nocturne admin account to answer requests.") }; return@LargeTitlePage }
        val s = page.data
        if (s == null) { waiting(page, "Can't Load the Requests"); return@LargeTitlePage }
        val owners = s.optJSONArray("owners").objects(); val claims = s.optJSONArray("claims").objects(); val bios = s.optJSONArray("bios").strings()
        item { Notes("An approved account gets the verified mark, the artist's stats and the bio. Approve only when you know it's really them: a matching username proves nothing.") }
        item { SectionHeader("Waiting", topPadding = 8.dp) }
        if (claims.isEmpty()) item { Notes("Nobody is waiting for an answer.") }
        claims.forEach { c ->
            val id = c.getInt("id"); val a = c.getString("artist"); val u = c.getString("username")
            item(key = "c$id") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text("@$u asks for $a", style = T.headline)
                    c.str("note")?.let { Text("“$it”", style = T.subhead.copy(fontStyle = FontStyle.Italic), modifier = Modifier.padding(top = 2.dp)) }
                    val linked = owners.filter { it.getString("artist") == a }.joinToString(", ") { "@" + it.getString("username") }
                    Text("Asked ${date(c.optLong("created"))}. Account made ${java.time.LocalDate.parse(c.getString("joined")).format(longDate)}." + if (linked.isNotEmpty()) " Already linked: $linked." else "", style = T.footnote, color = N.sub, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill("Approve") { ask = Ask("Approve this account?", "@$u will own the page of $a: verified mark, stats and bio.", "Approve", "$u is now verified as $a", "$ADMIN/claims/$id", "PUT", JSONObject().put("approve", true)) }
                        Pill("Decline", filled = false) { ask = Ask("Decline this request?", "@$u can ask for $a again after a week.", "Decline", "Request declined", "$ADMIN/claims/$id", "PUT", JSONObject().put("approve", false)) }
                    }
                }
            }
        }
        item { SectionHeader("Link an Account Yourself") }
        item { Chips(numbers?.artists?.keys.orEmpty().sortedWith(String.CASE_INSENSITIVE_ORDER).map { it to it }, artist) { artist = it } }
        item {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(name, { name = it.trim().removePrefix("@").take(20) }, label = { Text("Username") }, singleLine = true, modifier = Modifier.weight(1f), textStyle = T.body)
                Spacer(Modifier.width(12.dp))
                Pill("Link", enabled = true) {
                    if (artist.isEmpty()) app.toast("Choose the artist first") else if (name.length < 3) app.toast("Enter the account's username")
                    else ask = Ask("Link this account?", "@$name will own the page of $artist: verified mark, stats and bio.", "Link", "$name is now verified as $artist", owner(artist, name), "PUT")
                }
            }
        }
        item { SectionHeader("Linked Accounts") }
        item { Notes(if (owners.isEmpty()) "No accounts are linked yet." else "Unlinking works right away and removes a bio that account wrote.") }
        owners.forEach { o ->
            val a = o.getString("artist"); val u = o.getString("username")
            item(key = "o$a/$u") {
                Setting(a, "@$u, since ${date(o.optLong("since"))}") {
                    TextButton(onClick = { app.artistPage(a, "stats") }) { Text("Stats") }
                    TextButton(onClick = { ask = Ask("Unlink this account?", "@$u loses the page of $a right away, with its stats and any bio it wrote.", "Unlink", "$u is unlinked from $a", owner(a, u), "DELETE") }) { Text("Unlink") }
                }
            }
        }
        if (bios.isNotEmpty()) item { SectionHeader("Changed Bios") }
        bios.forEach { a ->
            item(key = "b$a") {
                Setting(a, numbers?.artists?.get(a)?.bio?.take(90)) { TextButton(onClick = { ask = Ask("Reset this bio?", "The page of $a goes back to its original bio.", "Reset", "Bio reset", path(a, "bio"), "DELETE") }) { Text("Reset") } }
            }
        }
    }
}
