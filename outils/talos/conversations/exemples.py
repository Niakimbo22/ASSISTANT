"""feat2.py pos|neg <clips> <variantes> <graine> <sortie>"""
from piece import *
kind,src,nv,gr,out=sys.argv[1],sys.argv[2],int(sys.argv[3]),int(sys.argv[4]),sys.argv[5]
r=np.random.default_rng(gr); C=np.load(src,allow_pickle=True); L=Lieu('train','conv_train.npy'); X=[]
for c in C:
    for _ in range(nv):
        n=N_AUDIO if kind=='pos' else max(N_AUDIO,len(c)+12000)
        a=np.zeros(n+4000); c2=c[-(n-4400):].astype(float); e=n-int(r.integers(0,3600)) if kind=='pos' else int(r.integers(len(c2),n+1)); a[e-len(c2):e]=c2; fort=niveau(c2)
        # La phrase s'enchaîne, ou quelqu'un parlait juste avant.
        if r.random()<.3: k=len(a)-e; f=L.ext(k,r,'v'); a[e:]+=f/niveau(f)*fort*r.uniform(.5,1.2)
        if r.random()<.15 and e-len(c2)>3000: k=e-len(c2)-int(r.integers(0,1600)); f=L.ext(k,r,'v'); a[:k]+=f/niveau(f)*fort*r.uniform(.3,1)
        a=L.eq(L.piece(a,r),r)[:n]; a=fini(L.fond(a,r,fort=niveau(a[max(0,e-len(c2)):e])),r); E=embeddings(a)
        if kind=='pos': X.append(E[-16:])
        else: X+= [E[d:d+16] for d in r.permutation(len(E)-15)[:5]]
np.save(out,np.array(X,np.float16)); print(out,len(X),flush=True)
