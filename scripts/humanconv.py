"""Human-sounding conversion ("version 4"): index 0.3, protect 0.33, humanised pitch, real breaths/s sounds from the dry lead.
usage: humanconv.py WORKDIR PTH INDEX "a-b,a-b"   env PIECE=20 PITCH=0 IDX=.3 PROTECT=.33 BREATH=1 HUMAN=1
reads WORKDIR/dry.wav (44.1k), writes raw_plain.wav, raw.wav (with breaths), f0src.npy / f0hum.npy (10 ms, whole song)"""
import sys,os,numpy as np,torch,soundfile as sf,librosa
S=os.path.dirname(os.path.abspath(__file__));W,PTH,IDXF,secs=sys.argv[1:5];W=os.path.abspath(W);E=lambda k,d:float(os.environ.get(k,d))
os.chdir(S+'/Applio');sys.path.insert(0,S+'/Applio')
from scipy.ndimage import gaussian_filter1d as gf
import rvc.infer.pipeline as pl
from rvc.infer.infer import VoiceConverter
import rvc.lib.predictors.f0 as F
def human(f0,seed):
    r=np.random.default_rng(seed);out=f0.copy();v=f0>0;e=np.flatnonzero(np.diff(np.r_[0,v.astype(int),0]))
    for a,b in zip(e[::2],e[1::2]):
        n=b-a
        if n<8: continue
        s=gf(12*np.log2(f0[a:b]),3,mode='nearest');d=gf(r.standard_normal(n+200),12)[100:-100];s+=.096*d/(d.std()+1e-9)
        t=np.arange(n)/100;held=gf((np.abs(np.gradient(gf(s,4)))<.04).astype(float),8)
        s+=.18*held*np.clip((t-.3)/.25,0,1)*np.sin(2*np.pi*5.3*t);out[a:b]=2**(s/12)
    return out
last={};o=F.RMVPE.get_f0
def g(self,*a,**k):
    f=np.asarray(o(self,*a,**k)).copy();pd=(len(f)-last['d']*100)/2;tt=last['s0']+(np.arange(len(f))-pd)/100
    for z in filter(None,os.environ.get('OCTUP','').split(',')):
        z0,z1=map(float,z.split('-'));f[(tt>=z0)&(tt<z1)]*=2   # octave-up fixes, absolute times
    if os.environ.get('F0FILE'):   # corrected pitch line, 10 ms, absolute time; voicing stays the detector's
        G0=np.load(os.path.join(W,os.environ['F0FILE']));j=np.clip(np.round(tt*100).astype(int),0,len(G0)-1);u=(f>0)&(G0[j]>0);f[u]=G0[j][u]
    last['f']=f;last['h']=human(f,last['seed']) if E('HUMAN',1) else f;return last['h'].copy()
F.RMVPE.get_f0=g;pl.RMVPE.get_f0=g
sr=44100;y=librosa.load(W+'/dry.wav',sr=sr,mono=True)[0];N=len(y);T=N/sr;buf=np.zeros(N+sr);FN=int(T*100)+1;f0=np.zeros(FN);fh=np.zeros(FN)
q=np.sqrt(gf(y**2,sr*.03)+1e-12);xf=int(.03*sr);vc=VoiceConverter();db=lambda x:20*np.log10(np.sqrt(np.mean(x**2))+1e-9)
for sec in secs.split(','):
    A,B=map(float,sec.split('-'));k=max(1,round((B-A)/E('PIECE',20)));ed=np.linspace(A,B,k+1)
    for j in range(1,k):
        i0=int((ed[j]-3)*sr);ed[j]=(i0+np.argmin(q[i0:i0+6*sr]))/sr
    for s,e in zip(ed[:-1],ed[1:]):
        s0,e0=max(0,s-1),min(T,e+1);i=f'{W}/hc_in.wav';p=f'{W}/hc_out.wav';sf.write(i,y[int(s0*sr):int(e0*sr)],sr,subtype='FLOAT')
        last['seed']=int(s*10);last['s0']=s0;last['d']=e0-s0;torch.manual_seed(int(s*10))
        if os.path.exists(p): os.remove(p)
        vc.convert_audio(audio_input_path=i,audio_output_path=p,model_path=PTH,index_path=IDXF,pitch=int(E('PITCH',0)),index_rate=E('IDX',.3),protect=E('PROTECT',.33))
        c=librosa.load(p,sr=sr,mono=True)[0];L=int((e0-s0)*sr);c=np.pad(c,(0,max(0,L-len(c))))
        pad=int(round((len(last['f'])-(e0-s0)*100)/2))
        for dst,src in((f0,last['f']),(fh,last['h'])):
            m0,m1=int(s*100),int(e*100);z=src[pad+int(round((s-s0)*100)):];z=z[:m1-m0];dst[m0:m0+len(z)]=z
        a0=int((s-s0)*sr);h=min(xf//2,a0);a1=min(len(c),int((e-s0)*sr)+xf//2);seg=c[a0-h:a1].copy();w=np.ones(len(seg));w[:xf]=np.sin(np.linspace(0,np.pi/2,xf))**2;w[-xf:]=np.cos(np.linspace(0,np.pi/2,xf))**2
        P=int(s*sr)-h;buf[P:P+len(seg)]+=(seg*w)[:len(buf)-P]
        print(f"PIECE {s:.2f}-{e:.2f}: converted {db(seg):.1f} vs input {db(y[int(s*sr):int(e*sr)]):.1f} dB",flush=True)
x=buf[:N];sf.write(W+'/raw_plain.wav',x,sr,subtype='FLOAT');np.save(W+'/f0src.npy',f0);np.save(W+'/f0hum.npy',fh)
v=np.interp(np.arange(N)/sr*100,np.arange(FN),(f0>0).astype(float));uv=np.clip(gf((v<.5).astype(float),sr*.004),0,1);env=lambda z:np.sqrt(gf(z**2,sr*.012)+1e-12)
on=(v>.5)&(env(y)>.01);G=np.median(env(x)[on]/env(y)[on])
ins=np.zeros(N)
for sec in secs.split(','): A,B=map(float,sec.split('-'));ins[int(A*sr):int(B*sr)]=1
if E('BREATH',1): x=x*np.sqrt(1-uv)+y*G*10**(E('BREATHDB',0)/20)*np.sqrt(uv)*ins
sf.write(W+'/raw.wav',x,sr,subtype='FLOAT');print('gain',round(20*np.log10(G),1),'dB')
