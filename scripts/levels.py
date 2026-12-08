import sys, numpy as np, soundfile as sf, pyloudnorm as pyln
W=sys.argv[1]; secs=[(0,88.8,"weeknd A"),(88.8,119.21,"carti"),(119.21,192.31,"weeknd B"),(192.31,233,"original")]
f={k:sf.read(f"{W}/{k}.wav")[0] for k in ["lead","lead_converted","inst"]}
sr=44100; m=pyln.Meter(sr)
print(f"{'section':10} {'orig lead':>9} {'conv lead':>9} {'beat':>7} {'orig voc-beat':>13} {'new voc-beat':>12}")
for a,b,n in secs:
  L=lambda k: m.integrated_loudness(f[k][int(a*sr):int(b*sr)])
  o,c,i=L("lead"),L("lead_converted"),L("inst")
  print(f"{n:10} {o:9.1f} {c:9.1f} {i:7.1f} {o-i:13.1f} {c-i:12.1f}")
