import sys, numpy as np, soundfile as sf, pyloudnorm as pyln
W, gain_db = sys.argv[1], float(sys.argv[2])
sr = 44100
r = lambda k: sf.read(f"{W}/{k}.wav", always_2d=True)[0]
lead, ref = r("lead_proc"), r("lead_converted")
m = pyln.Meter(sr)
# Match processed lead to the unprocessed loudness, then apply the requested boost.
lead *= 10 ** ((m.integrated_loudness(ref) - m.integrated_loudness(lead) + gain_db) / 20)
n = lead.shape[0]
mix = sum(x[:n] for x in [r("inst"), r("backing"), r("echo")]) + lead
sf.write(f"{W}/lead_final.wav", lead, sr, subtype="FLOAT")
sf.write(f"{W}/mix_raw.wav", mix, sr, subtype="FLOAT")
