"""python feat.py pos|neg <clips> <variantes> <graine> <sortie> <train|test>"""
import sys,numpy as np
sys.path.insert(0,'/home/claude/assistant/outils/talos')
from features import embeddings,reverb,niveau,bruit,N_AUDIO
from scipy.signal import butter,sosfilt
kind,src,nv,gr,out,part=sys.argv[1],sys.argv[2],int(sys.argv[3]),int(sys.argv[4]),sys.argv[5],sys.argv[6]
rng=np.random.default_rng(gr); C=np.load(src,allow_pickle=True)
MUS=np.load('musique.npy',mmap_mode='r'); MUS=MUS[:650] if part=='train' else MUS[650:]
V=np.load('fr_dev.npy',mmap_mode='r') if part=='train' else np.load('fr_test.npy',mmap_mode='r')
hp=[butter(2,f,btype='high',fs=16000,output='sos') for f in(250,450,700)]
def ext(a,n): d=int(rng.integers(0,len(a)-n)); return np.asarray(a[d:d+n],np.float64)
def scene(c,n,fin):
    a=c.astype(float)
    if rng.random()<.45: a=reverb(a,rng)
    if rng.random()<.25: a=sosfilt(butter(4,[rng.uniform(80,400),rng.uniform(3000,7500)],btype='band',fs=16000,output='sos'),a)
    a=a[-(n-4400):]; b=np.zeros(n); e=n-int(rng.integers(0,3600)) if fin else int(rng.integers(len(a),n+1)); b[e-len(a):e]=a; fort=niveau(a)
    g=rng.choice(['calme','souffle','musique','voix'],p=[.15,.12,.53,.2])
    if g=='souffle': f=bruit(n,rng); sn=rng.uniform(0,24)
    elif g=='musique':
        f=ext(MUS[rng.integers(len(MUS))],n); sn=rng.uniform(-13,15)
        # Le haut-parleur d'un téléphone n'a presque pas de basses.
        if rng.random()<.5: f=sosfilt(hp[rng.integers(3)],f)
    elif g=='voix': f=ext(V,n); sn=rng.uniform(1,20)
    if g!='calme': b+=f/niveau(f)*fort/10**(sn/20)
    if rng.random()<.3 and e<n-200: f=ext(V,n-e); b[e:]+=f/niveau(f)*fort*rng.uniform(.5,1.2)
    b=b/(np.abs(b).max()+1e-9)*10**(rng.uniform(-40,-1)/20)*32767+rng.standard_normal(n)*rng.uniform(1,20)
    return np.clip(b,-32768,32767).astype(np.int16)
X=[]
for i,c in enumerate(C):
    for _ in range(nv):
        if kind=='pos': X.append(embeddings(scene(c,N_AUDIO,True))[-16:])
        else:
            n=max(N_AUDIO,len(c)+12000); E=embeddings(scene(c,n,False)); 
            for d in rng.permutation(len(E)-15)[:5]: X.append(E[d:d+16])
np.save(out,np.array(X,np.float16)); print(out,len(X),flush=True)
