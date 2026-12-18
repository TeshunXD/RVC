# Laylow
Album: Ascension (track number to be set later).
Source stems: Laylow by GoVanni (prod. Noevdv x Kabe) — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used). All stems line up with the original mix (no offset), 2:45.0 long.
Voice: Lil Uzi (400 epochs), converted from the de-echoed lead in pieces of about 15 – 20 s; every piece checked. Your cutouts use the original lead; Uzi ends at 2:42.3.

| Time | Vocal |
|---|---|
| 0:00 – 0:18.5 | original lead |
| 0:18.5 – 0:29.2 | Lil Uzi |
| 0:29.2 – 0:29.8 | original lead |
| 0:29.8 – 0:42.7 | Lil Uzi |
| 0:42.7 – 0:47.9 | original lead |
| 0:47.9 – 1:11.95 | Lil Uzi |
| 1:11.95 – 1:14.5 | original lead |
| 1:14.5 – 1:15.85 | Lil Uzi |
| 1:15.85 – 1:18.4 | original lead |
| 1:18.4 – 1:19.8 | Lil Uzi |
| 1:19.8 – 1:25.5 | original lead |
| 1:25.5 – 1:27.1 | Lil Uzi |
| 1:27.1 – 1:34.1 | original lead |
| 1:34.1 – 1:44.5 | Lil Uzi |
| 1:44.5 – 1:45.1 | original lead |
| 1:45.1 – 2:42.3 | Lil Uzi |
| 2:42.3 – end | original lead |

Uzi sections (give corrections against these):
- 0:18.5 – 0:29.2
- 0:29.8 – 0:42.7
- 0:47.9 – 1:11.95
- 1:14.5 – 1:15.85
- 1:18.4 – 1:19.8
- 1:25.5 – 1:27.1
- 1:34.1 – 1:44.5
- 1:45.1 – 2:42.3

Pieces redone: the intro line 0:08.15 – 0:09.85 came out silent on its own (and with a shifted window), so it was converted joined with the next phrase (0:08.15 – 0:29.5) and spliced in at 0:11.5. Two short words that came out weak were redone with longer windows: 1:18.3 – 1:23.25 (joined with 1:24.95 – 1:30) and 2:02.2 – 2:03.4 (2:02.7 – 2:03.1 is still a little soft). Splices sit in silent gaps, 30 ms crossfades.

Pitch check (deep parts). The original lead is pitch-corrected and sits on about 236 Hz (song median 236 Hz, middle half 211 – 238 Hz, hook notes up to about 265 Hz). Measured pitch (per second and 10 ms steps) found no pitched-down part anywhere: nothing an octave down, and no stretch more than about 6 semitones under the usual note. The lowest notes are short melodic ones at 159 – 177 Hz (phrase ends at 0:53.9 – 0:54.4, 0:55.8 – 0:56.3, 2:09.35 – 2:09.85, 2:11.25 – 2:12.0, and passing notes through the verses), plus a few slides under 150 Hz shorter than 0.15 s (0:21.95, 0:24.8, 1:37.4, 1:40.2). These are part of the melody (the same notes repeat across the verses in key), so nothing was re-converted at +12. The Uzi vocal follows the original pitch everywhere (95% of frames within a semitone, median 235 Hz; no octave jumps — the few octave mismatches in the measurement are high yelps at 2:07.8 and 2:27.8 that the original also sings an octave up).

De-echo: stereo de-echo in 5 pieces (0:07.6 – 0:41.1, 0:39.1 – 1:12.6, 1:10.6 – 1:44.1, 1:42.1 – 2:15.6, 2:13.6 – end), joined with 0.5 s crossfades at 0:40.1, 1:11.6, 1:43.1, 2:14.6. The lead is fairly narrow, so the stereo de-echo kept the voice in the dry part (dry vs lead correlation 0.98 – 0.995 per piece; removed echo about 12 dB under the lead). Removed echo goes to backing under Uzi sections only.

Levels: this lead has a very wide range between the loud hooks and the quiet lines (about 24 dB). The converted voice (and the vocal chain's compressor) evened that out, which left the quiet lines up to 10 dB too loud next to the hooks. So the Uzi vocal's slow level contour (0.5 s) was brought back to the original lead's, and single words that were more than 4 dB off were pulled back. Then each section was matched to the original singer's level and pushed +2 dB (Uzi sounded low at an exact match): +7.9, +8.0, +8.1, +8.4, +8.2 dB. Per 10 s and per 2 s windows, everything is within 3 dB of original singer +2 dB (10 s windows within -0.3/+0.6 dB). 120 ms crossfades.
Converted vocal fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips on 2.7% of the song, deepest -7.7 dB for a few ms). Backing checked too (back_fit.py; no dips needed).
Master: EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat: untouched), then pure gain to -1.0 dBTP (no limiter, no clipper), -11.8 LUFS. MP3 true peak -1.0 dBTP.
The supplied stems already sum to a peak above 0 dBFS (+2.45 dB, true peak about +2.6; they come from a limited master at -7.9 LUFS), so a clean -1 dBTP meant 4.0 dB of gain reduction. That is why it sits about 4 dB under the original.

Stems (at the master's gain, -4.01 dB): stem_lead_uzi.flac (final processed lead: Uzi sections + original lead in the gaps), stem_backing.flac (backing + removed echo), stem_inst.flac.
