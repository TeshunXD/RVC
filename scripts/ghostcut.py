"""ghostcut.py WORKDIR in.wav out.wav : cut sounds the conversion invented where the dry lead is (nearly) silent.
Where a 20 ms frame is >9 dB hotter than the loudest dry frame within +-50 ms (relative to the usual offset),
pull it down to +3 dB over the dry lead. Lists every cut stretch."""
import sys,numpy as np,soundfile as sf
from scipy.ndimage import maximum_filter1d,uniform_filter1d
W,i,o=sys.argv[1:4]; r=44100; h=int(.01*r)
d=sf.read(f'{W}/dry.wav',always_2d=True)[0].mean(1); x=sf.read(f'{W}/{i}',always_2d=True)[0]
n=min(len(d),len(x)); d,x=d[:n],x[:n]; F=n//h
q=lambda y:10*np.log10(uniform_filter1d((y[:F*h].reshape(F,h)**2).mean(1),2)+1e-12)
D,C=q(d),q(x.mean(1)); G=np.median((C-D)[D>-38]); Dm=maximum_filter1d(D,11)
ex=C-Dm-G; corr=np.where((ex>9)&(C>-55),-(ex-3),0)
gdb=uniform_filter1d(-maximum_filter1d(-corr,1),3)
g=np.interp(np.arange(n)/h-.5,np.arange(F),10**(gdb/20))
sf.write(f'{W}/{o}',x*g[:,None],r,subtype='FLOAT')
b=np.flatnonzero(corr<0); print(f'usual offset {G:+.1f} dB, cut {len(b)/100:.2f} s in total')
for s in (np.split(b,np.flatnonzero(np.diff(b)>5)+1) if len(b) else []):
    print(f'{s[0]/100:.2f}-{(s[-1]+1)/100:.2f} dry {D[s].max():.0f} conv {C[s].max():.0f} cut {corr[s].min():.0f}')
