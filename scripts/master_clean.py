"""Clean master: pure gain to a -1.0 dBTP true peak. No limiter, no clipper.
usage: master_clean.py in.wav out.wav"""
import sys, numpy as np, soundfile as sf, pyloudnorm as pl
from scipy.signal import resample_poly
x, r = sf.read(sys.argv[1], always_2d=True)
tp = 20 * np.log10(np.abs(resample_poly(x, 4, 1, axis=0)).max())
g = -1.0 - tp; y = x * 10 ** (g / 20)
sf.write(sys.argv[2], y, r, subtype="FLOAT")
print(f"true peak {tp:+.1f} -> gain {g:+.1f} dB, loudness {pl.Meter(r).integrated_loudness(y):.1f} LUFS, peak -1.0 dBTP, nothing clipped")
