"""Merge two songs with a cinematic transition.

Song A's last TR seconds: low-pass sweep + growing reverb wash; a noise riser swells over the same span;
a short silence ("breath"), then a sub-boom impact lands exactly on song B's first downbeat.
usage: transition.py A.wav B.wav out.wav [TR=6] [gap=0.3]
"""
import sys
import numpy as np
import soundfile as sf
import librosa
from scipy.signal import butter, sosfilt, fftconvolve

A, B, OUT = sys.argv[1], sys.argv[2], sys.argv[3]
TR = float(sys.argv[4]) if len(sys.argv) > 4 else 6.0
GAP = float(sys.argv[5]) if len(sys.argv) > 5 else 0.3
sr = 44100
a, _ = sf.read(A, always_2d=True)
b, _ = sf.read(B, always_2d=True)

# Song B's drop: strongest onset in its first 5 s.
bm = librosa.resample(b.mean(1), orig_sr=sr, target_sr=22050)
env = librosa.onset.onset_strength(y=bm, sr=22050)
times = librosa.times_like(env, sr=22050)
mask = (times > 1.0) & (times < 5.0)
drop = float(times[mask][np.argmax(env[mask])])
print(f"Breathe drop detected at {drop:.2f}s")

n_tr = int(TR * sr)
i_tr = len(a) - n_tr
tail = a[i_tr:]
x = np.linspace(0, 1, n_tr)[:, None]

# 1) Low-pass sweep: blend between statically filtered copies, cutoff falling 18 kHz -> 250 Hz.
cuts = [18000, 7000, 3000, 1200, 550, 250]
filt = [sosfilt(butter(4, c, 'low', fs=sr, output='sos'), tail, axis=0) for c in cuts]
pos = (x[:, 0] ** 1.3) * (len(cuts) - 1)
lo = np.floor(pos).astype(int).clip(0, len(cuts) - 2)
fr = (pos - lo)[:, None]
swept = np.zeros_like(tail)
for k in range(len(cuts) - 1):
    sel = lo == k
    swept[sel] = filt[k][sel] * (1 - fr[sel]) + filt[k + 1][sel] * fr[sel]

# 2) Reverb wash (4 s dark hall), wet grows over the transition and rings past the end.
L = int(4.0 * sr)
rng = np.random.default_rng(11)
ir = rng.standard_normal((L, 2)) * np.exp(-np.arange(L) / sr * 1.8)[:, None]
ir = sosfilt(butter(2, 4500, 'low', fs=sr, output='sos'), ir, axis=0)
ir /= np.sqrt((ir ** 2).sum(0))
send = tail * (x ** 1.5)
wet = np.stack([fftconvolve(send[:, c], ir[:, c]) for c in range(2)], 1)
wet *= 0.35

dry_gain = np.cos(x * np.pi / 2) ** 0.6  # dry fades out over the transition
a_out = np.concatenate([a[:i_tr], swept * dry_gain])

# 3) Riser: band-passed noise whose centre rises 300 Hz -> 6 kHz, swelling into the gap.
noise = rng.standard_normal((n_tr, 2))
bands = [300, 700, 1500, 3000, 6000]
nb = [sosfilt(butter(2, [f / 1.6, min(f * 1.6, 20000)], 'band', fs=sr, output='sos'), noise, axis=0) for f in bands]
p2 = x[:, 0] * (len(bands) - 1)
l2 = np.floor(p2).astype(int).clip(0, len(bands) - 2)
f2 = (p2 - l2)[:, None]
riser = np.zeros_like(noise)
for k in range(len(bands) - 1):
    sel = l2 == k
    riser[sel] = nb[k][sel] * (1 - f2[sel]) + nb[k + 1][sel] * f2[sel]
riser *= (x ** 2.5) * 10 ** (-14 / 20) / max(1e-9, np.sqrt((riser ** 2).mean()))
riser[-int(0.01 * sr):] *= np.linspace(1, 0, int(0.01 * sr))[:, None]

# Timeline: A ends at E; gap; drop of B lands at E + GAP.
E = len(a)
hit = E + int(GAP * sr)
b_start = hit - int(drop * sr)
total = max(b_start + len(b), E + len(wet))
out = np.zeros((total, 2))
out[:E] += a_out
out[i_tr:i_tr + len(wet)] += wet
out[i_tr:E] += riser
# B's quiet intro fades in under the wash, then full from the drop.
bb = b.copy()
k = int(drop * sr)
bb[:k] *= np.linspace(0, 1, k)[:, None] ** 2
out[b_start:b_start + len(bb)] += bb

# 4) Impact: sub boom (58 -> 32 Hz) + short noise burst through the hall, on the drop.
d = int(2.5 * sr)
tt = np.arange(d) / sr
freq = 32 + 26 * np.exp(-tt * 3)
boom = np.sin(2 * np.pi * np.cumsum(freq) / sr) * np.exp(-tt * 2.2)
burst = rng.standard_normal(d) * np.exp(-tt * 25)
burst = sosfilt(butter(2, 2500, 'low', fs=sr, output='sos'), burst)
bw = fftconvolve(burst, ir[:, 0])[:d]
impact = np.stack([boom, boom], 1) * 0.5 + np.stack([burst + 0.6 * bw, burst + 0.6 * np.roll(bw, 300)], 1) * 0.12
out[hit:hit + d] += impact[:min(d, total - hit)]

sf.write(OUT, out, sr, subtype="FLOAT")
print(f"merged length {total / sr:.1f}s; transition starts {i_tr / sr:.1f}s, impact/Breathe drop at {hit / sr:.2f}s "
      f"({int(hit / sr // 60)}:{hit / sr % 60:04.1f})")
