import numpy as np,torch,torch.nn as nn,onnx,sys
from onnx import numpy_helper
sys.path.insert(0,'/home/claude/assistant/outils/talos'); torch.set_num_threads(2); torch.manual_seed(0); rng=np.random.default_rng(0)
import types
src=open('/home/claude/assistant/outils/talos/entrainer.py').read()
src=src.replace('ACAV = np.load("dl/acav.npy", mmap_mode="r")','ACAV = np.memmap("dl/acav.part",dtype="<f2",mode="r",offset=128)').replace('N_ACAV = len(ACAV) - 300_000','ACAV = ACAV[:len(ACAV)//1536*1536].reshape(-1,16,96)\nN_ACAV = len(ACAV) - 120_000').split('if __name__')[0]
E=types.ModuleType('E'); exec(src,E.__dict__)
base=E.Classifieur(); base.load_state_dict({i.name:torch.from_numpy(numpy_helper.to_array(i).copy()) for i in onnx.load('models/talos.onnx').graph.initializer})
f=E.fenetres
pos=np.concatenate([np.load('data/X_pos_pi.npy'),np.load('data/X_pos_st.npy')]); pr=np.concatenate([np.load('data/X_neg_pi.npy'),np.load('data/X_neg_st.npy')])
mix=np.load('emb_mix.npy')[:int(3.7*45000)]; mus=np.load('emb_mus.npy')[:225000]
val=np.load('dl/validation_set_features.npy',mmap_mode='r'); val=np.asarray(val[:int(len(val)*.7)],np.float16)
reel=np.concatenate([f(mix,2),f(mus,2),f(val,3)]).astype(np.float16); gen=np.asarray(E.ACAV[:E.N_ACAV:2])
print('pos',len(pos),'proches',len(pr),'réel',len(reel),'général',len(gen),flush=True)
s=E.scores(base,pos); print('positifs déjà >0,85 :',np.mean(s>.85).round(3),' <0,02 :',np.mean(s<.02).round(3))
m=base; dur=None
for p in range(2):
    blocs=[gen[i:i+50000] for i in range(0,len(gen),50000)]+[reel,f(np.concatenate([mix,mus]),1)[1::2],pr]
    n=E.durs(m,blocs,seuil=.05); dur=n if dur is None else np.concatenate([dur,n])
    # Un « Talos » que rien ne laisse deviner sous la musique n'apprend que des erreurs.
    if p==1: k=E.scores(m,pos)>.02; print('écartés',np.mean(~k).round(3)); pos=pos[k]
    m=E.entrainer(pos,[(.2,pr),(.3,gen),(.25,reel),(.25,dur)],int(sys.argv[1]),depart=m)
    torch.save(m.state_dict(),f'affine_{p}.pt')
E.exporter(m,'models/talos_n.onnx')
