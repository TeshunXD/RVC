package app.nocturne.player

import android.Manifest
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.nocturne.player.data.Prefs
import app.nocturne.player.playback.PlayerConnection
import app.nocturne.player.ui.*
import app.nocturne.player.update.UpdateState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerConnection
    private val openRequest = MutableStateFlow<String?>(null)
    internal var navForTest: androidx.navigation.NavHostController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val graph = (application as NocturneApp).graph
        player = PlayerConnection(this, lifecycleScopeOrGraph(graph))
        openRequest.value = intent?.getStringExtra(EXTRA_OPEN)
        discordReturn(intent)

        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            val accentHex by graph.prefs.flow(Prefs.K.accent, "#fa2d48").collectAsState("#fa2d48")
            NocturneTheme(parseColor(accentHex)) { Root(graph, player, openRequest) { navForTest = it } }
        }
    }

    private fun lifecycleScopeOrGraph(g: Graph) = g.scope

    private fun discordReturn(intent: Intent?) {
        val d = (application as NocturneApp).graph.discord
        val uri = intent?.data?.takeIf { d.isCallback(it) } ?: return
        intent.data = null
        lifecycleScope.launch { d.finishSignIn(uri); openRequest.value = "settings" }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openRequest.value = intent.getStringExtra(EXTRA_OPEN)
        discordReturn(intent)
    }

    override fun onStart() { super.onStart(); visible = true; (application as NocturneApp).graph.shown() }
    override fun onStop() { super.onStop(); visible = false }
    override fun onDestroy() { player.release(); super.onDestroy() }

    companion object {
        const val EXTRA_OPEN = "open"
        @Volatile var visible = false
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector, val selected: ImageVector)
private val tabs = listOf(
    Tab("home", "Home", Icons.Outlined.Home, Icons.Filled.Home),
    Tab("new", "New", Icons.Outlined.GridView, Icons.Filled.GridView),
    Tab("radio", "Radio", Icons.Outlined.Sensors, Icons.Filled.Sensors),
    Tab("library", "Library", Icons.Outlined.LibraryMusic, Icons.Filled.LibraryMusic),
)
private val tabRoutes = tabs.map { it.route } + "search"

