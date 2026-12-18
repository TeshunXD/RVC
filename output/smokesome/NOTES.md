# Smokesome
Album: Ascension (track number to be set later).
Source stems: Smokesome by guNy — lead vocals, backing vocals, instrumental (plus all-vocals and the original mix; the all-vocals stem was not used).
Voice: Lil Uzi (400 epochs), converted from the de-echoed lead in pieces of about 20 s (10 s in the pitch-fixed parts); every piece checked (none silent).

| Time | Vocal |
|---|---|
| 0:00 – 0:20.5 | original lead (cutout) |
| 0:20.5 – 0:31.45 | Lil Uzi |
| 0:31.45 – 0:33.2 | original lead (cutout) |
| 0:33.2 – 0:34.25 | Lil Uzi |
| 0:34.25 – 0:36.1 | original lead (cutout) |
| 0:36.1 – 0:53.9 | Lil Uzi (0:36.10 – 0:43.00 pitch-fixed) |
| 0:53.9 – 0:54.5 | original lead (cutout) |
| 0:54.5 – 1:00.45 | Lil Uzi |
| 1:00.45 – 1:01.9 | original lead (cutout) |
| 1:01.9 – 1:30.15 | Lil Uzi (deep syllables in 1:06.7 – 1:15.6 pitch-fixed) |
| 1:30.15 – 1:34.25 | original lead (cutout) |
| 1:34.25 – 1:36.6 | Lil Uzi |
| 1:36.6 – 1:37.29 | original lead (cutout) |
| 1:37.29 – 2:06.5 | Lil Uzi (1:37.29 – 1:57.31 pitch-fixed) |
| 2:06.5 – end | original lead |

Uzi sections (give corrections against these):
- 0:20.5 – 0:31.45
- 0:33.2 – 0:34.25
- 0:36.1 – 0:53.9
- 0:54.5 – 1:00.45
- 1:01.9 – 1:30.15
- 1:34.25 – 1:36.6
- 1:37.29 – 2:06.5

Cutouts kept as the original lead: 0:00 – 0:20.5, 0:31.45 – 0:33.2, 0:34.25 – 0:36.1, 0:53.9 – 0:54.5, 1:00.45 – 1:01.9, 1:30.15 – 1:34.25, 1:36.6 – 1:37.29, and everything after 2:06.5.

Pitch fix (deep parts). The singer's normal register here is about 185 Hz in the verses and 276 – 295 Hz in the hook (song median 183 Hz). Measured pitch of the lead (10 ms steps) found these pitched-down parts inside the Uzi sections, where Uzi followed it and sounded too deep:
- 0:34.2 – 0:42.85: about 139 Hz (110 Hz at 0:42.2 – 0:42.8), the hook melody an octave down. Uzi part 0:36.10 – 0:43.00 (ends in a pause) re-converted +12: now about 275 – 285 Hz (223 Hz on the last note).
- 1:06.7 – 1:15.6 (the part you pointed at): here the lead is a normal voice (about 185 Hz) and an octave-down voice (82 – 98 Hz) trading syllables. Only the deep syllables were replaced with the +12 version (1:06.71 – 1:07.23, 1:07.81 – 1:08.39, 1:09.64 – 1:11.02, 1:11.19 – 1:11.48, 1:12.71 – 1:15.56); the normal syllables stay as they were, since +12 would have put them at about 370 Hz. Now 160 – 200 Hz throughout, no octave jumps. The replaced syllables are 2 dB lower so the stretch sits with the original singer's level.
- 1:37.3 – 1:53.8: about 124 Hz (7 semitones under the verse register), then 1:54.4 – 1:57.3 about 138 Hz. Uzi part 1:37.29 – 1:57.31 (starts in the gap after the cutout, ends in a short gap right before the hook) re-converted +12: now 246 – 248 Hz, then 275 – 278 Hz, running straight into the hook at 276 – 295 Hz. A whole octave keeps the melody in key (a 7-semitone shift would not).
Everything else was already in the normal range and is unchanged. Joins use 30 ms crossfades.

Removed echo goes to backing under model sections only.
Each section matched to the original singer's level (no extra push): +4.9, +3.7, +4.9, +5.4, +5.7, +6.3, +5.3 dB; every 10 s within ±1.2 dB of the original singer. 120 ms crossfades.
Converted vocal fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips on 0.29% of the song). Backing checked too (back_fit.py; no dips needed).
Master: EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat: untouched), then pure gain to -1.0 dBTP (no limiter, no clipper), -13.5 LUFS. MP3 true peak -1.01 dBTP.
The supplied stems already sum to a peak above 0 dBFS (+1.15 dB, true peak about +1.4; they come from a limited master at -11.0 LUFS), so a clean -1 dBTP meant 2.35 dB of gain reduction. That is why it sits about 2.5 dB under the original.

Stems (at the master's gain, -2.35 dB): stem_lead_uzi.flac (final processed Uzi lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
