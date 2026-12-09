"""Transparent loudness master: gain, oversampled soft-knee clipper on peaks only, -1 dBTP ceiling.

Everything below the knee is left untouched (no compression, no pumping);
only short peaks above it are rounded off.
usage: master.py in.wav out.wav target_lufs [knee_db_below_ceiling] [ceiling_dbfs]
"""
import sys
import numpy as np
import soundfile as sf
import pyloudnorm as pyln
from scipy.signal import resample_poly

src, dst, target = sys.argv[1], sys.argv[2], float(sys.argv[3])
knee_db = float(sys.argv[4]) if len(sys.argv) > 4 else 3.0
x, sr = sf.read(src, always_2d=True)
ceil_db = float(sys.argv[5]) if len(sys.argv) > 5 else -1.0
ceil = 10 ** (ceil_db / 20)  # sample-peak ceiling (dBFS)
t = ceil * 10 ** (-knee_db / 20)  # clipping starts this far below the ceiling
meter = pyln.Meter(sr)


def clip(y):
    a = np.abs(y)
    over = a > t
    out = y.copy()
    # Smooth curve from t up to the ceiling (asymptotic, never exceeds it).
    out[over] = np.sign(y[over]) * (t + (ceil - t) * np.tanh((a[over] - t) / (ceil - t)))
    return out


def process(gain_db):
    y = resample_poly(x * 10 ** (gain_db / 20), 4, 1, axis=0)
    y = clip(y)
    y = resample_poly(y, 1, 4, axis=0)
    return np.clip(y, -ceil, ceil)  # safety for tiny filter overshoot


# Find the gain that hits the target loudness.
g = target - meter.integrated_loudness(x)
for _ in range(6):
    y = process(g)
    g += target - meter.integrated_loudness(y)
y = process(g)
sf.write(dst, y, sr, subtype="FLOAT")
print(f"gain {g:+.1f} dB, loudness {meter.integrated_loudness(y):.1f} LUFS, "
      f"samples touched {100 * np.mean(np.abs(x * 10 ** (g / 20)) > t):.2f}%")
