import sys,numpy as np
sys.path.insert(0,'/home/claude/assistant/outils/talos')
from features import embeddings,niveau
S=16000;k=int(sys.argv[1]);f=np.load('fr_dev.npy',mmap_mode='r');h=len(f)//2;f=f[k*h:(k+1)*h];m=np.load('musique.npy',mmap_mode='r')[:650].reshape(-1);r=np.random.default_rng(50+k);out=[];p=60*S
for i in range(0,len(f)-p-20000,p):
    a=f[i:i+p+11120].astype(float)*10**(r.uniform(-25,0)/20)
    if r.random()<.3:
        d=int(r.integers(0,len(m)-len(a)));b=m[d:d+len(a)].astype(float);a+=b/niveau(b)*niveau(a)/10**(r.uniform(-3,12)/20);a*=.6
    out.append(embeddings(np.clip(a,-32768,32767).astype(np.int16))[:750].astype(np.float16))
np.save(f'emb_dev{k}.npy',np.concatenate(out));print(len(out))
