# My 4Core <3
Album: Kiss Me In Ink (track 4). Files are named "My 4Core" because "<" is not allowed in Windows file names; the title tag is "My 4Core <3".
Source stems: 4door (kaizzr) by yobryy — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the supplied stems, not a separated mix; the all-vocals stem was not used). All stems line up with the original mix (no offset), 1:54.7 long. The backing stem is very quiet (about 16 dB under the lead).
Voice: Lil Uzi (400 epochs) on the whole lead, converted from the de-echoed lead in 5 pieces of about 14 – 19 s cut in the quietest gaps.

| Time | Vocal |
|---|---|
| 0:00 – 0:06.30 | no lead vocal |
| 0:06.30 – 0:57.30 | Lil Uzi |
| 0:57.30 – 1:03.60 | no lead vocal |
| 1:03.60 – 1:39.90 | Lil Uzi |
| 1:39.90 – end | no lead vocal |

Uzi sections (give corrections against these):
- 0:06.30 – 0:57.30
- 1:03.60 – 1:39.90

Piece edges (converted separately): 0:25.11, 0:42.88, 1:22.43.

Pieces redone: none, no silent piece.

Pitch check (deep parts). One register all song: about 164 Hz (middle half 147 – 184 Hz), measured in 10 ms steps. Nothing more than 7 semitones under the usual note, no octave-down part and no deeper second singer found, so nothing was re-converted at +12. The Uzi vocal follows the original (96% of frames within a semitone, median 164 Hz, no octave jumps).

De-echo: stereo de-echo in 3 pieces (0:00 – 0:38, 0:36 – 1:16, 1:14 – 1:43), joined with 0.5 s crossfades at 0:37 and 1:15. Dry vs lead correlation 0.998; removed echo about 24 dB under the lead. It goes to backing under the Uzi sections only.

Levels: slow level contour (0.5 s) and single syllables more than 4 dB off brought back to the original lead's (mostly "s" sounds that came out too soft); no made-up sounds to cut. Matched to the original singer's level and pushed +2 dB: +5.8 and +5.6 dB gain. Every 10 s window within 0.3 dB of original singer +2 dB, every 2 s window within 3 dB. 120 ms crossfades.
Vocal forward: levelled gently and raised, now -2.0 dB vs the beat (was -4.5). EQ: -1 dB at 300 Hz, -2 at 700, +2.5 at 3.2 kHz, +1 above 9 kHz (less air than on track 3, this vocal is already brighter). Beat untouched.
Vocal fit: dips over 1 dB on 0.06% of the song, deepest -3.0 dB; the ceiling did not need raising.
Master: limiter (scripts/loud_alt.py), -9.8 LUFS (the original is -11.2). Backed off slightly from the album's -9.5 to keep the limiter light: reduction 0.1 dB on most of the song, 3.0 dB at the 95% mark, 5.2 dB at most. True peak -1.0 dBTP; the MP3 is 0.25 dB lower so it also stays at -1.0 or below.

Stems (before the limiter, all at -3.1 dB, they add up to the unlimited mix): stem_lead_uzi.flac (final processed Uzi lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
