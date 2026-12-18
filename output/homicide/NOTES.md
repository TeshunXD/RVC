# Homicide (feat. gage, slicer)
Source stems: Homicide (feat. Playboi Carti). Album: Ascension, track 10. Models: Lil Uzi (LilUziRVC2 400e) and JAH (JAH e520), converted from the de-echoed lead in pieces; every piece checked.

| Time | Vocal |
|---|---|
| 0:00 – 0:26.6 | Original lead |
| 0:26.6 – 1:04.7 | Lil Uzi, with original lead at 0:28.1–0:28.45, 0:29.7–0:30.25, 0:31.3–0:31.6, 0:39.6–0:41.0, 0:43.9–0:44.3, 0:45.4–0:46.05, 0:52.2–0:53.3, 0:54.6–0:55.0, 0:56.25–0:56.55, 0:57.8–0:58.1 |
| 1:04.7 – 1:58.25 | Original lead |
| 1:58.25 – 2:49.8 | JAH |
| 2:49.8 – 3:58.0 | Original lead |
| 3:58.0 – 4:07.8 | Lil Uzi |
| 4:07.8 – end | Original lead |

Removed echo goes to backing under model sections only.
Each model matched to the original singer's level (no extra push). 120 ms crossfades.
Converted vocals: peaks held to the original singer's peak (vocal_peaks.py), then fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips).
Master: EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat: -1 dB @300), then pure gain to -1.0 dBTP (no limiter, no clipper), -11.6 LUFS (was -15.7).
