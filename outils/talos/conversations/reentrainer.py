"""passe.py <depart.onnx|rien> <sortie> <etapes> <c> <h> <graine> : réentraîne sur de vraies conversations, en trois tours."""
import sys,types,glob,numpy as np,torch,torch.nn as nn,onnx,time
from onnx import numpy_helper
dep,out,N,c,h,gr=sys.argv[1],sys.argv[2],int(sys.argv[3]),int(sys.argv[4]),int(sys.argv[5]),int(sys.argv[6])
src=open('/home/claude/assistant/outils/talos/entrainer.py').read().replace('ACAV = np.load("dl/acav.npy", mmap_mode="r")','ACAV = None').replace('N_ACAV = len(ACAV) - 300_000','')
E=types.ModuleType('E'); exec(src.split('if __name__')[0],E.__dict__); torch.set_num_threads(2); torch.manual_seed(gr); rng=np.random.default_rng(gr)
def charge(x):
    m=E.Classifieur(); m.load_state_dict({i.name:torch.from_numpy(numpy_helper.to_array(i).copy()) for i in onnx.load(x).graph.initializer}); return m
A=np.memmap('dl/acav.part',dtype='<f2',mode='r',offset=128); A=A[:len(A)//1536*1536].reshape(-1,16,96); NA=len(A)-120_000
pos=np.concatenate([np.load(f) for f in sorted(glob.glob('data/X_pos_*.npy'))]); pr=np.concatenate([np.load(f) for f in sorted(glob.glob('data/X_neg_*.npy'))])
F={'conv':[np.load(f) for f in sorted(glob.glob('data/fx_*.npy'))]+[np.load('emb_cv.npy'),np.load('emb_cvc.npy')],'lu':[np.load(f) for f in sorted(glob.glob('data/lu_*.npy'))]+[np.load('data/mus_tr.npy')]}
v=np.load('dl/validation_set_features.npy',mmap_mode='r'); F['lu'].append(np.asarray(v[:int(len(v)*.7)],np.float16))
W=np.lib.stride_tricks.sliding_window_view
F={k:np.concatenate(x) for k,x in F.items()}; FW={k:W(x,(16,96))[:,0] for k,x in F.items()}
print('pos',len(pos),'proches',len(pr),{k:round(len(x)*.08/3600,1) for k,x in F.items()},'général',NA,flush=True)
def tire(x,n): return np.asarray(x[np.sort(rng.integers(0,len(x),n))],np.float32)
def sc(m,x,n=None): return E.scores(m,x,8192)
def entrainer(m,src,steps,lr,lot=1024):
    opt=torch.optim.AdamW(m.parameters(),lr=lr/2,weight_decay=1e-2); pl=torch.optim.lr_scheduler.OneCycleLR(opt,lr,total_steps=steps,pct_start=.15); P=nn.BCEWithLogitsLoss(reduction='none')
    moy={k:x.clone() for k,x in m.state_dict().items()}; n=lot//4; t=time.time()
    for s in range(steps):
        m.train(); x=torch.from_numpy(np.concatenate([tire(pos,n)]+[tire(z,int(q*(lot-n))) for q,z in src])); y=torch.zeros(len(x)); y[:n]=.98
        x=x+.6*torch.randn_like(x)*(torch.rand(len(x),1,1)<.4); x=x.masked_fill(torch.rand(len(x),16,1)<.04,0.)
        z=m.logit(x).squeeze(1); p=torch.sigmoid(z.detach()); w=torch.ones(len(x)); w[n:]=(1+POIDS*s/steps)*(.3+3*p[n:])
        l=(P(z,y)*w).mean(); opt.zero_grad(); l.backward(); nn.utils.clip_grad_norm_(m.parameters(),2.); opt.step(); pl.step()
        with torch.no_grad():
            for k,q in m.state_dict().items(): moy[k].mul_(.998).add_(q,alpha=.002) if q.is_floating_point() else moy[k].copy_(q)
        if s%2000==0: print('  étape',s,round(float(l),4),round(time.time()-t),'s',flush=True)
    m.load_state_dict(moy); return m
POIDS=6
m=charge(dep) if dep!='rien' else E.Classifieur(c,h)
if dep=='rien': m=entrainer(m,[(.2,pr),(.35,A[:NA]),(.3,FW['conv']),(.15,FW['lu'])],N,2e-3)
dur=None
for t in range(3):
    b=[]
    for x in [A[i:i+50000] for i in range(0,NA,50000)]+[FW[k][i:i+50000] for k in FW for i in range(0,len(FW[k]),50000)]+[pr]:
        s=sc(m,x); b.append(np.asarray(x[s>.15],np.float16))
    b=np.concatenate(b); print('tour',t,'faux trouvés',len(b),flush=True); b=b[rng.permutation(len(b))[:60000]]; dur=b if dur is None else np.concatenate([dur,b])
    if t==0: k=sc(m,pos)>.02; print('positifs inaudibles écartés',np.mean(~k).round(3)); pos=pos[k]
    m=entrainer(m,[(.13,pr),(.2,A[:NA]),(.25,FW['conv']),(.1,FW['lu']),(.32,dur)],N,1.5e-3 if t<2 else 1e-3); torch.save(m.state_dict(),out+f'.{t}.pt')
E.exporter(m,out)
