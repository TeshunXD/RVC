# Rain On Me (feat. Luh Juvy)
Album: Ascension (track number to be set later).
Source stems: Rain On Me by Luh Juvy — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used).
Model: Lil Uzi (LilUziRVC2 400e), converted from the de-echoed lead in pieces of about 20 s; every piece checked (none silent, no dropouts).

| Time | Vocal |
|---|---|
| 0:00 – 0:15.3 | original lead (no lead vocal before 0:15.3) |
| 0:15.3 – 0:23.1 | Lil Uzi |
| 0:23.1 – 0:23.6 | original lead (cutout) |
| 0:23.6 – 0:25.0 | Lil Uzi |
| 0:25.0 – 0:25.5 | original lead (cutout) |
| 0:25.5 – 0:27.0 | Lil Uzi |
| 0:27.0 – 0:27.45 | original lead (cutout) |
| 0:27.45 – 1:36.1 | Lil Uzi |
| 1:36.1 – 1:42.2 | original lead |
| 1:42.2 – 1:43.9 | Lil Uzi |
| 1:43.9 – 1:44.2 | original lead (cutout) |
| 1:44.2 – 1:58.0 | Lil Uzi |
| 1:58.0 – end | original lead |

Uzi sections (give corrections against these):
- 0:15.3 – 0:23.1
- 0:23.6 – 0:25.0
- 0:25.5 – 0:27.0
- 0:27.45 – 1:36.1
- 1:42.2 – 1:43.9
- 1:44.2 – 1:58.0

Cutouts kept as the original lead: 0:23.1 – 0:23.6, 0:25.0 – 0:25.5, 0:27.0 – 0:27.45 and 1:43.9 – 1:44.2.

Pitch check: the original lead is pitch-corrected and sits almost entirely on about 280 Hz (median 280 Hz for the whole song, middle half 265 – 295 Hz). There is no pitched-down (deep) part anywhere: 0:23 – 0:32 is about 278 – 281 Hz per second, the same as the rest. The lowest spot in the Uzi sections is a short melodic slide at 1:18 (about 209 Hz, sliding to about 150 Hz at the end of the phrase, about 5 semitones under the usual note, under a second); the same kind of lower notes appear in the original lead at 2:09 – 2:19. An octave up would put it far above his range, so it is left as sung. The Uzi vocal follows the original pitch everywhere (no octave jumps), so no part was re-converted.

De-echo: the lead stem is very wide in stereo, and the de-echo model read that width as echo (most of the voice landed in the echo part). On the mono-folded lead it found almost no echo (removed part about -64 LUFS), so the mono-folded de-echoed lead was converted. Removed echo goes to backing under model sections only (practically silent here).
Each Uzi section matched to the original singer's level (no extra push): +10.9, +10.9, +11.9, +11.3 dB; per 10 s within -2.0/+0.9 dB of the original singer (the -2.0 is the last 3.5 s before 1:36.1; a few 1 s stretches at 1:01.5, 1:17.5, 1:32 and 1:33.7 – 1:35 sit about 3 – 3.5 dB under). 120 ms crossfades.
Converted vocal fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips on 2.5% of the song, deepest -12.9 dB for a few ms); backing then checked with back_fit.py (no dips needed).
Master: EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat: untouched), then pure gain to -1.0 dBTP (no limiter, no clipper), -10.2 LUFS. MP3 true peak -1.01 dBTP.
The supplied stems already sum to a peak above 0 dBFS (+1.65 dB, true peak about +1.7; they come from a limited master at -6.6 LUFS), and the Uzi lead adds a little more (mix true peak +2.5), so a clean -1 dBTP meant 3.5 dB of gain reduction. That is why it sits about 3.6 dB under the original.

Stems (at the master's gain, -3.46 dB): stem_lead.flac (final processed lead: Uzi sections + original lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
