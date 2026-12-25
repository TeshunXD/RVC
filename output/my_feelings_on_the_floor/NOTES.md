# My, Feelings on the Floor
Album: Kiss Me In Ink (track 8).
Title from the line "Before you came in my life, there was broken feelings on the floor" (1:00, words by automatic transcription).
Source stems: "I just want to know" (files name no artist) — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used). All stems line up with the original mix (no offset), 2:45.1 long. The backing stem is about 11 dB under the lead overall.
Voice: Lil Uzi (400 epochs) from 0:29.3 to 2:15.0, converted from the de-echoed lead in 7 pieces of about 7 – 20 s cut in the quietest gaps. Uzi ends at 2:15.0 for now (more cutouts may come).

| Time | Vocal |
|---|---|
| 0:00 – 0:29.30 | no lead vocal in the lead stem (only quiet original vocals in the backing stem) |
| 0:29.30 – 2:15.00 | Lil Uzi (first word at 0:29.4) |
| 2:15.00 – end | original lead: only the last 0.1 s of the final word, then beat alone |

Uzi sections (give corrections against these):
- 0:29.30 – 2:15.00

Gaps over 1.5 s in the lead: 1:06.0 – 1:07.7 and 1:34.9 – 1:36.5; next longest 1:42.0 – 1:43.45, 1:49.5 – 1:50.1, 0:34.6 – 0:35.15, 0:49.6 – 0:50.15, 2:04.5 – 2:05.1. The switch at 0:29.3 falls in silence; the one at 2:15.0 falls in the fade of the last word (lead already about 10 dB down), no word is cut.

Still the original singer, because it is in the backing stem: quiet vocals through the intro (0:02 – 0:28) and under the hooks. Clearest: 0:07.3 – 0:09.3, 0:14.5 – 0:16.3, 0:31.0 – 0:31.8, 0:46.0 – 0:47.0, 0:59.3 – 1:00.0, 1:46.0 – 1:47.0, 2:01.0 – 2:02.0, 2:14.8 – 2:15.0 (the last five are in the short breaks where the beat drops out, so they are as loud as the beat there).

Piece edges (converted separately): 0:46.28, 1:06.10 / 1:07.50, 1:24.48, 1:35.00 / 1:36.35, 1:43.15, 1:57.51.

Pieces redone: no silent piece. The same short "know" ending almost disappeared in two places, so it was replaced from a second conversion: 1:59.22 – 1:59.31 and 2:14.23 – 2:14.31.

Pitch check (10 ms steps, two trackers, pyin and RMVPE). One register and one singer for the whole Uzi section, median 195 Hz (middle half 175 – 208 Hz, top about 260 Hz). By part: hooks 0:29 – 0:59 and 1:43 – 2:15 about 196 Hz, verse 0:59 – 1:35 about 195 Hz, bridge 1:36 – 1:42 about 179 Hz. Main notes G3, F3, A#3, G#3, D#3: Eb major / C minor notes (the beat alone measures closest to F minor, which shares nearly all of them). Lead 1.4 cents flat of standard tuning, beat 1 cent flat.
No pitched-down, octave-down or very high part, so nothing was shifted. Lowest notes: "baby" at 0:43.1, 0:58.1, 1:58.1 and 2:13.1 (about 118 Hz for 0.15 s, a fourth under the note before it) and short dips to 70 – 115 Hz inside consonants; Uzi does the same and they were left as sung.

| Uzi vs original | Raw conversion | Final vocal |
|---|---|---|
| within a semitone (RMVPE / pyin) | 99.6 / 99.5% | 99.4 / 99.6% |
| within 30 cents | 96.9 / 93.8% | 96.9 / 93.8% |
| median offset | +0.1 / 0.0 cents | +0.1 / 0.0 cents |
| octave errors | 0 | 0 |
| voicing lost | 0.2 / 2.1% | 0.2 / 3.9% |

136 syllables checked: none more than 30 cents off (90% within 4 cents), no wrong stretch over 60 ms, no warbling note confirmed by both trackers. Only one tracker saw some wobble on three short syllables (0:50.2, 0:50.7, 1:50.2). Left over: a rough 0.07 s onset at 0:41.36, about as rough in the original.

De-echo: stereo de-echo in 3 pieces (0:28.3 – 1:05, 1:03 – 1:41, 1:39 – 2:16.5), joined with 0.5 s crossfades at 1:04 and 1:40. Dry vs lead correlation 0.999, 0.996, 0.999; removed echo about 17 dB under the lead. It goes to backing under the Uzi section only.

Levels: slow level contour (0.5 s) and single syllables more than 4 dB off brought back to the original lead's (mostly "s" sounds that came out 10 – 14 dB too soft); no made-up sounds to cut. Matched to the original singer's level and pushed +2 dB: +5.8 dB gain. Every 10 s window within 0.8 dB of original singer +2 dB. 120 ms crossfades.
Vocal: levelled gently, no extra raise since the original vocal is already loud; now +0.3 dB vs the beat (was -1.7). EQ: -1 dB at 300 Hz, -2 at 700, +2.5 at 3.2 kHz, +1 above 9 kHz (as on tracks 4 and 6; tone lands closest to My 4Core). Beat untouched.
Vocal fit: the ceiling was set 1.5 dB over the plain stems' peak, because at the usual ceiling one dip reached -9.8 dB. Now over 1 dB on 0.04%, deepest -2.2 dB.
Master: limiter (scripts/loud_alt.py), -10.0 LUFS (the original is -12.6). Backed off slightly from the album's -9.5 to keep the limiter light: reduction 0 dB on most of the song, 3.0 dB at the 95% mark, 5.6 dB at most. True peak -1.0 dBTP; the MP3 is 0.1 dB lower so it also stays at -1.0.

Stems (before the limiter, all at -2.25 dB, they add up to the unlimited mix): stem_lead_uzi.flac (final processed lead: Uzi section + original lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
