import re,struct,sys,numpy as np
from mes import *
from simuler_voix import apprendre,FixeUn
from generer import Supertonic,en_16k
rng=np.random.default_rng(4); N=10
b=open('/home/claude/assistant/app/src/main/assets/wake/autres_voix.bin','rb').read()
n,t=struct.unpack('>ii',b[:8]); pas=np.frombuffer(b[8:8+4*t],'>f4'); autres=np.frombuffer(b[8+4*t:],np.int8).reshape(n,t)*pas
autres=autres.astype(np.float32); print(autres.shape)
st=Supertonic('train',threads=2); noms=list(st.styles)
gens=[]
for i in range(N):
    a,c=rng.choice(noms,2,replace=False); u=rng.uniform(.1,.5)
    gens.append((tuple((1-u)*x+u*y for x,y in zip(st.styles[a],st.styles[c])),rng.uniform(.9,1.13)))
K='/home/claude/assistant/app/src/main/java/com/nico/assistant/core/wake/ApprentissageVoix.kt'
P0=[p.replace('$mot','Talos') for p in re.findall(r'PhraseAApprendre\("« (.+?) »"',open(K).read())]
def dire(p,e=.12):
    v=rng.uniform(1-e,1+e,N)*1.08
    return [en_16k(o,st.freq*h,FixeUn()) for o,(_,h) in zip(st.lot(p,[g[0] for g in gens],v,6,rng),gens)]
L=[dire(p) for p in P0]; E=[dire(p,.2) for p in ('Talos','Talos !','Talos ?','Talos.')*2]
def flux(a,vol,br):
    x=np.r_[np.zeros(1280*20),a*float(vol),np.zeros(9600)]; x=x+rng.standard_normal(len(x))*(br+3)
    return np.asarray(fenetres(embeddings(np.clip(x,-32768,32767).astype(np.int16))),np.float32)
sig=[]
for i in range(N):
    P,Q=[],[]
    for p,l in zip(P0,L):
        for v,br in((1,0),(.35,40),(.7,150)):
            F=flux(l[i],v,br); s=M(F); k=int(s.argmax())
            if 'Talos' not in p: Q.append(F[::3])
            elif s[k]>.08: P.append(F[max(0,k-1):k+2]); Q.append(F[k+20::3])
    P,Q=(np.concatenate(z).reshape(-1,1536) for z in(P,Q)); f=apprendre(P,np.concatenate([Q,autres])); sig.append(f); c={n:v.cell_contents for n,v in zip(f.__code__.co_freevars,f.__closure__)}; W=globals().setdefault("W",[]); W.append(c)
import pickle;pickle.dump(W,open('W.pkl','wb'));print(W[0].keys())
