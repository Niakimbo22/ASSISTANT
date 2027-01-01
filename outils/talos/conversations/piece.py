"""Scènes : vraies pièces (MIT), distance, filtre, bruit, musique, télé. [part] train ou test : pièces, musiques et voix séparées."""
import sys,glob,numpy as np
sys.path.insert(0,'/home/claude/assistant/outils/talos')
from features import embeddings,reverb,bruit,niveau,N_AUDIO
from scipy.signal import fftconvolve,butter,sosfilt,resample_poly
import soundfile as sf
S=16000
class Lieu:
    def __init__(s,part,voix):
        g=lambda i:(i%6==0)==(part=='test'); s.ir=[]
        for i,f in enumerate(sorted(glob.glob('salles/*.wav'))):
            if not g(i): continue
            a,sr=sf.read(f,dtype='float32'); assert sr==S
            a=a[:S]; k=int(np.argmax(np.abs(a))); a=a[max(0,k-8):]; n=int(np.nonzero(np.abs(a)>np.abs(a).max()*1e-3)[0][-1])+1; s.ir.append(a[:n]/np.abs(a).max())
        M=np.load('musique.npy',mmap_mode='r'); s.mus=(M[:650] if part=='train' else M[650:]); s.v=np.load(voix,mmap_mode='r')
    def ext(s,n,r,q):
        if q=='mus': m=s.mus[r.integers(len(s.mus))]; m=np.resize(m,n) if n>len(m) else m
        else: m=s.v
        d=int(r.integers(0,len(m)-n+1)); return np.asarray(m[d:d+n],np.float64)
    def piece(s,a,r,p=(.3,.5,.2)):
        k=r.choice(3,p=p)
        if k==0: return a
        if k==2: return reverb(a,r)
        ir=s.ir[r.integers(len(s.ir))].astype(np.float64)
        if r.random()<.5: # plus loin : moins de son direct
            ir=ir.copy(); ir[:40]*=r.uniform(.15,1)
        return fftconvolve(a,ir)[:len(a)]
    def eq(s,a,r):
        if r.random()<.35: a=sosfilt(butter(2,[r.uniform(60,350),r.uniform(2800,7600)],btype='band',fs=S,output='sos'),a)
        return a
    def fond(s,a,r,fort=None,snr=None,quoi=None):
        """Ajoute un fond. a : le son ; fort : son niveau."""
        fort=fort or niveau(a); q=quoi or r.choice(['rien','souffle','mus','voix'],p=[.3,.25,.25,.2])
        if q=='rien': return a
        f=bruit(len(a),r) if q=='souffle' else s.ext(len(a),r,'mus' if q=='mus' else 'v')
        if q!='souffle' and r.random()<.5: f=s.piece(f,r,(0,.7,.3))
        if q=='mus' and r.random()<.4: f=sosfilt(butter(2,r.choice([250,450,700]),btype='high',fs=S,output='sos'),f)
        sn=snr if snr is not None else r.uniform(0,25) if q=='souffle' else r.uniform(-10,18) if q=='mus' else r.uniform(0,20)
        return a+f/niveau(f)*fort/10**(sn/20)
def fini(a,r,bas=-42,haut=-2):
    a=a/(np.abs(a).max()+1e-9)*10**(r.uniform(bas,haut)/20)*32767+r.standard_normal(len(a))*r.uniform(1,25)
    return np.clip(a,-32768,32767).astype(np.int16)
