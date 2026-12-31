import sys,numpy as np,pickle
import mes
from mes import *
from scipy.signal import butter,sosfilt
mes.MUS=np.load('musique.npy',mmap_mode='r')[650:]
CL=list(np.load('data/te_pos_pi.npy',allow_pickle=True)[:130])+list(np.load('data/te_pos_st.npy',allow_pickle=True)[:120])
conds={'calme':dict(crete_db=-14,bruit_lsb=5),'très loin':dict(crete_db=-50,bruit_lsb=5,piece=.8)}
for s in(10,5,0,-5,-10): conds[f'mus {s}']=dict(crete_db=-20,bruit_lsb=5,mus=1,snr=s)
try: X=pickle.load(open('X.pkl','rb'))
except Exception:
    X={}
    for k,o in conds.items():
        r=np.random.default_rng(11); X[k]=[]
        for c in CL:
            x,n=scene(c,r,**o); X[k].append((np.asarray(fenetres(embeddings(np.clip(x,-32768,32767).astype(np.int16))),np.float16),n//1280-16))
    pickle.dump(X,open('X.pkl','wb'))
ac=np.memmap('dl/acav.part',dtype='<f2',mode='r',offset=128); ac=np.asarray(ac[:len(ac)//1536*1536].reshape(-1,16,96)[-120000:])
v=np.load('dl/validation_set_features.npy',mmap_mode='r'); v=np.asarray(v[int(len(v)*.7):])
F={'français 10h':np.load('emb_fr.npy'),'fr+mus':np.load('emb_mix.npy')[int(3.75*45000):],'musique':np.load('emb_mus.npy')[228000:],'conversation':v}
F={k:fenetres(x) for k,x in F.items()}
for ch,seuils in [(a.split(':')[0],[float(z) for z in a.split(':')[1].split(',')]) for a in sys.argv[1:]]:
    m=Modele(ch); S={k:[(m(a),l) for a,l in L] for k,L in X.items()}; N={k:m(x) for k,x in F.items()}; A=m(ac)
    for se in seuils:
        r=[]
        for k,L in S.items():
            q=[(reveils(s,se),l) for s,l in L]; r.append(f"{k} {np.mean([any(t<=l for t in a) for a,l in q]):.0%}/{np.mean([bool(a) for a,l in q]):.0%}")
        print(ch[-12:],se,' | '.join(r),'|| faux/h',' '.join(f"{k} {len(reveils(x,se))/(len(x)*.08/3600):.2f}" for k,x in N.items()),f'vidéos {np.sum(A>=se)/(len(A)*1.28/3600):.2f}',flush=True)
