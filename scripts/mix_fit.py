"""Fit converted vocals around the beat hits, the way the original master shaped the original vocal.
Only inside converted sections: where (vocal + backing + beat) would peak higher than the plain stems ever do,
the converted vocal alone dips for a few ms. Beat, backing and original-lead sections are untouched.
usage: mix_fit.py WORKDIR "layout"   (reads enh_lead/back/inst, rewrites enh_lead.wav + enh_mix.wav)"""
import sys, numpy as np, soundfile as sf
from scipy.ndimage import maximum_filter1d, uniform_filter1d
W, spec = sys.argv[1], sys.argv[2]; sr = 44100
import os, shutil
rd = lambda k: sf.read(f"{W}/{k}.wav", always_2d=True)[0]
if not os.path.exists(f"{W}/enh_lead_prefit.wav"): shutil.copy(f"{W}/enh_lead.wav", f"{W}/enh_lead_prefit.wav")
V, B, I = rd("enh_lead_prefit"), rd("enh_back"), rd("enh_inst")   # always fit from the unfitted vocal
L0, B0, I0 = rd("lead"), rd("backing"), rd("inst")
n = min(map(len, [V, B, I, L0, B0, I0])); V, B, I = V[:n], B[:n], I[:n]
C = np.abs(L0[:n] + B0[:n] + I0[:n]).max()          # highest peak the plain stems reach
R = B + I
up = np.full(V.shape, np.inf)
nz = np.abs(V) > 1e-9
up[nz] = np.where(V[nz] > 0, (C - R[nz]) / V[nz], (-C - R[nz]) / V[nz])
need = np.clip(up.min(1), 0, 1)
g = np.ones(n); la = int(0.004 * sr)
for it in spec.split(","):
    r, nm = it.split(":")
    if nm.strip() == "lead": continue
    a, b = r.split("-"); a = int(float(a) * sr); b = n if b == "end" else int(float(b) * sr)
    a0, b0 = max(0, a - int(0.15 * sr)), min(n, b + int(0.15 * sr))
    nd = need[a0:b0]
    env = uniform_filter1d(-maximum_filter1d(-nd, 2 * la + 1), la)
    env = np.minimum(env, -maximum_filter1d(-nd, 3))
    g[a0:b0] = np.minimum(g[a0:b0], env)
    print(f"{nm.strip():4s} {a/sr:6.1f}-{b/sr:6.1f}: deepest dip {20*np.log10(max(env.min(),1e-6)):5.1f} dB, "
          f"vocal dipped >1 dB on {100*np.mean(env<0.891):.2f}% of the section")
V = V * g[:, None]
M = V + R
sf.write(f"{W}/enh_lead.wav", V, sr, subtype="FLOAT"); sf.write(f"{W}/enh_mix.wav", M, sr, subtype="FLOAT")
print(f"ceiling = plain stem peak {20*np.log10(C):+.2f} dB; mix peak now {20*np.log10(np.abs(M).max()):+.2f} dB")
