# When I'm Free
Album: Ascension (track number to be set later).
Source stems: When I'm Free by SAKY (feat. swimcoach, Xela1) — lead vocals, backing vocals, instrumental, plus the original mix.
Model: Lil Uzi (LilUziRVC2 400e), converted from the de-echoed lead in pieces of about 20 s; every piece checked.

| Time | Vocal |
|---|---|
| 0:00 – 0:02.3 | (no lead) |
| 0:02.3 – 2:41.85 | Lil Uzi (whole lead); the short gaps between sections are left as the original lead track, which is silent or near-silent there |
| 2:41.85 – end | (no lead) |

Uzi sections (give corrections against these):
- 0:02.30 – 0:05.80
- 0:07.95 – 2:05.35
- 2:07.05 – 2:11.00
- 2:12.35 – 2:38.75
- 2:40.40 – 2:41.85

Removed echo goes to backing under model sections only.
Each section matched to the original singer's level (no extra push): -3.1, +2.4, -1.3, +2.8, -1.0 dB. 120 ms crossfades.
Converted vocal fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips on 0.6% of the song).
Master: EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat: untouched), then pure gain to -1.0 dBTP (no limiter, no clipper), -12.8 LUFS.
The supplied stems already sum to a peak above 0 dBFS (+0.56 dB; they come from a limited master, which is -10.8 LUFS), so getting a clean -1 dBTP meant 1.7 dB of gain reduction. That is why it sits about 2 dB under the original.

Stems: stem_lead_uzi.flac (final processed Uzi lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
