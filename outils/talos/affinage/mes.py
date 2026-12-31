import sys,numpy as np
sys.path.insert(0,'/home/claude/assistant/outils/talos')
from features import embeddings,reverb,niveau
from mesurer import Modele,fenetres
from regle import reveils
M=Modele('models/talos.onnx')
C=[c for p,l,c in np.load('talos.npy',allow_pickle=True) if not l][:240:2]
MUS=np.load('musique.npy',mmap_mode='r')
S=16000
def scores(x): return M(fenetres(embeddings(np.clip(x,-32768,32767).astype(np.int16))))
def scene(c,rng,crete_db,bruit_lsb,mus=None,snr=0,piece=0):
    """2.2 s d'avant, mot, 1.5 s, encore le mot (2 appels)."""
    c=c.astype(float)
    if piece: 
        c=np.pad(c,(0,4000)); c=(1-piece)*c+piece*reverb(c,rng)
    c=c/np.abs(c).max()*10**(crete_db/20)*32767
    un=np.r_[np.zeros(int(2.2*S)),c,np.zeros(int(1.5*S))]; deux=np.r_[un,c,np.zeros(S)]
    x=deux+rng.standard_normal(len(deux))*bruit_lsb
    if mus is not None:
        k=rng.integers(len(MUS)); d=rng.integers(0,28*S-len(x)); f=MUS[k][d:d+len(x)].astype(float)
        x=x+f/niveau(f)*niveau(c)/10**(snr/20)
    return x,len(un)
def essai(nom,seuil=.85,trait=lambda x:x,**k):
    rng=np.random.default_rng(3);a=b=0;mx=[]
    for c in C:
        x,n=scene(c,rng,**k); x=trait(x); s=scores(x); r=reveils(s,seuil)
        u=(n//1280)-16+0
        a+=any(t<=u for t in r); b+=bool(r); mx.append(s.max())
    print(f"{nom:34s} 1er {a/len(C):4.0%}  2 appels {b/len(C):4.0%}  score médian {np.median(mx):.2f}",flush=True)
if __name__=='__main__':
    for cr in(-6,-20,-30,-40,-46,-52,-58): essai(f'calme crête {cr} dB',crete_db=cr,bruit_lsb=5)
    for cr in(-30,-40,-50): essai(f'loin (pièce) crête {cr}',crete_db=cr,bruit_lsb=5,piece=.7)
    for snr in(10,5,0,-5,-10): essai(f'musique écart {snr} dB',crete_db=-14 if snr>=0 else -20,bruit_lsb=5,mus=1,snr=snr)
