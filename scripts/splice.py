"""Splice converted lead vocals: weeknd / carti / weeknd / original, then mix."""
import sys
import numpy as np
import soundfile as sf
import librosa

W = sys.argv[1]  # work dir
SR = 44100


def load(p, n=None):
    y, sr = librosa.load(p, sr=SR, mono=False)
    if y.ndim == 1:
        y = np.stack([y, y])
    if n is not None:
        y = y[:, :n] if y.shape[1] >= n else np.pad(y, ((0, 0), (0, n - y.shape[1])))
    return y


dry = load(f"{W}/dry.wav")
N = dry.shape[1]


def placed(path, offset_s):
    """Load a converted slice and place it on the full timeline at offset_s."""
    y = load(path)
    out = np.zeros((2, N), dtype=np.float32)
    o = int(offset_s * SR)
    m = min(y.shape[1], N - o)
    out[:, o:o + m] = y[:, :m]
    return out


weeknd = placed(f"{W}/conv_weeknd.wav", 0.0)
carti = placed(f"{W}/conv_carti.wav", float(sys.argv[2]))

# Snap each boundary to the quietest 20 ms window within +/-0.3 s of the requested time.
mono = dry.mean(0)
hop = int(0.02 * SR)


def snap(t):
    best, bt = 1e9, t
    for c in np.arange(t - 0.3, t + 0.3, 0.01):
        s = mono[int(c * SR):int(c * SR) + hop]
        e = float((s ** 2).mean())
        if e < best:
            best, bt = e, c
    return round(bt + 0.01, 3)


b1, b2, b3 = snap(88.5), snap(119.5), snap(192.0)
print("boundaries (s):", b1, b2, b3)

# Gain envelopes with 40 ms equal-power crossfades.
t = np.arange(N) / SR
xf = 0.04


def ramp(start):
    x = np.clip((t - start) / xf, 0, 1)
    return np.sin(x * np.pi / 2)  # 0 -> 1


def fall(start):
    return np.cos(np.clip((t - start) / xf, 0, 1) * np.pi / 2)  # 1 -> 0


g_w = fall(b1 - xf / 2) + ramp(b2 - xf / 2) * fall(b3 - xf / 2)
g_w = g_w * 10 ** (float(sys.argv[4] if len(sys.argv) > 4 else 0) / 20)  # Weeknd section gain (dB)
g_c = ramp(b1 - xf / 2) * fall(b2 - xf / 2) * 10 ** (float(sys.argv[3]) / 20)  # Carti section gain (dB)
g_o = ramp(b3 - xf / 2)
lead = weeknd * g_w + carti * g_c + dry * g_o

# Report converted vs dry loudness per section (RVC keeps the input's volume envelope).
def rms(x):
    return np.sqrt((x ** 2).mean() + 1e-12)


for src, a, b in [(weeknd, 0, b1), (carti, b1, b2), (weeknd, b2, b3)]:
    i, j = int(a * SR), int(b * SR)
    print(f"section {a:.2f}-{b:.2f}s level dry/converted = {rms(dry[:, i:j]) / rms(src[:, i:j]):.2f}")

sf.write(f"{W}/lead_converted.wav", lead.T, SR)

inst = load(f"{W}/inst.wav", N)
back = load(f"{W}/backing.wav", N)
echo = load(f"{W}/echo.wav", N)
mix = inst + back + lead + echo
sf.write(f"{W}/mix_raw.wav", mix.T, SR, subtype="FLOAT")
peak = np.abs(mix).max()
if peak > 0.98:
    mix *= 0.98 / peak
    print("mix scaled by", round(0.98 / peak, 3))
sf.write(f"{W}/mix.wav", mix.T, SR)
print("done")
