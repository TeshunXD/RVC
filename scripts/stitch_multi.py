"""stitch_multi.py WORKDIR "a:0,b:28,c:56,..." : join de-echo pieces (piece p starts at offset s in lead.wav, in de<p>/)
with 2 s sin^2 crossfades centred in the middle of each overlap. Writes dry.wav ("(dry)") and echo.wav ("(No dry)")."""
import sys, glob, numpy as np, soundfile as sf, pyloudnorm as pl
W = sys.argv[1]; r = 44100
P = [(p, float(s)) for p, s in (x.split(':') for x in sys.argv[2].split(','))]
L, _ = sf.read(f'{W}/lead.wav', always_2d=True); n = len(L); t = np.arange(n) / r
for k, o in [('(dry)', 'dry.wav'), ('(No dry)', 'echo.wav')]:
    segs = []
    for p, s in P:
        a, _ = sf.read(glob.glob(f'{W}/de{p}/*{k}*')[0], always_2d=True)
        A = np.zeros((n, 2)); i0 = int(round(s * r)); m = min(len(a), n - i0); A[i0:i0 + m] = a[:m]; segs.append((s, s + len(a) / r, A))
    out = segs[0][2].copy()
    for (s0, e0, _), (s1, e1, B) in zip(segs[:-1], segs[1:]):
        c = (s1 + e0) / 2  # middle of overlap
        w = (np.sin(np.clip((t - (c - 1)) / 2, 0, 1) * np.pi / 2) ** 2)[:, None]
        out = out * (1 - w) + B * w
    sf.write(f'{W}/{o}', out, r, subtype='FLOAT')
m = pl.Meter(r)
for f in ['lead', 'dry', 'echo', 'orig']:
    d, _ = sf.read(f'{W}/{f}.wav'); print(f, round(m.integrated_loudness(d), 1))
