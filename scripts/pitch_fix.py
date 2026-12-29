import numpy as np
z=np.load('f0s.npz');R,F,p=z['r'],z['f'],z['p'];n=len(R);t=np.arange(n)/100;hi=(t>116.6)&(t<157.9);v=R>0
lg=lambda x:12*np.log2(np.maximum(x,1e-3)/100);C=np.full((n,11),np.nan);U=np.full((n,11),1e6)
ks=[1,2,.5,3,1/3,4,.25];pen=[0,1.6,1.6,2.6,2.6,3,3]
for j,(k,q) in enumerate(zip(ks,pen)): C[v,j]=lg(R[v]*k);U[v,j]=q
for j,x in((7,F),(8,p)): m=v&(x>0);C[m,j]=lg(x[m]);U[m,j]=.4
C[~v]=0;U[~v,1:]=1e6;U[~v,0]=0;C=np.nan_to_num(C)
mu=np.where(hi,lg(440),lg(205))[:,None];w=np.where(hi,4.5,5.)[:,None];U=U+np.where(v[:,None],np.clip(abs(C-mu)-w,0,30)**1*.5,0)
for x in(R,F,p):                                     # reward detectors that agree on a value
    m=(v&(x>0))[:,None];U-=np.where(m&(abs(C-lg(x)[:,None])<.7),.35,0)
D=U[0].copy();B=np.zeros((n,11),int);last=C[0].copy()
for i in range(1,n):
    if v[i] and v[i-1]: T=np.minimum(abs(C[i][:,None]-C[i-1][None]),14)*1.2
    else: T=np.zeros((11,11))
    X=D[None]+T;B[i]=X.argmin(1);D=X.min(1)+U[i]
s=np.zeros(n,int);s[-1]=D.argmin()
for i in range(n-1,0,-1): s[i-1]=B[i,s[i]]
o=np.where(v,100*2**(C[np.arange(n),s]/12),0)
np.save('f0fix.npy',o);np.save('f0low.npy',np.where(hi,o/2,o))
c=lg(np.where(v,o,1))-lg(np.where(v,R,1));i=np.flatnonzero(abs(c)>3);print('fixed',len(np.split(i,np.flatnonzero(np.diff(i)>3)+1)),'spots',len(i)/100,'s')
j=np.flatnonzero(v[1:]&v[:-1]&(abs(np.diff(lg(np.where(v,o,1))))>4));print('leftover jumps',len(j),[(float(t[a]),int(o[a]),int(o[a+1])) for a in j])
e=np.flatnonzero(np.diff(np.r_[0,v.astype(int),0]));print('odd segments',[(a/100,int(np.median(o[a:b])),b-a) for a,b in zip(e[::2],e[1::2]) if b-a>4 and a<19300 and not((290 if hi[a] else 125)<np.median(o[a:b])<(600 if hi[a] else 325))])
