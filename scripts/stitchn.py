"""stitchn.py WORKDIR "a:START,b:START,..." [XF] : join N de-echo pieces (de<k>/ dirs, piece k starts at START s)
with sin^2 crossfades of XF s (default 0.5) centred in the middle of each overlap. Writes dry.wav + echo.wav."""
import sys, glob, numpy as np, soundfile as sf, pyloudnorm as pl
W = sys.argv[1]; r = 44100; xf = float(sys.argv[3]) if len(sys.argv) > 3 else 0.5
ps = [(k, float(s)) for k, s in (it.split(':') for it in sys.argv[2].split(','))]
L, _ = sf.read(f'{W}/lead.wav', always_2d=True); n = len(L); t = np.arange(n) / r
for tag, o in [('(dry)', 'dry.wav'), ('(No dry)', 'echo.wav')]:
    out = np.zeros((n, 2)); ends = []
    pieces = []
    for k, s in ps:
        a, _ = sf.read(glob.glob(f'{W}/de{k}/*{tag}*')[0], always_2d=True)
        A = np.zeros((n, 2)); i0 = int(round(s * r)); m = min(len(a), n - i0); A[i0:i0 + m] = a[:m]
        pieces.append((A, s, (i0 + m) / r))
    cuts = [(pieces[i + 1][1] + pieces[i][2]) / 2 for i in range(len(pieces) - 1)]
    for i, (A, s, e) in enumerate(pieces):
        w = np.ones(n)
        if i > 0: w *= np.sin(np.clip((t - (cuts[i - 1] - xf / 2)) / xf, 0, 1) * np.pi / 2) ** 2
        if i < len(pieces) - 1: w *= np.cos(np.clip((t - (cuts[i] - xf / 2)) / xf, 0, 1) * np.pi / 2) ** 2
        out += A * w[:, None]
    sf.write(f'{W}/{o}', out, r, subtype='FLOAT')
print('cuts at', [round(c, 2) for c in cuts])
m = pl.Meter(r)
for f in ['lead', 'dry', 'echo', 'orig']:
    d, _ = sf.read(f'{W}/{f}.wav'); print(f, round(m.integrated_loudness(d), 1))
