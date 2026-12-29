import sys,numpy as np,librosa,os
S='/tmp/claude-0/s/821251209063/scratchpad';sys.path.insert(0,S+'/Applio');W=S+'/s42/'
def py(a): return librosa.pyin(Y[int(a*160*100):int((a+18)*16000)],fmin=60,fmax=800,sr=16000,hop_length=160,frame_length=800)[0]
Y=librosa.load(W+'dry.wav',sr=16000,mono=True)[0]
if __name__=='__main__':
    from concurrent.futures import ProcessPoolExecutor as E
    from rvc.lib.predictors.f0 import RMVPE,FCPE
    n=len(Y)//160;R=np.asarray(RMVPE(device='cpu',sample_rate=16000,hop_size=160).get_f0(Y.copy(),filter_radius=0.03));F=np.asarray(FCPE(device='cpu',sample_rate=16000,hop_size=160).get_f0(Y.copy(),n,filter_radius=0.006))
    A=list(range(0,204,16))
    with E(4) as x: Z=list(x.map(py,A))
    p=np.zeros(n+3000)
    for a,z in zip(A,Z): p[a*100:a*100+1600]=np.pad(np.nan_to_num(z),(0,1700))[:1600]
    p=p[:n];R=np.pad(R,(0,100))[:n];F=np.pad(F,(0,100))[:n];np.savez(W+'f0s.npz',r=R,f=F,p=p)
    print('sec: rmvpe/fcpe/pyin median')
    for t in range(0,196,4):
        s=slice(t*100,t*100+400);print(t,*[int(np.median(x[s][x[s]>0])) if (x[s]>0).sum()>20 else 0 for x in(R,F,p)],end=' | ')
    print();o=lambda a,b:12*np.log2(np.where((a>0)&(b>0),a,1)/np.where((a>0)&(b>0),b,1))
    for nm,a,b in(('rmvpe-fcpe',R,F),('rmvpe-pyin',R,p)):
        d=o(a,b);i=np.flatnonzero(abs(d)>6);print(nm,len(i),'frames');print(' '.join(f'{g[0]/100:.2f}-{g[-1]/100+.01:.2f}:{np.median(d[g]):+.0f}({int(np.median(a[g]))})' for g in np.split(i,np.flatnonzero(np.diff(i)>4)+1) if len(g)>=5))
