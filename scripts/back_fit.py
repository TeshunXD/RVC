"""Trim backing-vocal hits that poke above the plain stems' peak (sample peak and true peak).
With the (already fitted) lead and the beat fixed, the backing alone dips for a few ms wherever
(vocal + backing + beat) would peak higher than the plain stems ever do. Beat and lead are untouched.
If vocal + beat alone already reach a higher true peak somewhere, the true-peak ceiling is raised to that
(the backing can't lower the master below it, so it isn't trimmed for nothing).
usage: back_fit.py WORKDIR   (reads enh_lead/enh_back_prefit/enh_inst, rewrites enh_back.wav + enh_mix.wav)"""
import sys, os, shutil, numpy as np, soundfile as sf
from scipy.ndimage import maximum_filter1d, uniform_filter1d
from scipy.signal import resample_poly
W = sys.argv[1]; sr = 44100
rd = lambda k: sf.read(f"{W}/{k}.wav", always_2d=True)[0]
if not os.path.exists(f"{W}/enh_back_prefit.wav"): shutil.copy(f"{W}/enh_back.wav", f"{W}/enh_back_prefit.wav")
V, B, I = rd("enh_lead"), rd("enh_back_prefit"), rd("enh_inst")   # always fit from the unfitted backing
L0, B0, I0 = rd("lead"), rd("backing"), rd("inst")
n = min(map(len, [V, B, I, L0, B0, I0])); V, B, I = V[:n], B[:n], I[:n]
C = np.abs(L0[:n] + B0[:n] + I0[:n]).max()          # highest peak the plain stems reach
R = V + I
# 1) sample peaks: (vocal + g*backing + beat) <= C   (the fitted vocal already guarantees g = 1 works)
Ct = np.maximum(C, np.abs(R))
up = np.full(B.shape, np.inf)
nz = np.abs(B) > 1e-9
up[nz] = np.where(B[nz] > 0, (Ct[nz] - R[nz]) / B[nz], (-Ct[nz] - R[nz]) / B[nz])
need = np.clip(up.min(1), 0, 1)
# 2) true peak (4x oversampled), since the clean master is set by true peak: ceiling T = the plain stems' true peak,
#    or, if higher, the lowest true peak any backing gain in [0, 1] can reach (+0.1 dB so the backing is never muted).
#    Where the backing cancels a vocal+beat over it gets a lower bound too, so the trim never uncovers a bigger peak.
os4 = lambda x: resample_poly(x.astype(np.float32), 4, 1, axis=0)
Ctp = np.abs(os4(L0[:n] + B0[:n] + I0[:n])).max()
Ru, Bu = os4(R), os4(B)
aR, aB = np.abs(Ru), np.abs(Bu); same = np.sign(Ru) == np.sign(Bu)
floor = np.where(same, aR, np.where(aB >= aR, 0, np.abs(Ru + Bu))).max()
T = max(Ctp, floor * 10 ** (0.1 / 20))
upu = np.full(Bu.shape, np.inf, np.float32); lou = np.zeros(Bu.shape, np.float32)
nz = aB > 1e-9
upu[nz] = np.where(Bu[nz] > 0, (T - Ru[nz]) / Bu[nz], (-T - Ru[nz]) / Bu[nz])
lo_m = nz & ~same & (aR > T)
lou[lo_m] = (aR[lo_m] - T) / aB[lo_m]
need = np.minimum(need, -maximum_filter1d(-np.clip(upu.min(1), 0, 1), 9)[::4][:n])
lo = maximum_filter1d(np.clip(lou.max(1), 0, 1), 9)[::4][:n]
RuTP = aR.max(1); del Ru, Bu, aR, aB, same, upu, lou, lo_m
la = int(0.004 * sr)
env = uniform_filter1d(-maximum_filter1d(-need, 2 * la + 1), la)
env = np.minimum(env, -maximum_filter1d(-need, 3))
loe = np.maximum(uniform_filter1d(maximum_filter1d(lo, 2 * la + 1), la), maximum_filter1d(lo, 3))
env = np.clip(np.maximum(env, loe), 0, 1)
B = B * env[:, None]
M = R + B
sf.write(f"{W}/enh_back.wav", B, sr, subtype="FLOAT"); sf.write(f"{W}/enh_mix.wav", M, sr, subtype="FLOAT")
db = lambda x: 20 * np.log10(max(x, 1e-9))
act = uniform_filter1d(np.abs(rd("enh_back_prefit")[:n]).max(1), int(0.05 * sr)) > 10 ** (-50 / 20)
print(f"backing: deepest dip {db(env.min()):5.1f} dB at {np.argmin(env)/sr:.2f} s, "
      f"dipped >1 dB on {100*np.mean(env[act] < 0.891):.3f}% of backing-active time")
d = env < 0.891; st = np.flatnonzero(np.diff(np.r_[0, d.astype(int)]) == 1); en = np.flatnonzero(np.diff(np.r_[d.astype(int), 0]) == -1)
for k in sorted(range(len(st)), key=lambda k: env[st[k]:en[k] + 1].min())[:8]:
    s = env[st[k]:en[k] + 1]
    print(f"   dip {db(s.min()):5.1f} dB at {(st[k] + np.argmin(s))/sr:7.2f} s ({(en[k]-st[k]+1)/sr*1000:.0f} ms)")
Mu = np.abs(os4(M)).max(1)
print(f"plain stem peak {db(C):+.2f} dB (true peak {db(Ctp):+.2f}); true-peak ceiling used {db(T):+.2f}; mix peak now {db(np.abs(M).max()):+.2f} dB "
      f"at {np.abs(M).max(1).argmax()/sr:.2f} s, true peak {db(Mu.max()):+.2f} at {Mu.argmax()/4/sr:.2f} s")
Iu = np.abs(os4(I)).max(1)
idx = np.flatnonzero(Mu > Ctp * 1.0001)
print(f"prefit mix true peak {db(np.abs(os4(R + rd('enh_back_prefit')[:n])).max()):+.2f}")
if len(idx):
    grp = np.split(idx, np.flatnonzero(np.diff(idx) > int(0.05 * sr * 4)) + 1)
    print(f"mix true peak still above the plain stems' true peak in {len(grp)} spot(s) (all below the true-peak ceiling used):")
    for g in sorted(grp, key=lambda g: -Mu[g].max())[:10]:
        j = g[Mu[g].argmax()]
        who = "beat alone" if Iu[j] > Ctp else "vocal+beat" if RuTP[j] >= Mu[j] * 0.9999 else "vocal+beat+backing"
        print(f"   {j/4/sr:7.2f} s: mix {db(Mu[j]):+.2f} dBTP, vocal+beat {db(RuTP[j]):+.2f} (over set by {who}; beat {db(Iu[j]):+.2f})")
else:
    print("mix true peak never exceeds the plain stems' true peak")
