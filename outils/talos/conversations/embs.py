"""embs.py <source.npy> <sortie> [chambre]  → un flux d'embeddings, même découpage que l'appli. chambre : pièce, distance, bruit de fond."""
import sys,numpy as np
sys.path.insert(0,'/home/claude/assistant/outils/talos')
from features import embeddings,reverb,bruit,niveau
S=16000; x=np.load(sys.argv[1],mmap_mode='r').reshape(-1); mode=sys.argv[3] if len(sys.argv)>3 else ''; h=float(sys.argv[4]) if len(sys.argv)>4 else 99
deb=float(sys.argv[5]) if len(sys.argv)>5 else 0
x=x[int(deb*3600*S):int((deb+h)*3600*S)]; M=np.load('musique.npy',mmap_mode='r')[650:].reshape(-1) if 'mus' in mode else None
out=[];p=60*S
for i in range(0,len(x)-p-20000,p):
    a=np.asarray(x[i:i+p+11120],np.float64); r=np.random.default_rng(i+1)
    if 'chambre' in mode:
        a=reverb(a,r); a=a*10**(r.uniform(-30,0)/20)+bruit(len(a),r)*r.uniform(5,60)
    if M is not None:
        d=r.integers(0,len(M)-len(a)); f=M[d:d+len(a)].astype(float); a=(a+f/niveau(f)*niveau(a)/10**(r.uniform(-8,10)/20))*.5
    out.append(embeddings(np.clip(a,-32768,32767).astype(np.int16))[:750].astype(np.float16))
np.save(sys.argv[2],np.concatenate(out)); print(sys.argv[2],len(out)/60,'h',flush=True)
