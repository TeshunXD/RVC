"""Multi-model layout: each section uses the original lead or a converted voice, level-matched to the original singer.

usage: multi_layout.py WORKDIR "a-b:name,a-b:name,..."
name = "lead" (original, uncleaned lead) or a converted file stem in WORKDIR (e.g. carti -> conv_carti.wav).
Removed echo goes to backing only under converted sections. Writes lead_layout.wav, backing_layout.wav, mix_raw.wav.
"""
import sys
import numpy as np
import soundfile as sf
import librosa
import pyloudnorm as pyln

W, spec = sys.argv[1], sys.argv[2]
sr = 44100
m = pyln.Meter(sr)


def load(p):
    y, _ = librosa.load(p, sr=sr, mono=False)
    y = y.T if y.ndim == 2 else np.stack([y, y], 1)
    return y


o, inst, back, echo = [load(f"{W}/{k}.wav") for k in ["lead", "inst", "backing", "echo"]]
secs = []
for item in spec.split(","):
    rng, name = item.split(":")
    a, b = rng.split("-")
    secs.append((float(a), float(b) if b != "end" else None, name.strip()))
voices = {nm: load(f"{W}/conv_{nm}.wav") for _, _, nm in secs if nm != "lead"}
n = min([len(o), len(inst), len(back), len(echo)] + [len(v) for v in voices.values()])
o, inst, back, echo = o[:n], inst[:n], back[:n], echo[:n]
voices = {k: v[:n] for k, v in voices.items()}
END = n / sr
t = np.arange(n) / sr
import os
xf = float(os.environ.get("XF", "0.12"))
PUSH = float(os.environ.get("PUSH", "0"))  # extra dB on converted voices above the level match


def win(a, b):
    up = np.sin(np.clip((t - (a - xf / 2)) / xf, 0, 1) * np.pi / 2) if a > 0 else np.ones(n)
    dn = np.cos(np.clip((t - (b - xf / 2)) / xf, 0, 1) * np.pi / 2) if b < END else np.ones(n)
    return up * dn


lead = np.zeros_like(o)
conv_mask = np.zeros(n)
for a, b, nm in secs:
    b = END if b is None else min(b, END)
    w = win(a, b)
    if nm == "lead":
        lead += o * w[:, None]
        continue
    v = voices[nm]
    i, j = int(a * sr), int(b * sr)
    lo, lv = m.integrated_loudness(o[i:j]), m.integrated_loudness(v[i:j])
    g = 0.0 if not (np.isfinite(lo) and np.isfinite(lv)) else lo - lv + PUSH  # match the original singer here (+ optional push)
    lead += v * 10 ** (g / 20) * w[:, None]
    conv_mask += w
    print(f"{nm:7} {a:6.1f}-{b:6.1f}: gain {g:+.1f} dB to match original singer")

backing = back + echo * np.clip(conv_mask, 0, 1)[:, None]
sf.write(f"{W}/lead_layout.wav", lead, sr, subtype="FLOAT")
sf.write(f"{W}/backing_layout.wav", backing, sr, subtype="FLOAT")
sf.write(f"{W}/mix_raw.wav", inst + backing + lead, sr, subtype="FLOAT")
V = lambda x, a, b: m.integrated_loudness(x[int(a * sr):int(b * sr)]) - m.integrated_loudness(inst[int(a * sr):int(b * sr)])
for a, b, nm in secs:
    b = END if b is None else min(b, END)
    if b - a < 0.5: continue  # too short to measure
    print(f"check {nm:7} {a:6.1f}-{b:6.1f}: original {V(o, a, b):+.1f}, now {V(lead, a, b):+.1f} dB vs beat")
