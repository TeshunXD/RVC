# My, I Wonder
Album: Kiss Me In Ink (track 5).
Source stems: wonder (prod. noevdv) by Ajay Izzany — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used). All stems line up with the original mix (no offset), 3:24.4 long. The backing stem is about 9 dB under the lead overall.
Voice: Lil Uzi (400 epochs) on the whole lead, converted from the de-echoed lead in 13 pieces of up to about 21 s cut in the quietest gaps.

| Time | Vocal |
|---|---|
| 0:00 – 0:01.20 | no lead vocal |
| 0:01.20 – 3:14.00 | Lil Uzi (last sung line ends at 3:12.4) |
| 3:14.00 – end | no lead vocal; the outro voice is in the backing stem and stays the original singer |

Uzi sections (give corrections against these):
- 0:01.20 – 0:11.65 (opening lines)
- 0:11.65 – 0:43.85 (very quiet, about 14 dB under the beat in the original too)
- 0:43.85 – 3:14.00

Still the original singer, because it is in the backing stem: the outro at about 3:13 – 3:21 (as loud as the lead) and a short line at 0:39.0 – 0:39.9. A faint leftover of the outro in the lead stem (3:20.0 – 3:21.3) was left as it is.

Piece edges (converted separately): 0:12.4, 0:26.1, 0:43.85, 1:00.34, 1:20.08, 1:37.57, 1:55.71, 2:16.69, 2:35.08, 2:52.90.

Pieces redone: 0:06.5 – 0:08.7 came out nearly silent (23 dB under the input) and was converted again together with the next line; fine now.

Pitch check (deep parts), measured in 10 ms steps. Verses about 165 – 250 Hz, hook lines up to 276 Hz, the high part at 1:55 – 2:38 about 370 – 495 Hz. No pitched-down section and no deeper second singer. A few single rough syllables drop to about 90 – 112 Hz; there Uzi went deep, so these were re-converted at +12 and spliced in the gaps around them (30 ms crossfades): 1:15.93 – 1:16.15, 1:25.10 – 1:25.43, 2:50.26 – 2:50.50, 2:54.25 – 2:54.70, 3:04.58 – 3:05.79. They now sit at about 180 – 224 Hz like the notes next to them. The Uzi vocal follows the original (94 – 97% of frames within a semitone from 0:43.85 on).

De-echo: stereo de-echo in 6 pieces (0:00 – 0:36, 0:34 – 1:10, 1:08 – 1:44, 1:42 – 2:18, 2:16 – 2:52, 2:50 – end), joined with 0.5 s crossfades at 0:35, 1:09, 1:43, 2:17, 2:51; per-piece gain changes of the tool undone. Dry vs lead correlation 0.94 – 0.96 per piece: lower than on the other songs because this vocal has a lot of echo (about 9 dB under the lead). The removed echo goes to backing under the Uzi sections, so the echo tails after the lines are still the original singer's.

Levels: slow level contour (0.5 s) and single syllables more than 4 dB off brought back to the original lead's (the quiet part at 0:12 – 0:44 came out 10 – 20 dB too loud before this); 8 made-up sounds cut (0.25 s in total). Matched to the original singer's level and pushed +2 dB: +11.0, +6.0 and +10.7 dB gain. Every 10 s window within 1.7 dB of original singer +2 dB. 120 ms crossfades.
Vocal: levelled gently, no extra raise since the original vocal is already loud; now +1.1 dB vs the beat (was -0.9). EQ: -1 dB at 300 Hz, -2 at 700, +2.5 at 3.2 kHz, +2 above 9 kHz. Beat untouched.
Vocal fit: the ceiling was set 2 dB over the plain stems' peak, because at the usual ceiling the vocal dipped too much (over 1 dB on 3.2% of the song, deepest -10.4 dB). Now over 1 dB on 0.11%, deepest -5.0 dB.
Master: limiter (scripts/loud_alt.py), -9.5 LUFS (the original is -8.3); reduction 0 dB on most of the song, 1.6 dB at the 95% mark, 4.4 dB at most. True peak -1.0 dBTP; the MP3 is 0.1 dB lower so it also stays at -1.0.

Stems (before the limiter, all at -5.8 dB, they add up to the unlimited mix): stem_lead_uzi.flac (final processed Uzi lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
