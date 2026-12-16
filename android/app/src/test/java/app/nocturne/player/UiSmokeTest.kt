package app.nocturne.player

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class TestApp : NocturneApp() {
    override fun onCreate() { app.nocturne.player.playback.PlayerConnection.connect = false; WorkManagerTestInitHelper.initializeTestWorkManager(this); super.onCreate() }
}

/** Launches the real app (real catalog from the network, real database) and walks through the main screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class UiSmokeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @OptIn(ExperimentalTestApi::class)
    @Test fun mainScreens() {
        val g = ApplicationProvider.getApplicationContext<NocturneApp>().graph
        // the catalog arrives from the network on first start
        rule.waitUntil(60_000) { g.library.state.value.tracks.size > 10 }
        rule.waitForIdle()
        rule.onNodeWithText("Good", substring = true).assertExists()
        // some album from the library is on Home (which ones depends on the catalog of the day)
        val album = g.library.state.value.albums.map { it.name }.first { rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }

        rule.onNodeWithContentDescription("Search").performClick()
        // search for a song that's in today's catalog
        val song = g.library.state.value.tracks.maxBy { it.title.length }.title
        rule.onNode(hasSetTextAction()).performTextInput(song.take(6))
        rule.waitUntilAtLeastOneExists(hasText(song), 5000)

        rule.onNodeWithText("Library").performClick()
        rule.onAllNodesWithText("Library").onFirst().assertExists()
        rule.onNodeWithText("Albums").performClick()
        rule.onAllNodesWithText(album).onFirst().performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Play").onFirst().assertExists()  // the album page's Play button

        rule.onNodeWithText("New").performClick()
        rule.onAllNodesWithText("New Songs", substring = true).onFirst().assertExists()
        rule.onNodeWithText("Radio").performClick()
        rule.onAllNodesWithText("Station", substring = true).onFirst().assertExists()

        rule.onNodeWithText("Home").performClick()
        rule.onNodeWithContentDescription("Account and settings").performClick()
        rule.onNodeWithText("Lossless audio").assertExists()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Check for updates"))
        rule.onNodeWithText("Check for updates").performClick()
        rule.waitUntil(30_000) { g.updates.state.value.let { it !is app.nocturne.player.update.UpdateState.Checking && it !is app.nocturne.player.update.UpdateState.Idle } }
        println("update check -> " + g.updates.state.value)
    }
}
