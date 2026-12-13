package app.nocturne.player

import androidx.test.core.app.ApplicationProvider
import app.nocturne.player.data.TokenVault
import app.nocturne.player.playback.AudioEffects
import app.nocturne.player.playback.EqSettings
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class EngineUpgradeTest {
    private val original = TokenVault.keyProvider
    @After fun restore() { TokenVault.keyProvider = original }

    @Test fun tokenIsEncryptedAndReadsBack() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        TokenVault.keyProvider = { key }
        val sealed = TokenVault.seal("secret-token-123")
        assertTrue(TokenVault.isSealed(sealed))
        assertFalse(sealed.contains("secret-token-123"))
        assertEquals("secret-token-123", TokenVault.open(sealed))
        // two seals of the same token differ (fresh IV each time)
        assertNotEquals(sealed, TokenVault.seal("secret-token-123"))
    }

    @Test fun oldPlainTokensStillWorkAndForeignOnesAreRejected() {
        TokenVault.keyProvider = { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
        assertEquals("plain-from-2.0", TokenVault.open("plain-from-2.0"))             // saved by an older version
        val other = TokenVault.seal("x")
        TokenVault.keyProvider = { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() } // another phone's key
        assertNull(TokenVault.open(other))
        assertNull(TokenVault.open(null))
    }

    @Test fun equalizerSettingsRoundTripAndEffectsNeverCrash() {
        val s = EqSettings(true, -1, listOf(300, 0, -150, 600, -1500), 400)
        assertEquals(s.levels, EqSettings.decodeLevels(s.encodeLevels()))
        assertEquals(emptyList<Int>(), EqSettings.decodeLevels(null))
        // whether or not this (emulated) phone offers effects, building and applying them must be safe
        val fx = AudioEffects(ApplicationProvider.getApplicationContext())
        fx.apply(s); fx.apply(EqSettings()); fx.release()
    }
}
