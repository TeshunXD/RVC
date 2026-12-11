"""Vocal echo-out transition between two songs, using only the songs' own sounds.

Song A's beat/backing drop out at CUT; A's vocal keeps ringing as tempo-synced echoes into reverb;
song B's own intro rises underneath, B's first downbeat lands after the echoes.
usage: echo_transition.py A_DIR B_mix_raw.wav out.wav CUT_s tempo_bpm [b_start_after_cut_s=0.9]
A_DIR holds lead_layout.wav, inst_s.wav, backing_layout.wav (song A's stems).
"""
import sys
import numpy as np
import soundfile as sf
import librosa
from scipy.signal import butter, sosfilt, fftconvolve

A, Bp, OUT, CUT, BPM = sys.argv[1], sys.argv[2], sys.argv[3], float(sys.argv[4]), float(sys.argv[5])
B_AFTER = float(sys.argv[6]) if len(sys.argv) > 6 else 0.9
FB = float(sys.argv[7]) if len(sys.argv) > 7 else 0.55
REPEATS = int(sys.argv[8]) if len(sys.argv) > 8 else 7
PLAY_TO_END = len(sys.argv) > 9 and sys.argv[9] == 'end'  # beat plays to song A's natural end
sr = 44100
r = lambda p: sf.read(p, always_2d=True)[0]
voc, inst, back = r(f"{A}/lead_layout.wav"), r(f"{A}/inst_s.wav"), r(f"{A}/backing_layout.wav")
n = min(map(len, [voc, inst, back])); voc, inst, back = voc[:n], inst[:n], back[:n]
b = r(Bp)
c = int(CUT * sr)

# Beat + backing: full until CUT, then a quick 0.25 s fade with a short room tail so it doesn't just vanish.
f = int(0.25 * sr)
bed = inst + back
if PLAY_TO_END:
    bed_out = bed.copy(); c_beat = n
else:
    bed_out = bed[:c + f].copy()
    bed_out[c:] *= np.cos(np.linspace(0, np.pi / 2, f))[:, None]; c_beat = c

# Vocal: dry until CUT (+ its natural end), then echoes. Send ramps up over the last 1.5 s of the phrase,
# so mostly the final words repeat.
beat = 60 / BPM
delay = int(2 * beat * sr)  # half-note echo
send_start = c - int(1.5 * sr)
send = np.zeros(n); send[send_start:c] = np.linspace(0, 1, c - send_start) ** 1.5
send[c:c + int(0.4 * sr)] = 1  # catch the phrase tail
src = voc * send[:, None]
tail_len = int((REPEATS * 2 * 60 / BPM + 8) * sr)
echo = np.zeros((len(src) + tail_len, 2))
fb, rep = FB, src.copy()
lp = butter(2, 3800, 'low', fs=sr, output='sos')
for k in range(1, REPEATS + 1):
    rep = sosfilt(lp, rep, axis=0) * fb   # each repeat darker and softer
    off = k * delay
    side = np.array([1.0, 0.6]) if k % 2 else np.array([0.6, 1.0])  # ping-pong
    echo[off:off + len(rep)] += rep * side
# Reverb on the echoes.
L = int(6.0 * sr)
rng = np.random.default_rng(5)
ir = rng.standard_normal((L, 2)) * np.exp(-np.arange(L) / sr * 1.1)[:, None]
ir = sosfilt(butter(2, 5000, 'low', fs=sr, output='sos'), ir, axis=0); ir /= np.sqrt((ir ** 2).sum(0))
wet = np.stack([fftconvolve(echo[:, i], ir[:, i])[:len(echo)] for i in range(2)], 1)
fx = echo * 0.9 + wet * 0.5

voc_dry = voc if PLAY_TO_END else voc[:c + int(0.4 * sr)]

# Song B: starts B_AFTER s after CUT; its quiet intro rises under the echoes.
b_off = (c_beat if PLAY_TO_END else c) + int(B_AFTER * sr)
total = max(b_off + len(b), len(fx))
out = np.zeros((total, 2))
out[:len(bed_out)] += bed_out
out[:len(voc_dry)] += voc_dry
# Echo tail ducks smoothly as B's beat arrives (~2.55 s into B).
bm = librosa.resample(b.mean(1), orig_sr=sr, target_sr=22050)
env = librosa.onset.onset_strength(y=bm, sr=22050); tms = librosa.times_like(env, sr=22050)
msk = (tms > 1) & (tms < 5); drop = float(tms[msk][np.argmax(env[msk])])
d_at = b_off + int(drop * sr)
duck = np.ones(len(fx)); i0 = d_at - int(0.5 * sr)
if i0 < len(fx):
    duck[i0:] = np.clip(1 - (np.arange(len(fx) - i0) / (2.0 * sr)), 0.2, 1)
out[:len(fx)] += fx * duck[:, None]
out[b_off:b_off + len(b)] += b
sf.write(OUT, out, sr, subtype="FLOAT")
t = lambda s: f"{int(s // 60)}:{s % 60:04.1f}"
print(f"beat drops out {t(CUT)}, Breathe starts {t(b_off / sr)}, Breathe drop {t(d_at / sr)}, length {t(total / sr)}")
