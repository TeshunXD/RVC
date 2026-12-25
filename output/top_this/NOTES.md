# Top This
Album: Kiss Me In Ink (track 6).
Source stems: POT by Lil Gotit — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used). All stems line up with the original mix (no offset), 3:04.2 long. The backing stem is about 10 dB under the lead overall.
Voice: Lil Uzi (400 epochs) from 0:03.4 to 2:47.1, converted from the de-echoed lead in 9 pieces of about 14 – 21 s cut in the quietest gaps. Cutout uses the original lead; Uzi ends at 2:47.1 for now (more cutouts to come).

| Time | Vocal |
|---|---|
| 0:00.00 – 0:03.40 | original lead (short low talking, 0:01.8 – 0:03.3) |
| 0:03.40 – 2:47.10 | Lil Uzi |
| 2:47.10 – end | original lead (echo of the last word, then the quiet outro voice) |

Uzi sections (give corrections against these):
- 0:03.40 – 2:47.10

The lead sings without a break over 1.5 s from 0:03.5 to 2:47.1. Longest gaps: 0:04.80 – 0:05.30, 0:19.25 – 0:19.85, 0:22.90 – 0:23.35, 1:00.95 – 1:01.60, 1:29.60 – 1:30.20, 2:10.65 – 2:11.25, 2:14.30 – 2:15.05, 2:36.40 – 2:37.00, 2:40.05 – 2:40.50. Both switch points fall in gaps.

Still the original singer, because it is in the backing stem: short ad-libs, mostly under a second and in the gaps between lines. Clearest: 0:02.8 – 0:03.6, 0:38.2 – 0:38.8, 0:43.2 – 0:43.8, 1:01.0 – 1:01.5, 1:33.2 – 1:33.5, 1:48.5 – 1:49.0, 1:51.8 – 1:52.8, 1:55.8 – 1:56.0, 2:03.0 – 2:03.8, 2:40.0 – 2:40.5.

Piece edges (converted separately): 0:19.30, 0:38.58, 0:57.62, 1:18.93, 1:33.37, 1:52.39, 2:10.91, 2:29.53.

Pieces redone: no silent piece. One syllable at 2:07.0 – 2:07.2 had its overtones too strong and read about two octaves high, so it was replaced from a second conversion (2:06.85 – 2:07.35, 30 ms crossfades).

Pitch check (deep parts). One register for the whole Uzi section: about 181 Hz (150 – 200 Hz), measured in 10 ms steps. No pitched-down part and no deeper second singer, so nothing was re-converted at +12. The low talking before 0:03.4 (about 100 – 130 Hz) is in the original part. The Uzi vocal follows the original (97% of frames within a semitone, median 181 Hz).

De-echo: stereo de-echo in 5 pieces (0:02 – 0:36, 0:34 – 1:10, 1:08 – 1:43, 1:41 – 2:17, 2:15 – 2:49), joined with 0.5 s crossfades at 0:35, 1:09, 1:42, 2:16; per-piece gain changes of the tool (0.5 – 3.7 dB) undone. Dry vs lead correlation 0.997 – 0.998; removed echo about 23 dB under the lead. It goes to backing under the Uzi section only.

Levels: slow level contour (0.5 s) and single syllables more than 4 dB off brought back to the original lead's (mostly "s" sounds that came out too soft); no made-up sounds to cut. Matched to the original singer's level and pushed +2 dB: +5.6 dB gain. Every 10 s window within 0.8 dB of original singer +2 dB, every 2 s window within 3 dB. 120 ms crossfades.
Vocal forward: levelled gently and raised, now -1.9 dB vs the beat (was -5.9). EQ: -1 dB at 300 Hz, -2 at 700, +2.5 at 3.2 kHz, +1 above 9 kHz (as on track 4). Beat untouched.
Vocal fit: the ceiling was set 1.5 dB over the plain stems' peak, because at the usual ceiling the vocal dipped too much (over 1 dB on 7.0% of the song). Now over 1 dB on 0.75%, deepest -6.9 dB for a few ms.
Master: limiter (scripts/loud_alt.py), -10.1 LUFS (the original is -10.5). Backed off slightly from the album's -9.5 to keep the limiter light: reduction 0.3 dB on most of the song, 2.8 dB at the 95% mark, 4.4 dB at most. True peak -1.0 dBTP; the MP3 is 0.25 dB lower so it also stays at -1.0 or below.

Stems (before the limiter, all at -3.5 dB, they add up to the unlimited mix): stem_lead_uzi.flac (final processed lead: Uzi section + original lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
