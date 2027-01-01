from piece import *; import pickle
L=Lieu('test','conv_test.npy'); CL=list(np.load('data/te_pos_pi.npy',allow_pickle=True)[:120])+list(np.load('data/te_pos_st.npy',allow_pickle=True)[:120]); X={}
K={'calme':(0,None,-14),'pièce':(1,None,-20),'pièce loin':(2,None,-40),'mus 10':(1,('mus',10),-14),'mus 5':(1,('mus',5),-14),'mus 0':(1,('mus',0),-14),'mus -5':(1,('mus',-5),-14),'télé 10':(1,('voix',10),-14),'télé 5':(1,('voix',5),-14)}
for k,(pi,fo,cr) in K.items():
    r=np.random.default_rng(11); X[k]=[]
    for c in CL:
        c=c.astype(float); un=np.r_[np.zeros(int(2.2*S)),c,np.zeros(int(1.5*S))]; n1=len(un)
        a=np.r_[un,c,np.zeros(S)]
        if pi: ir=L.ir[r.integers(len(L.ir))].astype(float).copy(); ir[:40]*=(.3 if pi==2 else 1); a=fftconvolve(a,ir)[:len(a)]
        fort=niveau(a[int(2.2*S):int(2.2*S)+len(c)])
        if fo: a=L.fond(a,r,fort=fort,snr=fo[1],quoi=fo[0])
        a=a/np.abs(a).max()*10**(cr/20)*32767+r.standard_normal(len(a))*8
        X[k].append((embeddings(np.clip(a,-32768,32767).astype(np.int16)).astype(np.float16),n1//1280-16))
    print(k,flush=True)
pickle.dump(X,open('XT.pkl','wb'))
