"""10 personnes simulées apprennent leur voix, comme dans l'appli → W.pkl ; et leurs appels dans de vraies pièces → XV.pkl"""
import re,struct,pickle
from piece import *
from juge import O,fenetres
from simuler_voix import apprendre,FixeUn
from generer import Supertonic,en_16k
rng=np.random.default_rng(4);N=10
b=open('autres_voix.bin','rb').read(); n,t=struct.unpack('>ii',b[:8]); pas=np.frombuffer(b[8:8+4*t],'>f4'); autres=(np.frombuffer(b[8+4*t:],np.int8).reshape(n,t)*pas).astype(np.float32)
st=Supertonic('train',threads=1); noms=list(st.styles); gens=[]
for i in range(N):
    a,c=rng.choice(noms,2,replace=False); u=rng.uniform(.1,.5); gens.append((tuple((1-u)*x+u*y for x,y in zip(st.styles[a],st.styles[c])),rng.uniform(.9,1.13)))
K='/home/claude/assistant/app/src/main/java/com/nico/assistant/core/wake/ApprentissageVoix.kt'
P0=[p.replace('$mot','Talos') for p in re.findall(r'PhraseAApprendre\("« (.+?) »"',open(K).read())]
def dire(p,e=.12):
    v=rng.uniform(1-e,1+e,N)*1.08; return [en_16k(o,st.freq*h,FixeUn()) for o,(_,h) in zip(st.lot(p,[g[0] for g in gens],v,6,rng),gens)]
def flux(a,vol,br):
    x=np.r_[np.zeros(1280*20),a*float(vol),np.zeros(9600)]; x=x+rng.standard_normal(len(x))*(br+3); return np.asarray(fenetres(embeddings(np.clip(x,-32768,32767).astype(np.int16))),np.float32)
L=[dire(p) for p in P0]; W=[]
for i in range(N):
    P,Q=[],[]
    for p,l in zip(P0,L):
        for v,br in((1,0),(.35,40),(.7,150)):
            F=flux(l[i],v,br); s=O(F); k=int(s.argmax())
            if 'Talos' not in p: Q.append(F[::3])
            elif s[k]>.08: P.append(F[max(0,k-1):k+2]); Q.append(F[k+20::3])
    P,Q=(np.concatenate(z).reshape(-1,1536) for z in(P,Q)); f=apprendre(P,np.concatenate([Q,autres])); W.append({k:v.cell_contents for k,v in zip(f.__code__.co_freevars,f.__closure__)})
pickle.dump(W,open('W.pkl','wb')); print('voix apprises',W[0].keys(),flush=True)
LI=Lieu('test','conv_test.npy'); E=[dire(p,.2) for p in ('Talos','Talos !','Talos ?','Talos.')*2]
C={'calme':(0,None,-14),'pièce':(1,None,-20),'pièce loin':(2,None,-40),'mus 10':(1,('mus',10),-14),'mus 5':(1,('mus',5),-14),'mus 0':(1,('mus',0),-14),'télé 10':(1,('voix',10),-14)}; X={}
for k,(pi,fo,cr) in C.items():
    r=np.random.default_rng(12); X[k]=[]
    for e in E:
        for i,c in enumerate(e):
            c=c.astype(float); un=np.r_[np.zeros(int(2.2*S)),c,np.zeros(int(1.5*S))]; a=np.r_[un,c,np.zeros(S)]
            if pi: ir=LI.ir[r.integers(len(LI.ir))].astype(float).copy(); ir[:40]*=(.3 if pi==2 else 1); a=fftconvolve(a,ir)[:len(a)]
            if fo: a=LI.fond(a,r,fort=niveau(a[int(2.2*S):int(2.2*S)+len(c)]),snr=fo[1],quoi=fo[0])
            a=a/np.abs(a).max()*10**(cr/20)*32767+r.standard_normal(len(a))*8
            X[k].append((i,embeddings(np.clip(a,-32768,32767).astype(np.int16)).astype(np.float16),len(un)//1280-16))
pickle.dump(X,open('XV.pkl','wb')); print('FINI')
