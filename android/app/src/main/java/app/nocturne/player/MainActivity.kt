package app.nocturne.player

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.background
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val graph = (application as NocturneApp).graph
        player = PlayerConnection(this, lifecycleScopeOrGraph(graph))
        openRequest.value = intent?.getStringExtra(EXTRA_OPEN)

        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            val accentHex by graph.prefs.flow(Prefs.K.accent, "#fa2d48").collectAsState("#fa2d48")
            NocturneTheme(parseColor(accentHex)) { Root(graph, player, openRequest) }
        }
    }

    private fun lifecycleScopeOrGraph(g: Graph) = g.scope

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openRequest.value = intent.getStringExtra(EXTRA_OPEN)
    }

    override fun onStart() { super.onStart(); visible = true }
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
    Tab("discover", "Discover", Icons.Outlined.Explore, Icons.Filled.Explore),
    Tab("search", "Search", Icons.Outlined.Search, Icons.Filled.Search),
    Tab("library", "Library", Icons.Outlined.LibraryMusic, Icons.Filled.LibraryMusic),
)

@Composable
private fun Root(graph: Graph, player: PlayerConnection, openRequest: MutableStateFlow<String?>) {
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val app = remember { AppState(graph, player, nav, scope, snackbar) }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val open by openRequest.collectAsState()
    val error by graph.lastError.collectAsState()
    val update by graph.updates.state.collectAsState()

    LaunchedEffect(open) { if (open == "updates") { app.go("settings"); openRequest.value = null } }
    LaunchedEffect(error) { error?.let { app.toast(it); graph.lastError.value = null } }
    // check on startup, once things have settled
    LaunchedEffect(Unit) { delay(4000); graph.updates.check(manual = false) }
    LaunchedEffect(update) {
        val r = (update as? UpdateState.Available)?.release ?: (update as? UpdateState.Ready)?.release ?: return@LaunchedEffect
        if (graph.prefs.get(Prefs.K.dismissedUpdate, 0) == r.versionCode) return@LaunchedEffect
        val res = snackbar.showSnackbar("Nocturne ${r.versionName} is ${if (update is UpdateState.Ready) "ready to install" else "available"}", "View", withDismissAction = true, duration = SnackbarDuration.Long)
        if (res == SnackbarResult.ActionPerformed) app.go("settings") else graph.prefs.set(Prefs.K.dismissedUpdate, r.versionCode)
    }

    CompositionLocalProvider(LocalApp provides app) {
        Box(Modifier.fillMaxSize().background(N.bg)) {
            Scaffold(
                containerColor = N.bg,
                contentWindowInsets = WindowInsets(0),
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    Column(Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.92f), Color.Black)))) {
                        MiniPlayer()
                        NavigationBar(containerColor = Color.Transparent, tonalElevation = 0.dp, modifier = Modifier.height(64.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
                            tabs.forEach { t ->
                                val sel = route == t.route
                                NavigationBarItem(sel, onClick = { nav.navigate(t.route) { popUpTo("home") { saveState = true }; launchSingleTop = true; restoreState = true } },
                                    icon = { Icon(if (sel) t.selected else t.icon, t.label) }, label = { Text(t.label, fontSize = 11.sp) },
                                    colors = NavigationBarItemDefaults.colors(selectedIconColor = Color.White, selectedTextColor = Color.White, unselectedIconColor = N.sub, unselectedTextColor = N.sub, indicatorColor = Color.Transparent))
                            }
                        }
                    }
                },
            ) { pad ->
                NavHost(nav, "home", Modifier.padding(pad), enterTransition = { fadeIn(tween(160)) }, exitTransition = { fadeOut(tween(120)) }) {
                    composable("home") { HomeScreen() }
                    composable("discover") { DiscoverScreen() }
                    composable("search") { SearchScreen() }
                    composable("library") { LibraryScreen() }
                    composable("liked") { LikedScreen() }
                    composable("recent") { RecentScreen() }
                    composable("settings") { SettingsScreen() }
                    composable("albums") { GridPage("albums") }
                    composable("artists") { GridPage("artists") }
                    composable("playlists") { GridPage("playlists") }
                    composable("album/{name}", listOf(navArgument("name") { type = NavType.StringType })) { AlbumScreen(it.arguments?.getString("name").orEmpty()) }
                    composable("artist/{name}", listOf(navArgument("name") { type = NavType.StringType })) { ArtistScreen(it.arguments?.getString("name").orEmpty()) }
                    composable("playlist/{id}", listOf(navArgument("id") { type = NavType.StringType })) { PlaylistScreen(it.arguments?.getString("id").orEmpty()) }
                    composable("genre/{name}", listOf(navArgument("name") { type = NavType.StringType })) { GenreScreen(it.arguments?.getString("name").orEmpty()) }
                }
            }
            AnimatedVisibility(app.nowPlayingOpen, enter = slideInVertically(tween(280)) { it }, exit = slideOutVertically(tween(240)) { it }) { NowPlaying() }
            TrackMenu()
            AddToPlaylistSheet()
        }
    }
}

private fun <T> tween(ms: Int) = androidx.compose.animation.core.tween<T>(ms)
