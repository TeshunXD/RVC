"""Loud alternate: two-stage lookahead limiter, 4x-oversampled detection. usage: loud.py in out target_lufs"""
import sys,numpy as np,soundfile as sf,pyloudnorm as pl
from scipy.signal import resample_poly
from scipy.ndimage import minimum_filter1d,uniform_filter1d
x,r=sf.read(sys.argv[1],always_2d=True);T=float(sys.argv[3]);m=pl.Meter(r)
def tp(x): return abs(resample_poly(x,4,1,axis=0)).max(1).reshape(-1,4).max(1)
def lim(x,c,ms):
    k=int(ms*r/1000)|1;need=np.minimum(1,c/np.maximum(tp(x),1e-9))
    g=uniform_filter1d(minimum_filter1d(need,2*k+1),k);return x*g[:,None],g
g=T-m.integrated_loudness(x)
for _ in range(4):
    y=x*10**(g/20);y,g1=lim(y,10**(1/20),40);y,g2=lim(y,10**(-1.1/20),4);g+=T-m.integrated_loudness(y)
y*=min(1,10**(-1/20)/tp(y).max());G=20*np.log10(g1*g2)
print(f'loud: {m.integrated_loudness(y):.1f} LUFS, TP {20*np.log10(tp(y).max()):.2f}, limiter reduction median {np.median(G):.1f}, 95% {np.percentile(G,5):.1f}, max {G.min():.1f} dB')
sf.write(sys.argv[2],y,r,subtype='FLOAT')
