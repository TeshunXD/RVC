# Smokesome
Album: Ascension (track number to be set later).
Source stems: Smokesome by guNy — lead vocals, backing vocals, instrumental (plus all-vocals and the original mix; the all-vocals stem was not used).
Model: Lil Uzi (LilUziRVC2 400e), converted from the de-echoed lead in pieces of about 20 s; every piece checked (none silent).

| Time | Vocal |
|---|---|
| 0:00 – 0:12.65 | Original lead (only faint bleed/tails here, no real lead vocal) |
| 0:12.65 – 2:10.10 | Lil Uzi (whole lead) |
| 2:10.10 – end | Original lead (essentially silent) |

Uzi sections (give corrections against these):
- 0:12.65 – 2:10.10

Removed echo goes to backing under model sections only.
Matched to the original singer's level (no extra push): +5.6 dB over the section; per 10 s within ±1.3 dB of the original singer. 120 ms crossfades.
Converted vocal fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips on 0.5% of the section); backing then checked with back_fit.py (no dips needed).
Master: EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat: untouched), then pure gain to -1.0 dBTP (no limiter, no clipper), -13.6 LUFS.
The supplied stems already sum to a peak above 0 dBFS (+1.15 dB, true peak about +1.4; they come from a limited master at -11.0 LUFS), so a clean -1 dBTP meant 2.4 dB of gain reduction. That is why it sits about 2.5 dB under the original.

Stems: stem_lead_uzi.flac (final processed Uzi lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
