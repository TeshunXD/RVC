"""Generic splice: swap converted lead into the dry lead for given sections, build stems and raw mix.

usage: splice2.py WORKDIR conv.wav conv_offset_s start end gain_db [search_s]
Writes lead_final.wav (processed lead), backing_plus.wav (backing + removed echo/reverb), mix_raw.wav.
"""
import sys
import numpy as np
import soundfile as sf
import librosa
import pyloudnorm as pyln

W, conv_path, off, a, b, gain_db = sys.argv[1], sys.argv[2], float(sys.argv[3]), float(sys.argv[4]), float(sys.argv[5]), float(sys.argv[6])
search = float(sys.argv[7]) if len(sys.argv) > 7 else 0.6
SR = 44100


def load(p, n=None):
    y, _ = librosa.load(p, sr=SR, mono=False)
    if y.ndim == 1:
        y = np.stack([y, y])
    if n is not None:
        y = y[:, :n] if y.shape[1] >= n else np.pad(y, ((0, 0), (0, n - y.shape[1])))
    return y


dry = load(f"{W}/dry.wav")
N = dry.shape[1]
conv = np.zeros_like(dry)
c = load(conv_path)
o = int(off * SR)
m = min(c.shape[1], N - o)
conv[:, o:o + m] = c[:, :m]

mono, hop = dry.mean(0), int(0.02 * SR)


def snap(t):
    """Quietest 20 ms window within +/-search s of t."""
    cands = np.arange(t - search, t + search, 0.01)
    e = [float((mono[int(x * SR):int(x * SR) + hop] ** 2).mean()) for x in cands]
    return round(float(cands[int(np.argmin(e))]) + 0.01, 3)


s, e = snap(a), snap(b)
print(f"switch points: {s:.2f}s, {e:.2f}s")

t = np.arange(N) / SR
xf = 0.04
up = np.sin(np.clip((t - (s - xf / 2)) / xf, 0, 1) * np.pi / 2)
down = np.cos(np.clip((t - (e - xf / 2)) / xf, 0, 1) * np.pi / 2)
g_conv = up * down
g_dry = 1 - g_conv  # complementary (fine at quiet switch points)

meter = pyln.Meter(SR)
i, j = int(s * SR), int(e * SR)
print(f"converted vs dry before gain: {meter.integrated_loudness(conv[:, i:j].T) - meter.integrated_loudness(dry[:, i:j].T):+.1f} dB")
lead = dry * g_dry + conv * g_conv * 10 ** (gain_db / 20)
sf.write(f"{W}/lead_spliced.wav", lead.T, SR, subtype="FLOAT")

inst = load(f"{W}/inst.wav", N)
back = load(f"{W}/backing.wav", N) + load(f"{W}/echo.wav", N)
sf.write(f"{W}/backing_plus.wav", back.T, SR, subtype="FLOAT")
print("done")
