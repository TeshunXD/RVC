# Deja Vu (feat. Saint Nyk): AI voice conversion

| Time | Lead vocal |
|---|---|
| 0:00 – 1:13.3 | Original lead |
| 1:13.3 – 2:27.1 | Carti model (pbc-norm-session, 250e) |
| 2:27.1 – end | Original lead |

Requested switch points were 1:13.5 and 2:26.5. 1:13.3 is the gap just before;
at 2:26.5 the singer is mid-word, so the switch waits for the gap at 2:27.1 (40 ms crossfades).

## Processing
1. Lead de-echo/de-reverb: MelBand Roformer De-Reverb-Echo V2 (overlap 2).
   The removed echo/reverb is mixed into the backing vocals (`stem_backing_plus_removed_echo.flac`).
2. Conversion on the dry lead: rmvpe, pitch 0, index rate 0.8, protect 0.2; +4.2 dB to match the original level.
3. Whole lead: high-pass 90 Hz, -2.5 dB @ 280 Hz, +3 dB @ 3.2 kHz, +2 dB shelf @ 9 kHz, 3.5:1 compressor.
   Both sections sit 1.5 dB further forward over the beat than the original song's vocal.
4. Master (`scripts/master.py`): peak-only soft clipper, no limiter. -8.6 LUFS (same as the
   original song), loudness range 2.3 LU (original 2.1), true peak -0.5 dB. FLAC 24-bit.

## Edits
- Carti section +1.5 dB louder.
- Lead vocal muted 1:15.8-1:16.4 (20 ms fades); beat and backing untouched.