@Composable
private fun Root(graph: Graph, player: PlayerConnection, openRequest: MutableStateFlow<String?>, onNav: (androidx.navigation.NavHostController) -> Unit = {}) {
    val nav = rememberNavController().also(onNav)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val app = remember { AppState(graph, player, nav, scope, snackbar) }
    val entry by nav.currentBackStackEntryAsState()
    val open by openRequest.collectAsState()
    val error by graph.lastError.collectAsState()
    val update by graph.updates.state.collectAsState()
    val ui by player.ui.collectAsState()
    // the tab a page belongs to stays lit while you're inside it
    var currentTab by remember { mutableStateOf("home") }
    LaunchedEffect(entry) { entry?.destination?.route?.let { r -> if (r in tabRoutes) currentTab = r } }

    LaunchedEffect(open) { if (open == "updates" || open == "settings") { app.go("settings"); openRequest.value = null } }
    LaunchedEffect(error) { error?.let { app.toast(it); graph.lastError.value = null } }
    LaunchedEffect(Unit) { delay(4000); graph.updates.check(manual = false) }
    // new songs also turn up while the app stays open
    LaunchedEffect(Unit) { while (true) { delay(5 * 60_000L); if (MainActivity.visible) graph.newSongs(4 * 60_000L) } }
    LaunchedEffect(update) {
        val r = (update as? UpdateState.Available)?.release ?: (update as? UpdateState.Ready)?.release ?: return@LaunchedEffect
        if (graph.prefs.get(Prefs.K.dismissedUpdate, 0) == r.versionCode) return@LaunchedEffect
        val res = snackbar.showSnackbar("Nocturne ${r.versionName} is ${if (update is UpdateState.Ready) "ready to install" else "available"}", "View", withDismissAction = true, duration = SnackbarDuration.Long)
        if (res == SnackbarResult.ActionPerformed) app.go("settings") else graph.prefs.set(Prefs.K.dismissedUpdate, r.versionCode)
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val hasMini = ui.currentId != null
    val inset = navBottom + 10.dp + 62.dp + (if (hasMini) 66.dp else 0.dp) + 8.dp

    CompositionLocalProvider(LocalApp provides app, LocalBottomInset provides inset) {
        Box(Modifier.fillMaxSize().background(N.bg)) {
            NavHost(nav, "home", Modifier.fillMaxSize(), enterTransition = { fadeIn(tween(180)) }, exitTransition = { fadeOut(tween(140)) }) {
                composable("home") { HomeScreen() }
                composable("new") { NewScreen() }
                composable("radio") { RadioScreen() }
                composable("library") { LibraryScreen() }
                composable("search") { SearchScreen() }
                composable("library/playlists") { LibraryPlaylists() }
                composable("library/artists") { LibraryArtists() }
                composable("library/albums") { LibraryAlbums() }
                composable("library/songs") { LibrarySongs() }
                composable("library/genres") { LibraryGenres() }
                composable("favorites") { FavoritesScreen() }
                composable("recent") { RecentScreen() }
                composable("top") { TopSongsScreen(null) }
                composable("top/{artist}", listOf(navArgument("artist") { type = NavType.StringType })) { TopSongsScreen(it.arguments?.getString("artist")) }
                composable("chart") { ChartScreen() }
                composable("stats") { StatsScreen() }
                composable("recap/{period}", listOf(navArgument("period") { type = NavType.StringType })) { RecapScreen(it.arguments?.getString("period").orEmpty()) }
                composable("user/{name}", listOf(navArgument("name") { type = NavType.StringType })) { UserScreen(it.arguments?.getString("name").orEmpty()) }
                composable("user/{name}/{list}", listOf(navArgument("name") { type = NavType.StringType }, navArgument("list") { type = NavType.StringType })) {
                    PublicPlaylistScreen(it.arguments?.getString("name").orEmpty(), it.arguments?.getString("list").orEmpty())
                }
                composable("profile/edit/{share}", listOf(navArgument("share") { type = NavType.BoolType })) { EditProfileScreen(it.arguments?.getBoolean("share") == true) }
                composable("settings") { SettingsScreen() }
                composable("equalizer") { EqualizerScreen() }
                composable("album/{name}", listOf(navArgument("name") { type = NavType.StringType })) { AlbumScreen(it.arguments?.getString("name").orEmpty()) }
                composable("artist/{name}", listOf(navArgument("name") { type = NavType.StringType })) { ArtistScreen(it.arguments?.getString("name").orEmpty()) }
                composable("artist/{name}/stats", listOf(navArgument("name") { type = NavType.StringType })) { ArtistStatsScreen(it.arguments?.getString("name").orEmpty()) }
                composable("artist/{name}/claim", listOf(navArgument("name") { type = NavType.StringType })) { ArtistClaimScreen(it.arguments?.getString("name").orEmpty()) }
                composable("artist/{name}/bio", listOf(navArgument("name") { type = NavType.StringType })) { ArtistBioScreen(it.arguments?.getString("name").orEmpty()) }
                composable("artist-requests") { ArtistRequestsScreen() }
                composable("playlist/{id}", listOf(navArgument("id") { type = NavType.StringType })) { PlaylistScreen(it.arguments?.getString("id").orEmpty()) }
                composable("genre/{name}", listOf(navArgument("name") { type = NavType.StringType })) { GenreScreen(it.arguments?.getString("name").orEmpty()) }
            }

            // floating mini player and tab bar
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = navBottom + 10.dp)) {
                MiniPlayer(Modifier.padding(bottom = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TabBar(currentTab, Modifier.weight(1f)) { route ->
                        if (route == currentTab && entry?.destination?.route != route) nav.popBackStack(route, false)
                        else nav.navigate(route) { popUpTo("home") { saveState = true }; launchSingleTop = true; restoreState = true }
                    }
                    Spacer(Modifier.width(10.dp))
                    val searching = currentTab == "search"
                    Box(
                        Modifier.size(62.dp).shadow(14.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black).clip(CircleShape).background(N.bar)
                            .border(0.5.dp, Color.White.copy(.08f), CircleShape)
                            .clickable { nav.navigate("search") { popUpTo("home") { saveState = true }; launchSingleTop = true; restoreState = true } },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Search, "Search", tint = if (searching) LocalAccent.current else Color.White, modifier = Modifier.size(28.dp)) }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = inset))

            AnimatedVisibility(app.nowPlayingOpen, enter = slideInVertically(tween(320)) { it } + fadeIn(tween(200)), exit = slideOutVertically(tween(260)) { it } + fadeOut(tween(260))) { NowPlaying() }
            TrackMenu()
            AddToPlaylistSheet()
        }
    }
}

/** Floating capsule with the four main tabs; the current one is red on a lighter capsule. */
@Composable
private fun TabBar(current: String, modifier: Modifier, onSelect: (String) -> Unit) {
    val accent = LocalAccent.current
    Row(
        modifier.height(62.dp).shadow(14.dp, RoundedCornerShape(31.dp), ambientColor = Color.Black, spotColor = Color.Black).clip(RoundedCornerShape(31.dp)).background(N.bar)
            .border(0.5.dp, Color.White.copy(.08f), RoundedCornerShape(31.dp)).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { t ->
            val sel = current == t.route
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(27.dp)).background(if (sel) Color.White.copy(.09f) else Color.Transparent)
                    .clickable(remember { MutableInteractionSource() }, null) { onSelect(t.route) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(if (sel) t.selected else t.icon, t.label, tint = if (sel) accent else Color.White, modifier = Modifier.size(25.dp))
                Spacer(Modifier.height(2.dp))
                Text(t.label, style = T.tab, color = if (sel) accent else Color.White)
            }
        }
    }
}

private fun <T> tween(ms: Int) = androidx.compose.animation.core.tween<T>(ms)
