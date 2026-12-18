# Diamondz (feat. Misfortune)
Album: Ascension, track 9/11.
Source: Guny - Diamondz ft. Misfortune (Prod. Dreamz). Model: Lil Uzi (LilUziRVC2 400e, converted in pieces).

Rebuilt from the newly supplied stems zip with the Uzi pitch fix. The new zip turned out to be byte-identical to the stems the first version was made from (same lead, backing, instrumental, all-vocals and original mix), so the song timing is unchanged and the Uzi sections stay on the same lyrics. All stems line up with the original mix (no offset), 4:11.6 long.

| Time | Vocal |
|---|---|
| 0:00 – 0:13.8 | Original lead |
| 0:13.8 – 1:32.9 | Lil Uzi |
| 1:32.9 – 2:13.1 | Original lead |
| 2:13.1 – 2:39.1 | Lil Uzi |
| 2:39.1 – 3:19.6 | Original lead |
| 3:19.6 – 3:45.7 | Lil Uzi |
| 3:45.7 – end | Original lead |

De-echo: the lead was de-echoed over the Uzi sections only (+1 s margins), in 5 pieces (0:12.8 – 0:43.8, 0:41.8 – 1:12.8, 1:10.8 – 1:33.9, 2:12.1 – 2:40.1, 3:18.6 – 3:46.7), joined with 0.5 s crossfades. The voice stayed in the dry part (dry vs lead correlation 0.997 – 0.998 per piece; removed echo about 23 dB under the lead). Removed echo goes to backing under Uzi sections only.

Conversion: pieces of about 20 s (0:13.8 – 1:33.4 in 4 pieces, 2:13.0 – 2:39.3 and 3:19.3 – 3:45.8 in one each); none came out silent (every piece 1 – 3 dB above its input, every second checked).

Pitch check (deep parts). In the Uzi sections the lead is pitch-corrected and sits on about 195 Hz (median 193 – 194 Hz in each section, notes from 147 to 219 Hz; the original-lead parts sit higher, around 295 Hz). Measured pitch (per second and 10 ms steps) found these pitched-down bits, where Uzi followed the octave-down voice (95 – 110 Hz):
- 1:28.26 – 1:28.81, 2:34.63 – 2:35.02, 3:40.73 – 3:41.29: the same spot in each hook, a deep voice (about 97 Hz, an octave under the 195 Hz line) on a few syllables between normal ones.
- 1:32.51 – 1:32.86 and 3:45.05 – 3:45.43: phrase-end notes at 110 Hz (an octave under the 220 Hz note).
Only those syllables were replaced with a +12 (octave) conversion, so the key stays the same; the normal syllables around them are unchanged. Now 189 – 222 Hz there, no octave jumps anywhere. Splices sit in the unvoiced gaps, 30 ms crossfades; the replaced syllables are matched to the level of the plain conversion (-1.0 to -2.9 dB).
Not changed: the low notes at 1:01.0 – 1:04.2 (about 131 Hz, 7 semitones under the line). They are sung melody in the singer's normal voice (vowel formants the same as on the 195 Hz notes, not a pitched-down voice) and alternate with 195 Hz notes in the phrase, so raising them an octave would turn the melody upside down. Same for the 147 Hz notes that repeat in every hook. Overall the Uzi vocal follows the original pitch on 96% of frames (within a semitone).

Levels: the lead's loud/quiet range in these sections is small (about 8 dB), and the converted vocal kept it (quiet lines +0.8 dB, loud lines -0.7 dB against the original after the vocal chain; only isolated 50 – 100 ms blips more than 4 dB off), so no contour fix was needed.
Lil Uzi matched to the original singer's level per section, then +3 dB push (+8.2, +7.8, +7.9 dB). Per 10 s and 2 s windows everything is within 3 dB of original singer +3 dB (10 s windows within -1.8/+1.0 dB). 120 ms crossfades.
Vocal fitted around the beat hits in both the model and the original-lead parts, so the mix never peaks higher than the plain stems do (mix_fit.py; short dips on 0.46% of the song).
Backing hits trimmed where backing + beat peaked above the plain stems (back_fit.py, short dips, beat untouched).
Master: EQ-enhanced stems (lead: HP 90, -2 dB @800, +1 dB @3.5k, +1.5 dB shelf above 9k; backing: HP 90, -1 dB @800, +1 dB air; beat: +1 dB air above 10k), then pure gain to -1.0 dBTP (-2.88 dB; no limiter, no clipper), -13.7 LUFS (was -13.7). MP3 true peak -1.05 dBTP.

Stems (at the master's gain, -2.88 dB): lead_layout.flac (final processed lead: Uzi sections + original lead in the gaps), backing_layout.flac (backing + removed echo).
