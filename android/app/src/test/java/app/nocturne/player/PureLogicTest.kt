package app.nocturne.player

import app.nocturne.player.data.Account
import app.nocturne.player.data.Catalog
import app.nocturne.player.data.Overrides
import app.nocturne.player.playback.Items
import app.nocturne.player.ui.Lrc
import app.nocturne.player.update.Release
import app.nocturne.player.update.UpdateManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class) // org.json needs the Android runtime
class PureLogicTest {
    private val sha = "a".repeat(64)
    private val manifestUrl = "https://nocturne.example/updates/latest.json"

    @Test fun parsesUpdateManifest() {
        val r = Release.parse("""{"versionName":"2.1.0","versionCode":20100,"url":"releases/nocturne-2.1.0.apk","size":123,"sha256":"${sha.uppercase()}","notes":"- New","minSdk":24,"channel":"stable"}""", manifestUrl)
        assertEquals(20100, r.versionCode)
        assertEquals("https://nocturne.example/updates/releases/nocturne-2.1.0.apk", r.url)
        assertEquals(sha, r.sha256) // lower-cased
        assertEquals(123L, r.size)
    }

    @Test fun rejectsBadManifests() {
        assertThrows(IllegalArgumentException::class.java) { Release.parse("""{"versionName":"2","versionCode":2,"url":"a.apk","sha256":"xyz"}""", manifestUrl) }
        assertThrows(IllegalArgumentException::class.java) { Release.parse("""{"versionName":"2","versionCode":2,"url":"http://insecure/a.apk","sha256":"$sha"}""", manifestUrl) }
        assertThrows(Exception::class.java) { Release.parse("""{"versionName":"2"}""", manifestUrl) }
    }

    @Test fun releaseSurvivesWorkerRoundTrip() {
        val r = Release("2.0.1", 20001, "https://x/y.apk", 5, sha, "notes\nmore", 24, "stable", null)
        assertEquals(r, UpdateManager.fromJson(UpdateManager.toJson(r)))
    }

    @Test fun comparesVersions() {
        assertTrue(UpdateManager.compareVersions("2.0.10", "2.0.9") > 0)
        assertEquals(0, UpdateManager.compareVersions("2.0", "2.0.0"))
        assertTrue(UpdateManager.compareVersions("1.9.9", "2.0.0") < 0)
    }

    @Test fun sha256OfFile() {
        val f = File.createTempFile("nocturne", ".bin").apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", UpdateManager.sha256(f))
    }

    @Test fun catalogKeepsVersionedUrls() {
        val base = "https://raw.example/refs/heads/main/player/library.json"
        assertEquals("https://raw.example/refs/heads/main/Music/Halfblood/First%20Day%20Out.mp3?v=9a95c18c49",
            Catalog.abs("../Music/Halfblood/First Day Out.mp3?v=9a95c18c49", base))
        assertEquals("https://raw.example/refs/heads/main/player/albums/Halfblood.jpg", Catalog.abs("albums/Halfblood.jpg", base))
        assertNull(Catalog.abs(null, base))
        assertEquals("https://raw.example/refs/heads/main/player/albums/Red%20Cells.jpg", Catalog.abs("albums/Red%20Cells.jpg", base))
    }

    @Test fun parsesTheRealLibrary() {
        val f = listOf(File("../player/library.json"), File("../../player/library.json")).first { it.exists() }
        val p = Catalog.parse(f.readText(), "https://raw.example/b/player/library.json")
        assertTrue(p.tracks.size > 10)
        assertTrue(p.tracks.all { it.uri.startsWith("https://") && "?v=" in it.uri })
        assertTrue(p.tracks.any { it.losslessUri?.contains(".flac?v=") == true })
        assertEquals(p.tracks.size, p.tracks.map { it.id }.toSet().size)
        assertNotNull(p.api)
        assertTrue(p.tracks.none { it.artist.contains("Choz1n", true) })
    }

    @Test fun mergeKeepsBothSides() {
        val a = JSONObject("""{"liked":[{"id":"x","at":"2024-01-01T00:00:00Z"}],"playlists":[{"id":"p","name":"P","trackIds":["1","2"]}],"plays":{"x":3},"history":[],"favArtists":["A"],"fxPresets":[1]}""")
        val b = JSONObject("""{"liked":[{"id":"y","at":"2024-02-01T00:00:00Z"}],"playlists":[{"id":"p","name":"P","trackIds":["2","3"]},{"id":"q","name":"Q","trackIds":[]}],"plays":{"x":1,"y":2},"favArtists":["B"]}""")
        val m = Account.merge(a, b)
        assertEquals(2, m.getJSONArray("liked").length())
        val p = (0 until m.getJSONArray("playlists").length()).map { m.getJSONArray("playlists").getJSONObject(it) }
        assertEquals(2, p.size)
        assertEquals(listOf("1", "2", "3"), p.first { it.getString("id") == "p" }.getJSONArray("trackIds").let { t -> (0 until t.length()).map { t.getString(it) } })
        assertEquals(3, m.getJSONObject("plays").getInt("x"))
        assertEquals(2, m.getJSONObject("plays").getInt("y"))
        assertEquals(JSONArray(listOf("A", "B")).toString(), m.getJSONArray("favArtists").toString())
        assertTrue(m.has("fxPresets")) // website-only fields survive
    }

    @Test fun parsesLrc() {
        val l = Lrc.parse("[ti:Song]\n[00:12.32]First line\n[01:02.5][01:30.00]Chorus\n\n[00:00.00]")
        assertTrue(l.synced)
        assertEquals(listOf(0L, 12320L, 62500L, 90000L), l.lines.map { it.at })
        assertEquals("Chorus", l.lines[2].text)
        val plain = Lrc.parse("one\ntwo")
        assertFalse(plain.synced)
        assertEquals(listOf("one", "two"), plain.lines.map { it.text })
        assertTrue(Lrc.parse(null).lines.isEmpty())
    }

    @Test fun soundCheckGain() {
        assertEquals(1f, Items.gainFor(-20.0, true), 0f)      // quieter than target: never boosted past full
        assertEquals(0.5f, Items.gainFor(-8.0, true), 0.01f)   // 6 dB louder -> half
        assertEquals(1f, Items.gainFor(-8.0, false), 0f)
        assertEquals(1f, Items.gainFor(null, true), 0f)
    }

    @Test fun overrides() {
        val o = Overrides.parse("""{"lyrics":{"a":"[00:01.00]hi"},"hidden":["b"]}""")
        assertEquals("[00:01.00]hi", o.lyrics["a"])
        assertTrue("b" in o.hidden)
        assertEquals(Overrides(), Overrides.parse("not json"))
    }
}
