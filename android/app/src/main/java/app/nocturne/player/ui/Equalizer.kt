package app.nocturne.player.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.nocturne.player.data.Prefs
import app.nocturne.player.playback.EqSettings
import kotlinx.coroutines.launch

/** The phone's equalizer and bass boost for Nocturne. Only shown when the phone offers them. */
@Composable
fun EqualizerScreen() {
    val app = LocalApp.current
    val g = app.graph
    val info = g.effects.info
    val s by g.eqSettings.collectAsState(EqSettings())
    val accent = LocalAccent.current
    LargeTitlePage("Equalizer", back = true) {
        if (info == null) {
            item { Text("This phone doesn't let apps use its equalizer.", style = T.body, color = N.sub, modifier = Modifier.padding(20.dp)) }
            return@LargeTitlePage
        }
        item { Toggle("Equalizer", "Shapes the sound of everything Nocturne plays.", s.on) { v -> app.scope.launch { g.prefs.set(Prefs.K.eqOn, v) } } }

        item { Group("Preset") }
        item {
            Setting(if (s.preset in info.presets.indices) info.presets[s.preset] else "Custom", null) {
                var open by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { open = true }, enabled = s.on) { Text("Choose") }
                    DropdownMenu(open, { open = false }, containerColor = N.elev2) {
                        DropdownMenuItem(text = { Text("Flat") }, onClick = {
                            open = false; app.scope.launch { g.prefs.edit { it[Prefs.K.eqPreset] = -1; it[Prefs.K.eqLevels] = EqSettings(levels = info.bandHz.map { 0 }).encodeLevels() } }
                        })
                        info.presets.forEachIndexed { i, name ->
                            DropdownMenuItem(text = { Text(name, color = if (i == s.preset) accent else N.text) }, onClick = {
                                open = false
                                app.scope.launch {
                                    val lv = g.effects.presetLevels(i)
                                    g.prefs.edit { it[Prefs.K.eqPreset] = i; if (lv != null) it[Prefs.K.eqLevels] = EqSettings(levels = lv).encodeLevels() }
                                }
                            })
                        }
                    }
                }
            }
        }

        item { Group("Bands") }
        info.bandHz.forEachIndexed { b, hz ->
            item(key = "band$b") {
                val saved = s.levels.getOrElse(b) { 0 }
                var v by remember(saved) { mutableFloatStateOf(saved.toFloat()) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz", style = T.subhead, color = N.sub, modifier = Modifier.width(64.dp))
                    Slider(v, { v = it }, Modifier.weight(1f), enabled = s.on, valueRange = info.minMb.toFloat()..info.maxMb.toFloat(),
                        onValueChangeFinished = {
                            app.scope.launch {
                                val lv = info.bandHz.indices.map { i -> if (i == b) v.toInt() else s.levels.getOrElse(i) { 0 } }
                                g.prefs.edit { it[Prefs.K.eqPreset] = -1; it[Prefs.K.eqLevels] = EqSettings(levels = lv).encodeLevels() }
                            }
                        },
                        colors = SliderDefaults.colors(thumbColor = androidx.compose.ui.graphics.Color.White, activeTrackColor = accent, inactiveTrackColor = N.elev3))
                    Text("%+.0f dB".format(v / 100f), style = T.footnote, color = N.sub, modifier = Modifier.width(52.dp).padding(start = 8.dp))
                }
            }
        }

        if (info.bass) {
            item { Group("Bass boost") }
            item {
                var v by remember(s.bass) { mutableFloatStateOf(s.bass.toFloat()) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Slider(v, { v = it }, Modifier.weight(1f), enabled = s.on, valueRange = 0f..1000f,
                        onValueChangeFinished = { app.scope.launch { g.prefs.set(Prefs.K.bassBoost, v.toInt()) } },
                        colors = SliderDefaults.colors(thumbColor = androidx.compose.ui.graphics.Color.White, activeTrackColor = accent, inactiveTrackColor = N.elev3))
                    Text(if (v < 1) "Off" else "${(v / 10).toInt()}%", style = T.footnote, color = N.sub, modifier = Modifier.width(52.dp).padding(start = 8.dp))
                }
            }
        }
        item { Text("Uses your phone's built-in audio effects. Sound Check still keeps every song at the same loudness.", style = T.footnote, color = N.sub, modifier = Modifier.padding(20.dp)) }
    }
}
