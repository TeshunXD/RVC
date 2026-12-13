"""What I Done: rebuild lead/backing layout with equal-power crossfades. usage: wid_layout.py WORKDIR [xf]"""
import sys, numpy as np, soundfile as sf
W = sys.argv[1]; xf = float(sys.argv[2]) if len(sys.argv) > 2 else 0.12
r = lambda k: sf.read(f"{W}/{k}.wav", always_2d=True)[0]
C, O, B, E = r("lead_final"), r("lead"), r("backing"), r("echo")
n = min(map(len, (C, O, B, E))); C, O, B, E = [x[:n] for x in (C, O, B, E)]
sr = 44100; t = np.arange(n) / sr; END = n / sr
def win(a, b):
    up = np.sin(np.clip((t - (a - xf / 2)) / xf, 0, 1) * np.pi / 2) if a > 0 else np.ones(n)
    dn = np.cos(np.clip((t - (b - xf / 2)) / xf, 0, 1) * np.pi / 2) if b < END else np.ones(n)
    return up * dn
OG = [(0, 14), (16.4, 17.0), (18.3, 18.7), (25.2, 27.3), (38.0, 41.0), (59.0, 60.3),
      (79.70, 95.8), (106.9, 109.9), (123.7, END)]
gl = np.clip(sum(win(a, b) for a, b in OG), 0, 1)
lay = win(51.8, 55.0)  # lead and Carti layered, each -1.5 dB
go = np.sqrt(gl ** 2 * (1 - lay) ** 2) + lay * 10 ** (-1.5 / 20)
gc = np.sqrt(1 - gl ** 2) * (1 - lay) + lay * 10 ** (-1.5 / 20)
lead = O * 10 ** (1.5 / 20) * go[:, None] + C * gc[:, None]
sf.write(f"{W}/lead_layout.wav", lead, sr, subtype="FLOAT")
sf.write(f"{W}/backing_layout.wav", B + E * (1 - gl)[:, None], sr, subtype="FLOAT")
