# My Summer Interlude
Album: Kiss Me In Ink (track 9).
Source stems: "Summer Nights (Interlude)" by Sal Houdini — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used). All stems line up with the original mix (no offset), 2:43.2 long. A full sung song, no talking. The backing stem is about 16 dB under the lead overall.
Voice: Lil Uzi (400 epochs) on the whole lead, converted from the de-echoed lead in 8 pieces of about 9 – 22 s cut in the quietest gaps. No cutouts yet (they may come later).

| Time | Vocal |
|---|---|
| 0:00 – 0:02.20 | no lead vocal |
| 0:02.20 – 2:13.00 | Lil Uzi (first word at 0:02.3, last word fades out at 2:12.6) |
| 2:13.00 – 2:14.85 | no lead vocal |
| 2:14.85 – 2:28.40 | Lil Uzi (outro, "You act nice when I come around" repeated, quiet) |
| 2:28.40 – end | no lead vocal; a soft non-vocal sound left in the lead stem (2:28.7 – 2:34) stays as it was |

Uzi sections (give corrections against these):
- 0:02.20 – 2:13.00
- 2:14.85 – 2:28.40

Gaps over 1.5 s in the lead: only 2:12.1 – 2:15.05. Next longest: 2:17.6 – 2:18.8, 2:19.7 – 2:20.4, 0:03.25 – 0:03.75, 0:23.95 – 0:24.4, 0:02.6 – 0:03.0, 0:29.15 – 0:29.4, 0:35.05 – 0:35.35, 0:43.0 – 0:43.25, 1:45.75 – 1:46.0. All switch points fall in silence.

Not converted, because it is in the backing stem: a long held layer around 250 Hz from about 0:44 on (no words found), 13 – 16 dB under the lead at 1:08 – 1:47. It is as loud as the lead only in the outro (2:12 – 2:32). One short loud spot at 0:20.1 – 0:20.3, about 6 dB under the lead.

Piece edges (converted separately): 0:24.33, 0:43.15, 1:04.76, 1:23.67, 1:45.90, 2:03.68, 2:12.90 / 2:14.80.

Pieces redone: no silent piece. 0:44.43 – 0:52.36 was taken from a second conversion, because a few "s" sounds there came out 10 – 20 dB too soft in the first.

Pitch check (10 ms steps, two trackers, pyin and RMVPE). One singer, nothing shifted. By part: opening 0:02 – 0:24 about 165 – 330 Hz (median 218), 0:24 – 0:43 about 150 – 220 (170), low verse 0:43 – 1:05 about 130 – 165 (147), 1:05 – 1:46 about 165 – 250 (196), low verse 1:46 – 2:13 about 130 – 165 (147), outro 2:15 – 2:28 about 125 – 245 (196). Main notes G3, D3, E3, A3, C3; tuning 1 cent flat of standard.
The two low verses are a low sung melody (D3), not pitched down, so they stay as sung. No octave-down part, no very high part (top about 330 Hz), no second lead singer. Short rough starts of words drop to about 95 – 120 Hz (among them 0:46.1, 0:54.2, 2:15.1, 2:20.5, 2:23.2); Uzi follows them.

| Uzi vs original | Raw conversion | Final vocal |
|---|---|---|
| within a semitone (RMVPE / pyin) | 99.6 / 99.3% | 99.5 / 99.2% |
| within 30 cents | 96.4 / 92.1% | 96.4 / 93.4% |
| median offset | -0.8 / 0.0 cents | -0.8 / 0.0 cents |
| octave errors | 0 | 0 |
| voicing lost | 0.4 / 2.3% | 0.4 / 3.8% |

337 syllables checked: 90% within 8 cents, no wrong stretch over 60 ms. Left over: the 0.07 s creaky end of a word at 0:39.2 has no clear pitch in Uzi (same in both takes); rough 0.08 s onset at 2:20.45 (30 cents off, rough in the original too); slight wobble at 1:28.2 seen by one tracker only.

De-echo: stereo de-echo in 4 pieces (0:01.2 – 0:41, 0:39 – 1:19, 1:17 – 1:57, 1:55 – 2:34.2), joined with 0.5 s crossfades at 0:40, 1:18, 1:56; per-piece gain changes of the tool undone. The vocal is nearly dry already: dry vs lead correlation 0.998 – 1.000, removed echo about 20 dB under the lead. It goes to backing under the Uzi sections only.

Levels: the outro came out about 11 dB too loud and was brought back; slow level contour (0.5 s) and single syllables more than 4 dB off brought back to the original lead's ("s" sounds came out about 8 dB too soft, now about 2 dB under); 5 made-up sounds cut (0.4 s in total: 0:24.1, 0:29.4, 2:19.9, 2:22.7, 2:25.5). Matched to the original singer's level and pushed +2 dB: +9.2 dB gain (+3.1 in the outro). Every 10 s window within 1.1 dB of original singer +2 dB (2.2 dB in the one with the switch to the outro). 120 ms crossfades.
Vocal: levelled gently, no extra raise since the original vocal is already loud; now +2.6 dB vs the beat (was +0.5), outro +0.8 (was -1.2). The outro is 2.6 dB lower than the levelling left it, so it stays quiet as in the original. EQ: -1 dB at 300 Hz, -2 at 700, +2.5 at 3.2 kHz, +1 above 9 kHz (as on tracks 4, 6 and 8). Beat untouched.
Vocal fit: usual ceiling (plain stems' peak); the vocal dips over 1 dB on 0.31% of the song, deepest -5.9 dB for a few ms.
Master: limiter (scripts/loud_alt.py), -9.5 LUFS (the original is -10.7); reduction 0 dB on most of the song, 1.5 dB at the 95% mark, 4.0 dB at most. True peak -1.0 dBTP; the MP3 is 0.1 dB lower so it also stays at -1.0.

Stems (before the limiter, all at -3.8 dB, they add up to the unlimited mix): stem_lead_uzi.flac (final processed lead: Uzi sections + original lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
