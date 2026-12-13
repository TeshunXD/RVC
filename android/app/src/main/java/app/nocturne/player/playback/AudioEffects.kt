package app.nocturne.player.playback

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer

/** What the equalizer is set to. Levels are in millibels (100 = 1 dB), one per band. */
data class EqSettings(val on: Boolean = false, val preset: Int = -1, val levels: List<Int> = emptyList(), val bass: Int = 0) {
    fun encodeLevels() = levels.joinToString(",")
    companion object { fun decodeLevels(s: String?) = s?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList() }
}

/** What this phone's audio effects can do. Null pieces mean the phone doesn't offer them. */
data class EqInfo(val bandHz: List<Int>, val minMb: Int, val maxMb: Int, val presets: List<String>, val bass: Boolean)

/**
 * The phone's own equalizer and bass boost (android.media.audiofx), attached to Nocturne's audio session.
 * The player plays on [sessionId], so these shape exactly what Nocturne plays and nothing else.
 * Some phones offer no effects to apps: then [info] is null and Settings shows no equalizer.
 */
class AudioEffects(ctx: Context) {
    val sessionId: Int = (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).generateAudioSessionId()
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    var info: EqInfo? = null; private set

    init {
        eq = runCatching { Equalizer(0, sessionId) }.getOrNull()
        bass = runCatching { BassBoost(0, sessionId) }.getOrNull()
        info = eq?.let { e ->
            runCatching {
                val r = e.bandLevelRange
                EqInfo(
                    bandHz = (0 until e.numberOfBands).map { b -> e.getCenterFreq(b.toShort()) / 1000 },
                    minMb = r[0].toInt(), maxMb = r[1].toInt(),
                    presets = (0 until e.numberOfPresets).map { p -> e.getPresetName(p.toShort()) },
                    bass = bass?.strengthSupported == true,
                )
            }.getOrNull()
        }
    }

    /** The band levels a preset sets, so the sliders can show them. */
    fun presetLevels(preset: Int): List<Int>? = eq?.let { e ->
        runCatching { e.usePreset(preset.toShort()); (0 until e.numberOfBands).map { e.getBandLevel(it.toShort()).toInt() } }.getOrNull()
    }

    fun apply(s: EqSettings) {
        val i = info ?: return
        eq?.runCatching {
            if (s.preset >= 0 && s.preset < i.presets.size) usePreset(s.preset.toShort())
            else s.levels.take(numberOfBands.toInt()).forEachIndexed { b, mb -> setBandLevel(b.toShort(), mb.coerceIn(i.minMb, i.maxMb).toShort()) }
            enabled = s.on
        }
        bass?.runCatching {
            if (strengthSupported) setStrength(s.bass.coerceIn(0, 1000).toShort())
            enabled = s.on && s.bass > 0
        }
    }

    fun release() { eq?.release(); bass?.release(); eq = null; bass = null }
}
