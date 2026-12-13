"""Breathe: original lead in given sections, Carti elsewhere, 8D haunting outro. usage: breathe_layout.py WORKDIR rotation_period_s"""
import sys, numpy as np, soundfile as sf, pyloudnorm as pyln
from scipy.signal import fftconvolve, butter, sosfilt
W, period = sys.argv[1], float(sys.argv[2]); sr = 44100; m = pyln.Meter(sr)
r = lambda k: sf.read(f"{W}/{k}.wav", always_2d=True)[0]
carti, o, inst, back, echo = [r(k) for k in ["lead_final", "orig_s", "inst_s", "backing_s", "echo_s"]]
n = min(map(len, [carti, o, inst, back, echo])); carti, o, inst, back, echo = [x[:n] for x in (carti, o, inst, back, echo)]
END = n / sr; t = np.arange(n) / sr; xf = 0.12
def win(a, b, xf=xf):
    up = np.sin(np.clip((t - (a - xf / 2)) / xf, 0, 1) * np.pi / 2)
    dn = np.cos(np.clip((t - (b - xf / 2)) / xf, 0, 1) * np.pi / 2) if b < END else np.ones(n)
    return up * dn
gl = np.clip(win(46.5, 48.2) + win(53.3, 56.5) + win(107.2, END)
            + sum(win(a, b, 0.12) for a, b in [(18.3, 19.8), (61.8, 63.2), (73.3, 77.0), (100.3, 101.9), (23.0, 26.4), (85.1, 88.3), (91.8, 95.2)]), 0, 1); gc = 1 - gl
lead_o = o * 10 ** (1.2 / 20)
i0 = int(107.2 * sr)
def outro8d(x):
    """dark reverb + echo taps + 8D rotation on x[i0:], faded in over 1 s, loudness kept"""
    seg = x[i0:].mean(1)
    L = int(2.8 * sr); ir = np.random.default_rng(7).standard_normal(L) * np.exp(-np.arange(L) / sr * 2.6)
    ir = sosfilt(butter(2, 5000, 'low', fs=sr, output='sos'), ir); ir /= np.sqrt((ir ** 2).sum())
    wet = fftconvolve(seg, ir)[:len(seg)]
    dl = np.zeros_like(seg)
    for d, g in [(0.38, 0.45), (0.76, 0.3), (1.14, 0.18)]:
        k = int(d * sr); dl[k:] += seg[:-k] * g
    mono = seg + 0.55 * wet + 0.6 * dl
    tt = np.arange(len(mono)) / sr; ang = 2 * np.pi * tt / period; pan = np.sin(ang)
    idx = np.arange(len(mono)); itd = 0.00065 * pan * sr
    Lc = np.interp(idx + np.clip(itd, 0, None), idx, mono) * np.sqrt((1 - pan) / 2 + 0.08)
    Rc = np.interp(idx + np.clip(-itd, 0, None), idx, mono) * np.sqrt((1 + pan) / 2 + 0.08)
    rear = (1 - np.cos(ang)) / 2; st = np.stack([Lc, Rc], 1)
    dark = sosfilt(butter(2, 3500, 'low', fs=sr, output='sos'), st, axis=0)
    st = st * (1 - 0.5 * rear[:, None]) + dark * (0.5 * rear[:, None])
    st *= 10 ** ((m.integrated_loudness(x[i0:]) - m.integrated_loudness(st)) / 20)
    fade = np.clip(tt / 1.0, 0, 1)[:, None]
    y = x.copy(); y[i0:] = x[i0:] * (1 - fade) + st * fade
    return y
out = outro8d(lead_o)
lead = out * gl[:, None] + carti * gc[:, None]
lead *= (10 ** ((4 * np.clip((t - 107.2) / 0.5, 0, 1)) / 20))[:, None]  # outro +4 dB
backing = outro8d(back) + echo * gc[:, None]  # backing gets the same 8D outro
sf.write(f"{W}/lead_layout.wav", lead, sr, subtype="FLOAT"); sf.write(f"{W}/backing_layout.wav", backing, sr, subtype="FLOAT")
sf.write(f"{W}/mix_raw.wav", inst + backing + lead, sr, subtype="FLOAT")
print(f"rotation every {period}s; outro vocal-to-beat {m.integrated_loudness(lead[i0:]) - m.integrated_loudness(inst[i0:]):+.1f} dB")
