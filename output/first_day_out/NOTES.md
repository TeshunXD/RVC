# First Day Out
Album: Halfblood, track 1. Artist: Slicer.
Source stems: First Day Out (Olympian remix) by Herb4K: lead vocals, backing vocals, instrumental, plus all-vocals and the original mix (the all-vocals stem was not used). All stems line up sample-exact with the original mix (lag 0) and are 3:07.45 long.
Model: JAH (520 epochs). It converted the de-echoed lead in 9 pieces of about 19.4 s each. Every piece was checked: none came out silent and none had dropouts (converted level within 1.5 dB of the input in every piece).

| Time | Vocal |
|---|---|
| 0:00 – 0:12.45 | original lead (no lead vocal before 0:12.45) |
| 0:12.45 – 2:27.75 | JAH |
| 2:27.75 – 2:29.7 | original lead (cutout) |
| 2:29.7 – end | JAH |

JAH sections (give corrections against these):
- 0:12.45 – 2:27.75
- 2:29.7 – end (3:07.45)

Cutout kept as the original lead: 2:27.75 – 2:29.7. This is a quiet breathy bit between two phrases (about 20 dB under the vocal). JAH turned it into a full voice about 15 dB louder than the original, so the original stays here.

Pitch check: the original lead is pitch-corrected. Hooks sit at about 220 – 246 Hz (0:12 – 0:50, 1:52 – 2:28, 2:28 – end) and verses at about 146 – 197 Hz (0:50 – 1:52). The song median is 218 Hz. The verse register is about 4 – 5 semitones under the hook, which is the normal rap register, not an octave down. Pitch was measured per second and in 10 ms steps (pyin, 50 – 700 Hz). There is no pitched-down (deep) part:
- The lowest notes are short melodic notes at about 130 Hz, at 1:42 and 1:48 (the same figure repeated), 4 semitones under the verse notes.
- There are a few phrase-end slides under 125 Hz, each under 0.3 s.
An octave up would put these far above his range, so they stay as sung. The JAH vocal follows the original pitch everywhere: there are no octave jumps, and only two blips under 80 ms (0:34.3, 2:19.2) are more than 5 semitones off. No part was re-converted.

De-echo: the lead was de-echoed in stereo in five overlapping pieces of 36 – 39 s (0:12, 0:46, 1:20, 1:54, 2:28), joined with 0.5 s crossfades. The dry part correlates 0.996 with the lead, and the removed echo is about -29 LUFS, so no mono fallback was needed. The removed echo goes to backing, under JAH sections only.

Level: each JAH section was matched to the original singer's level, then pushed +2 dB (gain +9.0 dB on both sections). Measured in 10 s windows, the result is +1.1 to +2.8 dB over the original singer (target +2). One 1 s stretch at 2:27.5 sits at +5.4: the last syllable before the cutout. Crossfades are 120 ms.
Fit: the converted vocal is fitted around the beat hits so the mix never peaks higher than the plain stems do (mix_fit.py, converted vocal only). It dips by more than 1 dB on 5.7% of the song, deepest -10.2 dB for a few ms. The backing was checked too (back_fit.py): three dips of 8 – 10 ms, deepest -4.2 dB at 0:32.56.
Master: built from the EQ-enhanced stems (lead: HP 90, -1 dB @300, +1 dB @3k; backing: HP 90; beat untouched), then brought to -1.0 dBTP with pure gain (no limiter, no clipper). Result: -10.5 LUFS. FLAC true peak -1.0 dBTP. The MP3 is encoded 0.15 dB quieter so its true peak is -1.1 dBTP.
The supplied stems already sum to a peak above 0 dBFS: +0.96 dB, true peak about +1.1, because they come from a limited master at -8.7 LUFS. The JAH lead adds a little more (mix true peak +1.5), so a clean -1 dBTP meant 2.5 dB of gain reduction. That is why the master sits about 1.8 LU under the original.

Stems (at the master's gain, -2.52 dB):
- stem_lead_jah.flac: final processed lead, the JAH sections plus the original lead. One sample at 2:48.9 reaches full scale.
- stem_backing.flac: backing plus the removed echo.
- stem_inst.flac.
