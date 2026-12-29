import sys; sys.argv=['x']
exec(open('sigw.py').read())
from decision import dec
A=M; Nv=lambda z:np.maximum(M(z),NN(z)); NN=Modele('models/final.onnx'); r3=np.random
conds={'calme':dict(crete_db=-14,bruit_lsb=5),'loin':dict(crete_db=-45,bruit_lsb=5,piece=.75),'mus 10':dict(crete_db=-14,bruit_lsb=5,mus=1,snr=10),'mus 5':dict(crete_db=-14,bruit_lsb=5,mus=1,snr=5),'mus 0':dict(crete_db=-14,bruit_lsb=5,mus=1,snr=0),'mus -5':dict(crete_db=-20,bruit_lsb=5,mus=1,snr=-5),'mus -10':dict(crete_db=-20,bruit_lsb=5,mus=1,snr=-10)}
for nom,k in conds.items():
    r=np.random.default_rng(5); z={'avant':[], 'après':[]}
    for e in E:
        for i in range(N):
            x,n=scene(e[i],r,**k); F=np.asarray(fenetres(embeddings(np.clip(x,-32768,32767).astype(np.int16))),np.float32); v=sig[i](F.reshape(-1,1536)); l=n//1280-16
            for q,mo,o in(('avant',A,dict(se=.85)),('après',Nv,dict(se=.85,voix='bas',bas=.2 if 'mus' in nom else .3))):
                t=dec(mo(F),v,**o); z[q].append((any(y<=l for y in t),bool(t)))
    print(nom,{q:'/'.join(f'{100*y:.0f}' for y in np.mean(w,0)) for q,w in z.items()},flush=True)
for k,dep in(('fr',0),('mix',int(3.75*45000)),('mus',228000)):
    f=fenetres(np.load(f'emb_{k}.npy')[dep:].astype(np.float32)); h=len(f)*.08/3600; o2=[]
    for mo,o in((A,dict(se=.85)),(Nv,dict(se=.85,voix='bas',bas=.3 if k=='fr' else .2))):
        s=mo(f); i=np.nonzero(s>.05)[0]; n=0
        for g in np.split(i,np.nonzero(np.diff(i)>130)[0]+1):
            a,z_=max(0,g[0]-1),g[-1]+3
            for q in range(5): n+=len(dec(s[a:z_],sig[q](f[a:z_].reshape(-1,1536)),**o))
        o2.append(round(n/5/h,2))
    print('faux/h',k,'avant/après',o2,flush=True)
