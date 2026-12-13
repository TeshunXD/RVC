package app.nocturne.player

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import app.nocturne.player.playback.PlayerConnection
import app.nocturne.player.playback.PlayerUi
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the main screens at real phone sizes and saves them as PNGs in build/screens/<size>/,
 * so the layout can be compared with the design references. Run: ./gradlew testDebugUnitTest -Pscreenshots --tests '*Screenshot*' 
 */
abstract class ScreenshotBase(private val size: String) {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(1500)
        Thread.sleep(1500)  // let artwork arrive
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        val dir = File("build/screens/$size").apply { mkdirs() }
        rule.runOnUiThread {
            val v = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun screens() {
        org.junit.Assume.assumeTrue("run with -Pscreenshots", System.getProperty("nocturne.screenshots") == "true")
        val g = ApplicationProvider.getApplicationContext<NocturneApp>().graph
        rule.waitUntil(60_000) { g.library.state.value.tracks.size > 10 }
        // some listening, so Home's suggestions have something real to go on
        val day = 86_400_000L; val now = System.currentTimeMillis()
        val big = g.library.state.value.albums.maxBy { it.tracks.size }.tracks
        kotlinx.coroutines.runBlocking {
            big.take(4).forEachIndexed { i, t ->
                repeat(if (i < 2) 3 else 2) { k -> g.db.activity().addHistory(listOf(app.nocturne.player.data.HistoryEntity(trackId = t.id, at = now - (k + 1) * day))); g.db.activity().countPlay(t.id) }
            }
            val others = g.library.state.value.tracks.filter { it.album != big.first().album }
            others.take(3).forEach { g.db.activity().like(app.nocturne.player.data.LikeEntity(it.id, now - 60 * day)) }
            g.db.activity().addHistory(listOf(app.nocturne.player.data.HistoryEntity(trackId = big.last().id, at = now - 45 * day)))
        }
        rule.waitUntil(20_000) { g.library.home.value.heavyRotation != null }
        rule.waitForIdle()
        shot("01-home")
        val home = rule.onAllNodes(hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).onFirst()
        g.library.home.value.because.firstOrNull()?.let { home.performScrollToNode(hasText(it.title)); shot("01b-home-because") }
        g.library.home.value.discover?.let { home.performScrollToNode(hasText(it.title)); shot("01c-home-discover") }
        g.library.home.value.forgotten?.let { home.performScrollToNode(hasText(it.title)); shot("01d-home-forgotten") }

        rule.onNodeWithText("New").performClick(); shot("02-new")
        rule.onNodeWithText("Radio").performClick(); shot("03-radio")
        rule.onNodeWithText("Library").performClick(); shot("04-library")
        rule.onNodeWithContentDescription("Search").performClick(); shot("05-search")
        rule.onNode(hasSetTextAction()).performTextInput("huricane"); shot("05b-search-typo")
        rule.onNode(hasSetTextAction()).performTextClearance()

        rule.onNodeWithText("Library").performClick()
        rule.onNodeWithText("Albums").performClick(); shot("06-albums")
        val album = g.library.state.value.albums.maxBy { it.tracks.size }
        rule.onAllNodesWithText(album.name).onFirst().performScrollTo().performClick(); shot("07-album")
        rule.onAllNodesWithText(album.artist).onFirst().performClick(); shot("08-artist")

        // a song in the mini player, then the full player
        val player = rule.activity.let { a -> MainActivity::class.java.getDeclaredField("player").apply { isAccessible = true }.get(a) as PlayerConnection }
        val t = album.tracks.first()
        player.showForTest(PlayerUi(currentId = t.id, isPlaying = true, queue = album.tracks.map { it.id }, durationMs = t.durationMs, upNext = (1 until album.tracks.size).toList()))
        rule.onNodeWithText("Library").performClick(); shot("09-library-mini")
        rule.onAllNodesWithText(t.title).onFirst().performClick(); shot("10-now-playing")
        player.showForTest(PlayerUi(currentId = t.id, isPlaying = false, queue = album.tracks.map { it.id }, durationMs = t.durationMs, upNext = (1 until album.tracks.size).toList())); shot("11-now-playing-paused")
        rule.onNodeWithContentDescription("Playing Next").performClick(); shot("12-queue")
        rule.onNodeWithContentDescription("Lyrics").performClick(); shot("13-lyrics")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "w412dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotLarge : ScreenshotBase("412x915")

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotSmall : ScreenshotBase("360x780")
