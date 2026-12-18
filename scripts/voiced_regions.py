import numpy as np, soundfile as sf, sys
x,r=sf.read(sys.argv[1]); x=x.mean(1) if x.ndim>1 else x; thr=float(sys.argv[2]) if len(sys.argv)>2 else -45
h=int(0.05*r); f=np.array([20*np.log10(np.sqrt(np.mean(x[i:i+h]**2))+1e-12) for i in range(0,len(x)-h,h)])
on=f>thr; reg=[]; i=0
while i<len(on):
    if on[i]:
        j=i
        while j<len(on) and on[j]: j+=1
        reg.append([i*0.05,j*0.05]); i=j
    else: i+=1
m=[]
for a,b in reg:
    if m and a-m[-1][1]<1.5: m[-1][1]=b
    else: m.append([a,b])
m=[[max(0,a-0.1),min(len(x)/r,b+0.1)] for a,b in m if b-a>=0.3]
print(','.join(f'{a:.2f}-{b:.2f}' for a,b in m)); print('total voiced',sum(b-a for a,b in m))
dig=np.mean(np.abs(x)<1e-6); print('digital-silent fraction',round(dig,3))
