# Rain On Me (feat. Luh Juvy)
Album: Ascension (track number to be set later).
Source stems: Rain On Me by Luh Juvy — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used).
Model: Lil Uzi (LilUziRVC2 400e), converted from the de-echoed lead in pieces of about 20 s; every piece checked (none silent, no dropouts).

| Time | Vocal |
|---|---|
| 0:00 – 0:15.3 | Original lead (no lead vocal before 0:15.3) |
| 0:15.3 – 1:36.1 | Lil Uzi |
| 1:36.1 – 1:42.2 | Original lead |
| 1:42.2 – 1:58.0 | Lil Uzi |
| 1:58.0 – end | Original lead |

Uzi sections (give corrections against these):
- 0:15.3 – 1:36.1
- 1:42.2 – 1:58.0

De-echo: the lead stem is very wide in stereo, and the de-echo model read that width as echo (most of the voice landed in the echo part). On the mono-folded lead it found almost no echo (removed part about -64 LUFS), so the mono-folded de-echoed lead was converted. Removed echo goes to backing under model sections only (practically silent here).
Matched to the original singer's level (no extra push): +10.8 dB (0:15.3–1:36.1) and +11.3 dB (1:42.2–1:58.0); per 10 s within -1.1/+0.8 dB of the original singer. 120 ms crossfades.
Converted vocal fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; converted vocal only, short dips on 6.5% / 2.1% of the two Uzi sections, deepest -12.9 dB for a few ms); backing then checked with back_fit.py (no dips needed).
Master: EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat: untouched), then pure gain to -1.0 dBTP (no limiter, no clipper), -10.2 LUFS.
The supplied stems already sum to a peak above 0 dBFS (+1.65 dB, true peak about +1.7; they come from a limited master at -6.6 LUFS), and the Uzi lead adds a little more (mix true peak +2.5), so a clean -1 dBTP meant 3.5 dB of gain reduction. That is why it sits about 3.6 dB under the original.

Stems: stem_lead.flac (final processed lead: Uzi sections + original lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
