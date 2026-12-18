# Left 4 Dead
Source: Dwhite - LEFT 4 DEAD. Album: Ascension, track 4. Model: Lil Uzi (LilUziRVC2 400e), converted from the de-echoed lead, piece by piece; every piece at normal level.

Lil Uzi: 0:20.0-0:21.8, 0:22.7-0:48.0, 0:58.7-1:01.6, 1:03.4-1:06.5, 1:08.0-1:11.3, 1:12.3-1:16.3, 1:17.6-1:28.9,
1:29.8-1:32.8, 1:41.9-1:53.0, 1:53.9-2:04.9, 2:14.1-2:28.2, 2:40.3-3:00.9, 3:03.5-3:07.7, 3:08.3-3:10.0, 3:10.7-3:31.3.
Original lead (OG, not de-echoed) everywhere else. Removed echo (-20.0 vs dry -14.0 LUFS) goes to backing under Uzi sections.
Uzi matched to the original singer's level in every section, then +3 dB push. 120 ms crossfades.
Vocal fitted around the beat hits in both the model and the original-lead parts, so the mix never peaks higher than the plain stems do (mix_fit.py; short dips, beat untouched).
Backing hits trimmed where backing + beat peaked above the plain stems (back_fit.py, short dips, beat untouched).
Master: EQ-enhanced stems (lead: HP 90, -2 dB @600, +2 dB @5k; backing: HP 90, -1.5 dB @600, +1 dB @5k; beat: -1 dB @280), then pure gain to -1.0 dBTP (no limiter, no clipper), -11.2 LUFS (was -11.2; unchanged, the true peak is set by vocal + beat, not the backing).
