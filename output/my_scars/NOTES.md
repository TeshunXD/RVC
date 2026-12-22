# My Scars
Album: Kiss Me In Ink (track 2).
Source stems: Scars — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used). All stems line up with the original mix (no offset), 3:09.8 long. The backing stem is very quiet (about 15 dB under the lead).
Voice: Lil Uzi (400 epochs) on the whole lead, converted from the de-echoed lead in 9 pieces of about 20 s cut in the quietest gaps. Cutouts use the original lead; Uzi ends at 3:04.6.

| Time | Vocal |
|---|---|
| 0:00.00 – 0:06.50 | original lead |
| 0:06.50 – 0:11.60 | Lil Uzi |
| 0:11.60 – 0:12.30 | original lead |
| 0:12.30 – 0:18.90 | Lil Uzi |
| 0:18.90 – 0:19.60 | original lead |
| 0:19.60 – 0:26.40 | Lil Uzi |
| 0:26.40 – 0:27.10 | original lead |
| 0:27.10 – 1:10.65 | Lil Uzi |
| 1:10.65 – 1:11.40 | original lead |
| 1:11.40 – 1:18.00 | Lil Uzi |
| 1:18.00 – 1:18.60 | original lead |
| 1:18.60 – 1:25.50 | Lil Uzi |
| 1:25.50 – 1:26.10 | original lead |
| 1:26.10 – 3:04.60 | Lil Uzi |
| 3:04.60 – end | original lead |

Piece edges (converted separately): 0:27.15, 0:47.09, 1:05.51, 1:26.26, 1:47.96, 2:06.21, 2:25.25, 2:45.57.

Pieces redone: none, no silent piece.

Pitch check (deep parts). The lead sits on about 208 Hz (middle half 184 – 218 Hz); the part at 2:07 – 2:33 goes up to about 312 Hz. Measured in 10 ms steps, no pitched-down part anywhere: nothing more than 7 semitones under the usual note for 0.08 s or longer. The lowest notes (about 164 Hz, 0:36 – 1:05 and 1:35 – 2:05) are part of the melody and alternate with 208 Hz, so nothing was re-converted at +12. The Uzi vocal follows the original (98% of frames within a semitone, median 208 Hz, no octave jumps).

De-echo: stereo de-echo in 5 pieces (0:06 – 0:43, 0:41 – 1:18, 1:16 – 1:53, 1:51 – 2:28, 2:26 – end), joined with 0.5 s crossfades at 0:42, 1:17, 1:52, 2:27. Dry vs lead correlation 0.994 – 0.998 per piece; removed echo about 16 dB under the lead. It goes to backing under the Uzi section only.

Levels: a few quiet lines came out too loud (up to +5.4 dB at 2:32 – 2:34), so the slow level contour (0.5 s) was brought back to the original lead's, and syllables more than 4 dB off were pulled back. The conversion also made up short sounds where the lead is nearly silent (clearest at 1:33.7 – 1:33.9 and 2:32.8); 10 such spots, 0.6 s in total, were cut down (scripts/ghostcut.py). Then matched to the original singer's level and pushed +2 dB: +0.4 dB gain. Every 10 s window is within -0.6/+0.5 dB of original singer +2 dB, every 2 s window within 3 dB. 120 ms crossfades.
Vocal forward (scripts/vocal_forward.py): whole vocal levelled gently and raised, now -1.8 dB vs the beat (was -4.4); less box at 300/700 Hz, more presence at 3.2 kHz and air above 9 kHz. Beat untouched. Vocal fitted around the beat hits (dips over 1 dB on 0.21% of the song).
Master (album file): pure gain to -1.0 dBTP, no limiter, -13.2 LUFS.
Loud version (this folder, not the album file): same mix through a limiter (scripts/loud_alt.py), -9.5 LUFS; reduction 0 dB on most of the song, 4.5 dB at most.

Stems (at the master's gain, -0.1 dB): stem_lead_uzi.flac (final processed Uzi lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
