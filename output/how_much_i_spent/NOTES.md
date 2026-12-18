# How Much I Spent
Source: TopConniver - How Much I Spent. Album: Ascension, track 5. Model: Lil Uzi (LilUziRVC2 400e), converted in ~30 s pieces; every piece at normal level.

| Time | Vocal |
|---|---|
| 0:00 – 0:12.9 | Original lead |
| 0:12.9 – 0:33.9 | Lil Uzi |
| 0:33.9 – 0:34.5 | Original lead |
| 0:34.5 – 2:02.1 | Lil Uzi |
| 2:02.1 – end | Original lead |

De-echo clean (echo -29.2 vs dry -10.7 LUFS); removed echo goes to backing under Uzi sections only.
Uzi matched to the original singer's level (+11.5 / +11.7 dB). 120 ms crossfades.
Converted vocals fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips).
Master: EQ-enhanced stems (lead: HP 90, -2 dB @1.2k, +2 dB @5.5k, +1 dB air; backing: HP 90, -1.5 dB @1.2k, +1.5 dB shelf above 8k; beat: +1.5 dB @300 (warmth)), then pure gain to -1.0 dBTP (no limiter, no clipper), -12.9 LUFS (was -15.1).
