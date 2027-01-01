from juge import *
XT=pickle.load(open('XT.pkl','rb'))
def rappel(score,se=.85,**k):
    o=[]
    for n,L in XT.items():
        f=[fenetres(e.astype(np.float32)) for e,_ in L]; s=score(np.concatenate(f)); i=0; a=b=0
        for x,(e,l) in zip(f,L):
            q=regle(s[i:i+len(x)],se,**k); i+=len(x); a+=any(t<=l for t,_ in q); b+=bool(q)
        o.append(f'{n} {a/len(L):.0%}/{b/len(L):.0%}')
    return ' | '.join(o)
NEG=('cr','ctc','ct','lu','lumus','mus')
def faux(score,se=.85,noms=NEG,**k):
    o=[]
    for n in noms:
        f=fenetres(np.load(f'emb_{n}.npy',mmap_mode='r').astype(np.float32)); s=score(f); o.append(f'{n} {len(rapide(f,s,se,**k))/(len(f)*.08/3600):.2f}')
    return ' '.join(o)
if __name__=='__main__':
    for lab,sc in (('ancien',O),('duo calme',lambda x:duo(O(x),N(x),1.6)),('duo mus',lambda x:duo(O(x),N(x),0))):
        for rep in(True,False): print(lab,'répétition',rep,'\n  ',rappel(sc,rep=rep),'\n  ',faux(sc,rep=rep),flush=True)
