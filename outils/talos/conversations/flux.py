"""flux2.py <train|test> <graine> <sortie> <sources...> : flux continus dans de vraies pièces"""
from piece import *
part,gr,out=sys.argv[1],int(sys.argv[2]),sys.argv[3]; L=Lieu(part,'conv_train.npy' if part=='train' else 'conv_test.npy'); O=[];p=30*S
for f in sys.argv[4:]:
    x=np.load(f,mmap_mode='r').reshape(-1)
    for i in range(0,len(x)-p-20000,p):
        r=np.random.default_rng([gr,i]); a=np.asarray(x[i:i+p+11120],np.float64); a=fini(L.fond(L.eq(L.piece(a,r),r),r),r); O.append(embeddings(a)[:375].astype(np.float16))
np.save(out,np.concatenate(O)); print(out,len(O)/120,'h',flush=True)
