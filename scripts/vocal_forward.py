"""Rebalance: vocal up and steadier, less sub, more clarity. Stem level only; master stays pure gain.
usage: premium.py DIR VOCAL_DB SUB_DB OUT"""
import sys,numpy as np,soundfile as sf,pyloudnorm as pl
from scipy.signal import sosfiltfilt,butter,resample_poly
from scipy.ndimage import uniform_filter1d
d,vg,sub,out=sys.argv[1],float(sys.argv[2]),float(sys.argv[3]),sys.argv[4];R=44100
def bq(t,f,g,Q=.7):
    A=10**(g/40);w=2*np.pi*f/R;c=np.cos(w);al=np.sin(w)/(2*Q);s=2*np.sqrt(A)*al
    if t=='pk': b=[1+al*A,-2*c,1-al*A];a=[1+al/A,-2*c,1-al/A]
    else:
        k=1 if t=='hs' else -1
        b=[A*((A+1)+k*(A-1)*c+s),-2*k*A*((A-1)+k*(A+1)*c),A*((A+1)+k*(A-1)*c-s)]
        a=[(A+1)-k*(A-1)*c+s,2*k*((A-1)-k*(A+1)*c),(A+1)-k*(A-1)*c-s]
    return np.r_[b,a]/a[0]
# gains are halved because sosfiltfilt applies each filter twice
def eq(x,sp,hp): return sosfiltfilt(np.vstack([butter(2,hp,'hp',fs=R,output='sos')]+[bq(t,f,g/2,q) for t,f,g,q in sp]),x,axis=0)
rd=lambda k:sf.read(f'{d}/{k}.wav',always_2d=True)[0]
V,B,I=rd('lead_layout'),rd('backing_layout'),rd('inst');n=min(map(len,(V,B,I)));V,B,I=V[:n],B[:n],I[:n]
V=eq(V,[('pk',300,-2,1),('pk',700,-2,.9),('pk',3200,3,.8),('hs',9000,3,.7)],90)
e=np.sqrt(np.maximum(uniform_filter1d((V**2).mean(1),int(.03*R)),0));db=20*np.log10(e+1e-9);th=np.percentile(db[db>-50],50)-4
gr=-np.maximum(db-th,0)*.45; V=V*10**(uniform_filter1d(gr,int(.02*R))/20)[:,None]   # gentle vocal levelling
m=pl.Meter(R);V*=10**((m.integrated_loudness(rd('lead_layout')[:n])+vg-m.integrated_loudness(V))/20)
B=eq(B,[('pk',300,-1.5,1),('hs',9000,2,.7)],90)*10**(vg/40)

pass  # beat untouched
M=V+B+I
for k,x in(('lead',V),('back',B),('inst',I),('mix',M)): sf.write(f'{out}/enh_{k}.wav',x,R,subtype='FLOAT')
print(sys.argv[2:4],'vocal vs beat %.1f'%(m.integrated_loudness(V)-m.integrated_loudness(I)))
