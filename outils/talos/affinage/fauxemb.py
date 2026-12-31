import sys,numpy as np
sys.path.insert(0,'/home/claude/assistant/outils/talos')
from features import embeddings,niveau
S=16000; q=sys.argv[1]; rng=np.random.default_rng(6)
if q=='fr': x=np.load('fr_test.npy',mmap_mode='r')
elif q=='mus': x=np.load('musique.npy',mmap_mode='r').reshape(-1)[:int(6*3600*S)]
else:
    f=np.load('fr_dev.npy',mmap_mode='r')[:5*3600*S]; m=np.load('musique.npy',mmap_mode='r').reshape(-1)[-5*3600*S:]
    class X:
        def __len__(s): return len(f)
        def __getitem__(s,k):
            a=f[k].astype(float); b=m[k].astype(float); r=np.random.default_rng(k.start); return np.clip((a+b/niveau(b)*niveau(a)/10**(r.uniform(-8,10)/20))*.5,-32768,32767).astype(np.int16)
    x=X()
pas=60*S; rec=12400-1280+1280*0
out=[]
for i in range(0,len(x)-pas-20000,pas):
    out.append(embeddings(np.asarray(x[i:i+pas+11120]))[:750].astype(np.float16))
np.save(f'emb_{q}.npy',np.concatenate(out)); print(q,len(out)/60,'h')
