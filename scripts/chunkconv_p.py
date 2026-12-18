"""Convert sections (PITCH env = semitone shift, default 0) in ~30 s pieces with 1 s context, stitch with 30 ms crossfades.
usage: chunkconv.py SRC.wav OUT.wav total_s pth index "a-b,a-b" """
import sys, subprocess, numpy as np, soundfile as sf, librosa, os
src, out, total, pth, idx, secs = sys.argv[1], sys.argv[2], float(sys.argv[3]), sys.argv[4], sys.argv[5], sys.argv[6]
S = os.path.dirname(os.path.abspath(__file__)); sr = 44100; tmp = os.path.dirname(os.path.abspath(out))
y, _ = librosa.load(src, sr=sr, mono=True); buf = np.zeros(int(total * sr) + sr)
xf = int(0.03 * sr)
for sec in secs.split(','):
    a, b = map(float, sec.split('-')); n = max(1, round((b - a) / float(os.environ.get("PIECE", "30")))); edges = np.linspace(a, b, n + 1)
    for s, e in zip(edges[:-1], edges[1:]):
        s0 = max(0, s - 1); e0 = min(total, e + 1); i = f"{tmp}/ck_{s:.1f}.wav"; o = f"{tmp}/ckc_{s:.1f}.wav"
        sf.write(i, y[int(s0 * sr):int(e0 * sr)], sr)
        subprocess.run([f"{S}/Applio/.venv/bin/python", "core.py", "infer", "--input-path", i, "--output-path", o, "--pth-path", pth,
                        "--index-path", idx, "--f0-method", "rmvpe", "--index-rate", "0.8", "--protect", "0.2", "--pitch", os.environ.get("PITCH", "0")],
                       cwd=f"{S}/Applio", stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
        c, _ = librosa.load(o, sr=sr, mono=True)
        i0 = int((s - s0) * sr) - xf // 2; i1 = int((e - s0) * sr) + xf // 2; seg = c[max(0, i0):i1].copy()
        w = np.ones(len(seg)); w[:xf] = np.sin(np.linspace(0, np.pi / 2, xf)) ** 2; w[-xf:] = np.cos(np.linspace(0, np.pi / 2, xf)) ** 2
        p = int(s * sr) - xf // 2
        if p < 0: seg, w = seg[-p:], w[-p:]; p = 0
        k = min(len(seg), len(buf) - p); buf[p:p + k] += seg[:k] * w[:k]
        rms = 20 * np.log10(np.sqrt(np.mean(seg ** 2)) + 1e-9); src_rms = 20 * np.log10(np.sqrt(np.mean(y[int(s*sr):int(e*sr)] ** 2)) + 1e-9)
        print(f"piece {s:6.1f}-{e:6.1f}: converted {rms:.1f} dB vs input {src_rms:.1f} dB", flush=True)
sf.write(out, buf[:int(total * sr)], sr, subtype="FLOAT")
