from ev import *
W=pickle.load(open('W.pkl','rb')); XV=pickle.load(open('XV.pkl','rb'))
def sig(c):
    def f(F): F=np.asarray(F,np.float32).reshape(-1,1536); return 1/(1+np.exp(-(((F-c['m'])*c['e'])@c['w']+c['b'])))
    return f
SG=[sig(c) for c in W]
def rappelv(score,se,vmin,vmus=None,**k):
    o=[]
    for n,L in XV.items():
        a=b=0
        for i,e,l in L:
            f=fenetres(e.astype(np.float32)); s=score(f); v=SG[i](f); q=regle(s,se,v=lambda t:v[t],vmin=(vmus if 'mus' in n and vmus else vmin),**k); a+=any(t<=l for t,_ in q); b+=bool(q)
        o.append(f'{n} {a/len(L):.0%}/{b/len(L):.0%}')
    return ' | '.join(o)
CA={}
def fauxv(score,cle,se,vmin,noms=NEG,**k):
    o=[]
    for n in noms:
        if (cle,n) not in CA: f=fenetres(np.load(f'emb_{n}.npy',mmap_mode='r').astype(np.float32)); CA[cle,n]=(f,score(f))
        f,s=CA[cle,n]; h=len(f)*.08/3600
        o.append(f'{n} {np.mean([len(rapide(f,s,se,v=lambda F,g=g:float(g(F)[0]),vmin=vmin,**k)) for g in SG])/h:.2f}')
    return ' '.join(o)
