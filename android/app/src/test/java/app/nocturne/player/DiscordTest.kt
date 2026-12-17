package app.nocturne.player

import android.net.Uri
import app.nocturne.player.data.Discord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class DiscordTest {
    /** PKCE S256: base64url(sha256(verifier)) without padding; expected value computed independently with Python's hashlib. */
    @Test fun pkceChallenge() {
        assertEquals("BNa4kVlCSOhihfp2zzmh563AmYs24hcZUteCUDrJsBQ", Discord.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r-wW1gFWjVXjXk"))
    }

    @Test fun randomIsUrlSafeAndLongEnough() {
        val v = Discord.randomUrlSafe(48)
        assertTrue(v.matches(Regex("[A-Za-z0-9_-]{43,128}")))   // RFC 7636: 43-128 unreserved characters
    }

    @Test fun redirectMatchesTheDiscordApp() {
        assertEquals("discord-1583122631429988518:/authorize/callback", Discord.REDIRECT)
        val d = Discord(androidx.test.core.app.ApplicationProvider.getApplicationContext(), app.nocturne.player.data.Prefs(androidx.test.core.app.ApplicationProvider.getApplicationContext()), kotlinx.coroutines.GlobalScope)
        assertTrue(d.isCallback(Uri.parse("discord-1583122631429988518:/authorize/callback?code=x&state=y")))
        assertFalse(d.isCallback(Uri.parse("https://example.com/authorize/callback?code=x")))
    }
}
