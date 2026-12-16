"""stitch.py WORKDIR H : join de-echo halves (a: 0..H+5, b: H-5..end) with a crossfade around H"""
import sys, glob, numpy as np, soundfile as sf, pyloudnorm as pl
W, H = sys.argv[1], float(sys.argv[2]); r = 44100
L, _ = sf.read(f'{W}/lead.wav', always_2d=True); n = len(L); t = np.arange(n) / r
w = (np.sin(np.clip((t - (H - 2)) / 4, 0, 1) * np.pi / 2) ** 2)[:, None]
for k, o in [('(dry)', 'dry.wav'), ('(No dry)', 'echo.wav')]:
    a, _ = sf.read(glob.glob(f'{W}/dea/*{k}*')[0], always_2d=True); b, _ = sf.read(glob.glob(f'{W}/deb/*{k}*')[0], always_2d=True)
    A = np.zeros((n, 2)); A[:min(len(a), n)] = a[:n]; B = np.zeros((n, 2)); i0 = int((H - 5) * r); m = min(len(b), n - i0); B[i0:i0 + m] = b[:m]
    sf.write(f'{W}/{o}', A * (1 - w) + B * w, r, subtype='FLOAT')
m = pl.Meter(r)
for f in ['lead', 'dry', 'echo', 'orig']:
    d, _ = sf.read(f'{W}/{f}.wav'); print(f, round(m.integrated_loudness(d), 1))
