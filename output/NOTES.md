# injury: AI cover (Applio RVC)

AI voice conversion, not the real artists.

## Sections (lead vocal)
| Time | Voice |
|---|---|
| 0:00 – 1:28.8 | Weeknd model (HUTWEEKNDV2, 200e) |
| 1:28.8 – 1:59.2 | Carti model (pbc-norm-session, 250e) |
| 1:59.2 – 3:12.3 | Weeknd model |
| 3:12.3 – end | Original lead |

Cut points were moved to the quietest spot within ±0.3 s of the requested times
(1:28.5, 1:59.5, 3:12), with 40 ms crossfades.

## Processing
1. Lead vocal de-echo/de-reverb: MelBand Roformer De-Reverb-Echo V2 (audio-separator, overlap 2).
2. Conversion on the dry lead: f0 rmvpe, pitch 0, index rate 0.5, protect 0.33.
3. Mix = instrumental + backing + converted dry lead + removed echo/reverb stem
   (kept in the original voice), limited to -1 dB, about -8.1 LUFS.
4. Carti section raised +3.5 dB so every converted section sits within 0.5 dB
   of the original lead-to-beat balance (check with `scripts/levels.py`).

## Files
- `injury_AI_cover_mix.mp3` / `.flac`: full mix
- `stem_lead_converted_dry.flac`: spliced converted lead, no echo/reverb
- `stem_lead_echo_reverb_removed.flac`: echo/reverb taken off the original lead
