# My Tekken
Album: Kiss Me In Ink (track 7).
Source stems: "Tekken" (files name no artist) — lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used). All stems line up with the original mix (no offset), 2:17.3 long. The backing stem is about 10 dB under the lead overall.
Voice: Lil Uzi (400 epochs) from 0:13.2, converted from the de-echoed lead in 4 pieces of about 12 – 17 s cut in the quietest gaps. From 1:05.5 to 1:07.9 Uzi and the original lead sing together while the song moves back to the original lead.

| Time | Vocal |
|---|---|
| 0:00 – 0:13.20 | original lead (a short part at 0:01.5 – 0:03.8, then nothing) |
| 0:13.20 – 1:05.50 | Lil Uzi (first word at 0:13.35) |
| 1:05.50 – 1:07.90 | blend: Lil Uzi fades out while the original lead fades in, both heard |
| 1:07.90 – end | original lead (last sung line ends at about 2:02.6) |

Uzi sections (give corrections against these):
- 0:13.20 – 1:05.50 (alone)
- 1:05.50 – 1:07.90 (blend)

The lead sings without a break over 1.5 s from 0:13.35 to 2:02.6. Longest gaps before the blend: 0:27.1 – 0:27.7, 0:28.7 – 0:29.3, 0:51.4 – 0:52.2, 0:52.55 – 0:53.0, 1:04.7 – 1:05.55. Both switch points and the end of the blend fall in gaps.

Blend. It covers exactly one line, the first of the new verse: "How could you say you hate me" (1:05.6 – 1:07.9, words by automatic transcription). The next line ("You been on my mind") is the original alone. Equal-power curves over the full 2.4 s. Original compared with Uzi: about 19 dB under on the first word, 9 dB under at 1:06.1, 1.5 dB under at 1:06.7, level at 1:06.8, 4 dB over at 1:07.1, 10 dB over at 1:07.5. Both clearly heard from about 1:06.0 to 1:07.5. Same octave, same melody (95% of frames within a semitone). Uzi was 5 – 11 ms early here, so he is 8 ms later from 1:05.3 on (moved in the pause); this also stops the low notes of the two voices from cancelling. Level through the blend against the original's own phrasing: from +1.8 to +1.0 dB, no bump over 0.8 dB and no hole. The removed echo leaves the backing as the original comes in, so it is never doubled. No gain ramp was needed after it.

Still the original singer, because it is in the backing stem: short ad-libs in or near the gaps, about 26 dB under full level (the beat is 14 – 17 dB louder there). Clearest: 0:17.8 – 0:19.9, 0:28.6 – 0:29.4, 0:32.1 – 0:32.9, 0:33.6 – 0:33.9, 0:38.5 – 0:38.8, 0:41.8 – 0:42.9, 0:46.6 – 0:46.9, 0:51.5 – 0:51.8, 0:56.8 – 0:57.2, 0:58.3 – 0:58.8, 0:59.7 – 1:00.2, and from 1:07.6 on under the original verse.

Piece edges (converted separately): 0:27.50, 0:40.30, 0:51.95. The blend is inside one piece.

Pieces redone: none, no silent piece.

Pitch check (deep parts), measured in 10 ms steps. The Uzi section sits at about 310 – 370 Hz. Several line ends slide down to about 150 – 180 Hz for a moment (0:14.9, 0:35.3, 0:40.0, 0:46.4, 0:48.0, 0:49.7, 0:51.3, 0:53.9); these are falling notes in one breath, and Uzi follows them, so nothing was re-converted at +12. From 1:05.6 the lead sings about an octave lower (about 155 – 235 Hz, mostly 180) up to about 1:47, then goes back to about 310 Hz. It could be a second singer or the same one singing lower; everything after 1:07.9 is the original anyway. The Uzi vocal follows the original (96% of frames within a semitone).

De-echo: stereo de-echo in 2 pieces (0:11.5 – 0:41.5, 0:39.5 – 1:10.5), joined with a 0.5 s crossfade at 0:40.5. Dry vs lead correlation 0.991 and 0.994; removed echo about 17 – 19 dB under the lead. It goes to backing under the Uzi section only.

Levels: slow level contour (0.5 s) and single syllables more than 4 dB off brought back to the original lead's (mostly "s" sounds that came out too soft, among them "say" at 1:06.7); no made-up sounds to cut. Matched to the original singer's level and pushed +2 dB: +9.1 dB gain. Every 10 s window within 1 dB of original singer +2 dB. 120 ms crossfade at 0:13.2.
Vocal: levelled gently and raised 0.5 dB; the Uzi part is +1.5 dB vs the beat (was -0.6), the original part from 1:07.9 on +3.0 (was +2.1; the beat is thin at 1:08 – 1:20). EQ per voice: both -1 dB at 300 and 700 Hz; Uzi -1 at 1.5 kHz, +0.8 at 3.2 kHz, +0.5 above 9 kHz; original +2.5 at 3 kHz, -3.5 at 6.2 kHz (its "s" sounds are bright). Beat untouched.
Vocal fit: the ceiling was set 1 dB over the plain stems' peak; the vocal dips over 1 dB on 0.09% of the song, deepest -3.1 dB for a few ms.
Master: limiter (scripts/loud_alt.py), -9.5 LUFS (the original is -10.2); reduction 0 dB on most of the song, 1.9 dB at the 95% mark, 4.5 dB at most. True peak -1.0 dBTP; the MP3 is 0.5 dB lower so it also stays at -1.0.

Stems (before the limiter, all at -3.9 dB, they add up to the unlimited mix): stem_lead_uzi.flac (final processed lead: Uzi section, blend, original lead), stem_backing.flac (backing + removed echo), stem_inst.flac.
