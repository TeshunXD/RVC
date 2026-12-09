# injury: AI cover (Applio RVC)

AI voice conversion, not the real artists.

## Sections (lead vocal)
| Time | Voice |
|---|---|
| 0:00 – 1:28.8 | Weeknd model (weeknd-v1, 370e) |
| 1:28.8 – 1:59.2 | Carti model (pbc-norm-session, 250e) |
| 1:59.2 – 3:12.3 | Weeknd model |
| 3:12.3 – end | Original lead |

Cut points were moved to the quietest spot within ±0.3 s of the requested times
(1:28.5, 1:59.5, 3:12), with 40 ms crossfades.

## Processing
1. Lead vocal de-echo/de-reverb: MelBand Roformer De-Reverb-Echo V2 (audio-separator, overlap 2).
2. Conversion on the dry lead: f0 rmvpe, pitch 0, index rate 0.8, protect 0.2
   (raised from 0.5 / 0.33 for closer voice likeness). Section gains: Carti +3.2 dB, Weeknd +5.0 dB.
3. Mix = instrumental + backing + converted dry lead + removed echo/reverb stem
   (kept in the original voice), limited to -1 dB, about -8.1 LUFS.
4. Carti section raised +3.5 dB so every converted section sits within 0.5 dB
   of the original lead-to-beat balance (check with `scripts/levels.py`).

## Files
- `injury_AI_cover_mix.mp3` / `.flac`: full mix
- `stem_lead_converted_dry.flac`: spliced converted lead, no echo/reverb
- `stem_lead_echo_reverb_removed.flac`: echo/reverb taken off the original lead

## Vocal strength pass
`stem_lead_converted_processed.flac` = the dry converted lead with:
high-pass 90 Hz, -2.5 dB at 280 Hz (mud), +3 dB at 3.2 kHz (presence),
+2 dB high shelf at 9 kHz (air), compressor 3.5:1 at -20 dB,
then +1.5 dB louder in the mix (`scripts/mix.py`). Converted sections now sit
1.3-1.6 dB further forward over the beat than the original song's lead.

## Master
No brick-wall limiter. `scripts/master.py` raises the mix to -7 LUFS and rounds off only
the short peaks in the top 3 dB with a 4x-oversampled soft clipper; everything below that
is untouched, so the loudness range stays 15.3 LU (original song: 15.5).
Loudness -7.0 LUFS (original song: -6.3), peak about -0.3 dBTP. FLAC is 24-bit.
