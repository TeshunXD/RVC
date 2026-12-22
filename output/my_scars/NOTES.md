# My Scars
Album: Kiss Me In Ink (track 2).
Source stems: Scars — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used). All stems line up with the original mix (no offset), 3:09.8 long. The backing stem is very quiet (about 15 dB under the lead).
Voice: Lil Uzi (400 epochs) on the whole lead, converted from the de-echoed lead in 9 pieces of about 20 s cut in the quietest gaps. No timestamps given yet, so there are no cutouts.

| Time | Vocal |
|---|---|
| 0:00 – 0:06.85 | no vocal (intro) |
| 0:06.85 – 3:04.9 | Lil Uzi |
| 3:04.9 – end | original lead (only the fading echo tail, no words) |

Uzi sections (give corrections against these; the vocal never pauses longer than 1.5 s, so it is one section):
- 0:06.85 – 3:04.9

Piece edges (converted separately): 0:27.15, 0:47.09, 1:05.51, 1:26.26, 1:47.96, 2:06.21, 2:25.25, 2:45.57.

Pieces redone: none, no silent piece.

Pitch check (deep parts). The lead sits on about 208 Hz (middle half 184 – 218 Hz); the part at 2:07 – 2:33 goes up to about 312 Hz. Measured in 10 ms steps, no pitched-down part anywhere: nothing more than 7 semitones under the usual note for 0.08 s or longer. The lowest notes (about 164 Hz, 0:36 – 1:05 and 1:35 – 2:05) are part of the melody and alternate with 208 Hz, so nothing was re-converted at +12. The Uzi vocal follows the original (98% of frames within a semitone, median 208 Hz, no octave jumps).

De-echo: stereo de-echo in 5 pieces (0:06 – 0:43, 0:41 – 1:18, 1:16 – 1:53, 1:51 – 2:28, 2:26 – end), joined with 0.5 s crossfades at 0:42, 1:17, 1:52, 2:27. Dry vs lead correlation 0.994 – 0.998 per piece; removed echo about 16 dB under the lead. It goes to backing under the Uzi section only.

Levels: a few quiet lines came out too loud (up to +5.4 dB at 2:32 – 2:34), so the slow level contour (0.5 s) was brought back to the original lead's, and syllables more than 4 dB off were pulled back. The conversion also made up short sounds where the lead is nearly silent (clearest at 1:33.7 – 1:33.9 and 2:32.8); 10 such spots, 0.6 s in total, were cut down (scripts/ghostcut.py). Then matched to the original singer's level and pushed +2 dB: +0.4 dB gain. Every 10 s window is within -0.6/+0.5 dB of original singer +2 dB, every 2 s window within 3 dB. 120 ms crossfades.
Converted vocal fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py; vocal dips on 0.05% of the song, deepest -8.0 dB for a few ms). Backing checked too (back_fit.py; no dips needed).
Master: EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat: untouched), then pure gain to -1.0 dBTP (no limiter, no clipper), -13.5 LUFS (original mix: -14.2 LUFS). MP3 true peak -1.0 dBTP.

Stems (at the master's gain, +0.41 dB): stem_lead_uzi.flac (final processed Uzi lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
