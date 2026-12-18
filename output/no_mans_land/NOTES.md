# No Man's Land
Source: DWHITE - NO MANS LAND. Model: Lil Uzi (LilUziRVC2 400e), converted in ~30 s pieces (scripts/chunkconv.py); every piece at normal level.

| Time | Vocal |
|---|---|
| 0:00 – 0:14.8 | Original lead |
| 0:14.8 – 1:12.0 | Lil Uzi |
| 1:12.0 – 1:28.1 | Original lead |
| 1:28.1 – 2:55.4 | Lil Uzi |
| 2:55.4 – end | Original lead |

De-echo OK (echo -24.1 vs dry -13.6 LUFS); removed echo goes to backing under Uzi sections only.
Uzi matched to the original singer's level (+8.1 / +8.3 dB). 120 ms crossfades.
Converted vocals fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips).
Master: EQ-enhanced stems (lead: HP 90, -1.5 dB @1.2k, +1.5 dB @5k, +1 dB air; backing: HP 90, -1 dB @1.2k, +1 dB air; beat: +1.5 dB @300 (warmth)), then pure gain to -1.0 dBTP (no limiter, no clipper), -13.6 LUFS (was -14.8).
