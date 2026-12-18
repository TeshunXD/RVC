"""Give converted vocals the same peak height as the original singer.
In each converted section, the layout lead's peaks are held to the original lead's own peak in that section
(lookahead gain envelope on the vocal only; loudness is unchanged; the master stays pure gain).
usage: vocal_peaks.py WORKDIR "layout"   (rewrites lead_layout.wav, keeps lead_layout_unpk.wav)"""
import sys, numpy as np, soundfile as sf
from scipy.ndimage import maximum_filter1d, uniform_filter1d
W, spec = sys.argv[1], sys.argv[2]; sr = 44100
o = sf.read(f"{W}/lead.wav", always_2d=True)[0]
src = f"{W}/lead_layout_unpk.wav"
import os
if not os.path.exists(src): os.rename(f"{W}/lead_layout.wav", src)
x = sf.read(src, always_2d=True)[0]; n = min(len(o), len(x)); o, x = o[:n], x[:n]
g = np.ones(n)
la = int(0.005 * sr)
for it in spec.split(","):
    r, nm = it.split(":")
    if nm.strip() == "lead": continue
    a, b = r.split("-"); a = int(float(a) * sr); b = n if b == "end" else int(float(b) * sr)
    a0, b0 = max(0, a - int(0.15 * sr)), min(n, b + int(0.15 * sr))
    ceil = np.abs(o[a:b]).max()
    pk = np.abs(x[a0:b0]).max(1)
    need = np.minimum(1.0, ceil / np.maximum(pk, 1e-9))
    env = -maximum_filter1d(-need, 2 * la + 1)           # hold the lowest gain across the lookahead window
    env = uniform_filter1d(env, la)                       # smooth the edges
    env = np.minimum(env, -maximum_filter1d(-need, 3))    # never let a peak through
    g[a0:b0] = np.minimum(g[a0:b0], env)
    red = 20 * np.log10(env.min())
    print(f"{nm.strip():5s} {a/sr:6.1f}-{b/sr:6.1f}: ceiling {20*np.log10(ceil):+.1f} dB (original singer's peak), max cut {red:.1f} dB, "
          f"{100*np.mean(env<0.99):.1f}% of samples touched")
sf.write(f"{W}/lead_layout.wav", x * g[:, None], sr, subtype="FLOAT")
