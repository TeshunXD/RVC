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

class EngineUpgradePureTest {
    @org.junit.Test fun lyricsOffsetAndWordTimings() {
        val l = app.nocturne.player.ui.Lrc.parse("[offset:+500]\n[00:10.00]<00:10.00>Know <00:10.40>you <00:11.00>from\n[00:12.50]plain line")
        org.junit.Assert.assertTrue(l.synced)
        org.junit.Assert.assertEquals(9_500L, l.lines[0].at)                     // offset brings it 0.5 s sooner
        org.junit.Assert.assertEquals("Know you from", l.lines[0].text)        // no <mm:ss> codes in the text
        org.junit.Assert.assertEquals(listOf(9_500L, 9_900L, 10_500L), l.lines[0].words.map { it.first })
        org.junit.Assert.assertEquals(listOf("Know ", "you ", "from"), l.lines[0].words.map { it.second })
        org.junit.Assert.assertTrue(l.lines[1].words.isEmpty())
        org.junit.Assert.assertEquals(12_000L, l.lines[1].at)
    }

    @org.junit.Test fun qualityLabelReadsTheStream() {
        val Q = app.nocturne.player.playback.Items
        org.junit.Assert.assertEquals("FLAC · 24-bit · 48 kHz", Q.qualityLabel("audio/flac", 48000, androidx.media3.common.C.ENCODING_PCM_24BIT, -1))
        org.junit.Assert.assertEquals("MP3 · 320 kbps · 44.1 kHz", Q.qualityLabel("audio/mpeg", 44100, -1, 320_000))
        org.junit.Assert.assertEquals("FLAC · 16-bit · 44.1 kHz", Q.qualityLabel("audio/flac", 44100, androidx.media3.common.C.ENCODING_PCM_16BIT, 900_000))
        org.junit.Assert.assertNull(Q.qualityLabel("video/avc", 0, -1, -1))
    }

    @org.junit.Test fun autoplayPicksRelatedSongsFirst() {
        fun t(id: String, artist: String, album: String, feat: String? = null, genre: String? = null) =
            app.nocturne.player.data.TrackEntity(id, id, id, artist, feat, album, false, 1000, "https://x/$id", null, null, null, "catalog", null, null, genre, 0, null, null)
        val cur = t("now", "teshun", "Halftone", feat = "Saint Nyk")
        val all = listOf(cur, t("a", "teshun", "Other"), t("b", "Saint Nyk", "X"), t("c", "Slicer", "Halftone"), t("d", "Zed", "Z"), t("queued", "teshun", "Q"))
        val picks = app.nocturne.player.playback.Autoplay.suggest(cur, all, exclude = setOf("queued"), plays = { if (it == "d") 9 else 0 }, n = 4, seed = 1)
        org.junit.Assert.assertEquals(setOf("a", "b"), picks.take(2).toSet())   // same artist / featured artist
        org.junit.Assert.assertEquals("c", picks[2])                            // same album
        org.junit.Assert.assertEquals("d", picks[3])                            // then most played
        org.junit.Assert.assertFalse("queued" in picks || "now" in picks)
    }
}
