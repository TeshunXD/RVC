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
import org.robolectric.annotation.GraphicsMode

class TestApp : NocturneApp() {
    override fun onCreate() { app.nocturne.player.playback.PlayerConnection.connect = false; WorkManagerTestInitHelper.initializeTestWorkManager(this); super.onCreate() }
}

/** Launches the real app (real catalog from the network, real database) and walks through the main screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiSmokeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @OptIn(ExperimentalTestApi::class)
    @Test fun mainScreens() {
        val g = ApplicationProvider.getApplicationContext<NocturneApp>().graph
        // the catalog arrives from the network on first start
        rule.waitUntil(60_000) { g.library.state.value.tracks.size > 10 }
        val album = g.library.state.value.albums.first().name
        rule.waitForIdle()
        rule.onNodeWithText("Good", substring = true).assertExists()
        rule.onAllNodesWithText(album).onFirst().assertExists()

        rule.onNodeWithText("Search").performClick()
        rule.onNodeWithText("What do you want to listen to?").performTextInput("Hurricane")
        rule.waitUntilAtLeastOneExists(hasText("Hurricane Katrina"), 5000)

        rule.onNodeWithText("Library").performClick()
        rule.onNodeWithText("Your Library").assertExists()
        rule.onNodeWithText("Albums").performClick()
        rule.onAllNodesWithText(album).onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Play").assertExists()

        rule.onNodeWithText("Discover").performClick()
        rule.onNodeWithText("Daily mix").assertExists()

        rule.onNodeWithText("Home").performClick()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Lossless audio").assertExists()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Check for updates"))
        rule.onNodeWithText("Check for updates").performClick()
        rule.waitUntil(30_000) { g.updates.state.value.let { it !is app.nocturne.player.update.UpdateState.Checking && it !is app.nocturne.player.update.UpdateState.Idle } }
        println("update check -> " + g.updates.state.value)
    }
}
