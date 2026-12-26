"""True-peak-aware vocal fit with smooth dips (no 1-sample gain steps). usage: tp_fit.py DIR CEIL_dBTP ; reads enh_lead_prefit/back/inst, writes enh_lead/enh_mix"""
import sys,numpy as np,soundfile as sf
from scipy.signal import resample_poly
from scipy.ndimage import minimum_filter1d,convolve1d
W=sys.argv[1];T=10**(float(sys.argv[2])/20);sr=44100;r=lambda k:sf.read(f'{W}/{k}.wav',always_2d=True)[0]
V,R=r('enh_lead_prefit'),r('enh_back')+r('enh_inst');n=min(len(V),len(R));V,R=V[:n],R[:n];up=lambda x:resample_poly(x,4,1,axis=0)
h=int(.003*sr);k=np.hanning(2*h+1);k/=k.sum();g=np.ones(n);Ru=up(R)
for it in range(8):
    Vu=up(V*g[:,None]);M=Ru+Vu;over=(abs(M)>T*1.002)&(np.sign(M)==np.sign(Vu))
    if not over.any(): break
    q=np.ones(M.shape);q[over]=np.clip((T-abs(M[over])+abs(Vu[over]))/abs(Vu[over]),0,1)
    q=minimum_filter1d(q.min(1),9)[::4][:n];g*=convolve1d(minimum_filter1d(q,2*h+1),k,mode='nearest')
Y=V*g[:,None];X=Y+R;db=lambda a:20*np.log10(a)
sf.write(f'{W}/enh_lead.wav',Y,sr,subtype='FLOAT');sf.write(f'{W}/enh_mix.wav',X,sr,subtype='FLOAT')
a=abs(V).max(1)>.01;print(f'{it} passes, TP {db(abs(up(X)).max()):+.2f}, dips >1 dB {100*(g[a]<.891).mean():.2f}%, >3 dB {100*(g[a]<.708).mean():.2f}%, deepest {db(g.min()):.1f} at {g.argmin()/sr:.2f}')
