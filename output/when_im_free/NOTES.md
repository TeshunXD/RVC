# When I'm Free
Album: Ascension (track number to be set later).
Source stems: When I'm Free by SAKY (feat. swimcoach, Xela1) — lead vocals, backing vocals, instrumental, plus the original mix.
Model: Lil Uzi (LilUziRVC2 400e), converted from the de-echoed lead in pieces of about 20 s (10 s in the pitch-fixed part); every piece checked.

| Time | Vocal |
|---|---|
| 0:00 – 0:07.95 | original lead |
| 0:07.95 – 0:25.35 | Lil Uzi |
| 0:25.35 – 0:26.10 | original lead (cutout) |
| 0:26.10 – 1:15.90 | Lil Uzi |
| 1:15.90 – 1:16.30 | original lead (cutout) |
| 1:16.30 – 2:05.35 | Lil Uzi (1:41.69 – 2:03.70 pitch-fixed, see below) |
| 2:05.35 – 2:07.05 | original lead |
| 2:07.05 – 2:11.00 | Lil Uzi |
| 2:11.00 – 2:12.35 | original lead |
| 2:12.35 – 2:18.30 | Lil Uzi |
| 2:18.30 – 2:19.00 | original lead (cutout) |
| 2:19.00 – 2:38.30 | Lil Uzi |
| 2:38.30 – end | original lead |

Uzi sections (give corrections against these):
- 0:07.95 – 0:25.35
- 0:26.10 – 1:15.90
- 1:16.30 – 2:05.35
- 2:07.05 – 2:11.00
- 2:12.35 – 2:18.30
- 2:19.00 – 2:38.30

Cutouts kept as the original lead: 0:00 – 0:07.9, 0:25.35 – 0:26.1, 1:15.9 – 1:16.3, 2:18.3 – 2:19.0, and everything after 2:38.3.

Pitch fix: 1:41.6 – ~2:04 the original vocal is pitched down an octave (about 139 Hz at 1:42 – 1:47 and 93 – 117 Hz at 1:47 – 2:03, against about 210 – 235 Hz in the rest of the song), so Uzi followed it and sounded an octave low. That span (measured exactly as 1:41.69 – 2:03.70; it starts in a consonant gap and ends in a pause) was converted again +12 semitones so he sings in his normal range, and spliced in with 30 ms crossfades. Per-second pitch of the Uzi vocal there is now about 185 – 235 Hz at 1:47 – 2:03 and about 276 Hz at 1:42 – 1:47. A +7 shift would have put 1:42 – 1:47 nearer 208 Hz, but it moves the melody out of key with the beat (key fit 0.90 at the octave vs -0.23 at +7), so a whole octave is used throughout. 2:04 – 2:16 was already in the normal range and is unchanged.

Removed echo goes to backing under model sections only.
Each section matched to the original singer's level (no extra push): +1.7, +1.8, +3.0, -1.3, +1.2, +2.9 dB. 120 ms crossfades.
Converted vocal fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips on 0.64% of the song). Backing hits checked too (back_fit.py; no trimming needed).
Master: EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat: untouched), then pure gain to -1.0 dBTP (no limiter, no clipper), -12.8 LUFS. MP3 true peak -1.02 dBTP.
The supplied stems already sum to a peak above 0 dBFS (+0.56 dB; they come from a limited master, which is -10.8 LUFS), so getting a clean -1 dBTP meant 1.7 dB of gain reduction. That is why it sits about 2 dB under the original.

Stems (at the master's gain, -1.73 dB): stem_lead_uzi.flac (final processed Uzi lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
