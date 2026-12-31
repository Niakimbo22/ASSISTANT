import sys,glob,io,numpy as np
sys.path.insert(0,'/home/claude/assistant/outils/talos')
import pyarrow.parquet as pq, soundfile as sf
from scipy.signal import resample_poly
rng=np.random.default_rng(1)
def l16(s):
    a,sr=sf.read(s,dtype='float32'); a=a.mean(1) if a.ndim>1 else a
    if sr!=16000:
        g=np.gcd(sr,16000); a=resample_poly(a,16000//g,sr//g)
    return a
for part,h in(('test',10),('dev',10)):
    out=[];n=0
    for b in pq.ParquetFile(f'son/{part}.parquet').iter_batches(batch_size=32,columns=['audio']):
        for r in b.to_pylist():
            a=l16(io.BytesIO(r['audio']['bytes'])); a=a/(np.abs(a).max()+1e-9)*20000
            out.append(a.astype(np.int16)); n+=len(a)
        if n>h*3600*16000: break
    np.save(f'fr_{part}.npy',np.concatenate(out)); print(part,n/16000/3600,flush=True)
m=[]
for f in sorted(glob.glob('son/genres/*/*.wav')+glob.glob('son/genres/*/*.au')):
    if '/._' in f: continue
    if f.split('/')[2] in('classical','jazz') : continue
    try: a=l16(f)[:28*16000]
    except Exception: continue
    if len(a)==28*16000: m.append((a/(np.abs(a).max()+1e-9)*30000).astype(np.int16))
m=np.stack(m); m=m[rng.permutation(len(m))]; np.save('musique.npy',m); print(m.shape)
from generer import Supertonic,en_16k
clips=[]
for part in('train','test'):
    st=Supertonic(part,threads=2)
    for k in range(25 if part=='train' else 25):
        t=['Talos','Talos !','Talos ?','Talos.','Talos, tu m\'entends ?'][k%5]
        for o in st.lot(t,[st.style(rng) for _ in range(6)],rng.uniform(.9,1.3,6),6,rng):
            c=en_16k(o,st.freq,rng)
            if len(c)>4000: clips.append((part,k%5==4,c))
np.save('talos.npy',np.array(clips,dtype=object),allow_pickle=True); print(len(clips))
