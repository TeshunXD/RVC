# Diamondz (feat. Misfortune)
Source: Guny - Diamondz ft. Misfortune (Prod. Dreamz). Model: Lil Uzi (LilUziRVC2 400e, converted in pieces).

| Time | Vocal |
|---|---|
| 0:00 – 0:13.8 | Original lead |
| 0:13.8 – 1:32.9 | Lil Uzi |
| 1:32.9 – 2:13.1 | Original lead |
| 2:13.1 – 2:39.1 | Lil Uzi |
| 2:39.1 – 3:19.6 | Original lead |
| 3:19.6 – 3:45.7 | Lil Uzi |
| 3:45.7 – end | Original lead |

De-echo clean (echo -34.9 vs dry -16.7 LUFS); removed echo goes to backing under Uzi sections only.
Lil Uzi matched to the original singer's level per section, then +3 dB push. 120 ms crossfades.
Vocal fitted around the beat hits in both the model and the original-lead parts, so the mix never peaks higher than the plain stems do (mix_fit.py; short dips, beat untouched).
Backing hits trimmed where backing + beat peaked above the plain stems (back_fit.py, short dips, beat untouched).
Master: EQ-enhanced stems (lead: HP 90, -2 dB @800, +1 dB @3.5k, +1.5 dB shelf above 9k; backing: HP 90, -1 dB @800, +1 dB air; beat: +1 dB air above 10k), then pure gain to -1.0 dBTP (no limiter, no clipper), -13.7 LUFS (was -13.9).
