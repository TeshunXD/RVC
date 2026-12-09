"""Narrate a script with Kokoro TTS: one narrator voice, a separate voice for in-world system messages.

usage: narrate.py script.md out_basename narrator_voice [system_voice] [speed]
Reads the text between the two dashed lines. Writes out_basename.wav and out_basename.srt.
"""
import re
import sys
import numpy as np
import soundfile as sf
from kokoro import KPipeline

src, out = sys.argv[1], sys.argv[2]
narrator = sys.argv[3]
system = sys.argv[4] if len(sys.argv) > 4 else "af_heart"
speed = float(sys.argv[5]) if len(sys.argv) > 5 else 0.95
SR = 24000

text = open(src, encoding="utf-8").read()
parts = re.split(r"^-{10,}\s*$", text, flags=re.M)
body = parts[1].strip()
paragraphs = [p.strip() for p in re.split(r"\n\s*\n", body) if p.strip()]

pipes = {}


def pipe(voice):
    lang = voice[0]  # 'a' American, 'b' British
    if lang not in pipes:
        pipes[lang] = KPipeline(lang_code=lang, repo_id="hexgrad/Kokoro-82M")
    return pipes[lang]


SYSTEM_RE = re.compile(r'"((?:Reincarnation complete|Skill acquired)[^"]*)"')


def segments(p):
    """Split a paragraph into (voice, text) runs; quoted system messages get the system voice."""
    out, pos = [], 0
    for m in SYSTEM_RE.finditer(p):
        before = p[pos:m.start()].strip()
        if before:
            out.append((narrator, before))
        out.append((system, m.group(1)))
        pos = m.end()
    rest = p[pos:].strip()
    if rest:
        out.append((narrator, rest))
    return out


def silence(s):
    return np.zeros(int(s * SR), dtype=np.float32)


audio, subs, t = [], [], 0.0
for i, p in enumerate(paragraphs):
    for voice, chunk in segments(p):
        sp = speed if voice == narrator else 1.0
        for res in pipe(voice)(chunk, voice=voice, speed=sp, split_pattern=r"(?<=[.!?])\s+"):
            a = res.audio.numpy() if hasattr(res.audio, "numpy") else np.asarray(res.audio)
            subs.append((t, t + len(a) / SR, res.graphemes))
            audio.append(a)
            t += len(a) / SR
            audio.append(silence(0.12))
            t += 0.12
    gap = 0.6 if len(p) < 60 else 0.3  # longer beat after short dramatic lines
    audio.append(silence(gap))
    t += gap
    print(f"paragraph {i + 1}/{len(paragraphs)} done, {t:.0f}s", flush=True)

y = np.concatenate(audio)
y = y / max(1e-9, np.abs(y).max()) * 0.89
sf.write(out + ".wav", y, SR)


def ts(x):
    h, r = divmod(x, 3600)
    m, s = divmod(r, 60)
    return f"{int(h):02d}:{int(m):02d}:{int(s):02d},{int((s % 1) * 1000):03d}"


with open(out + ".srt", "w", encoding="utf-8") as f:
    for n, (a, b, g) in enumerate(subs, 1):
        f.write(f"{n}\n{ts(a)} --> {ts(b)}\n{g.strip()}\n\n")
print(f"total {t / 60:.1f} min")
