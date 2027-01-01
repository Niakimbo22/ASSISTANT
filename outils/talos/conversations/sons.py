import sys,glob,io,numpy as np
sys.path.insert(0,'/home/claude/assistant/outils/talos')
import pyarrow.parquet as pq, soundfile as sf
from scipy.signal import resample_poly
def l16(s):
    a,sr=sf.read(s,dtype='float32'); a=a.mean(1) if a.ndim>1 else a
    if sr!=16000:
        g=np.gcd(sr,16000); a=resample_poly(a,16000//g,sr//g)
    return a.astype(np.float32)
q=sys.argv[1]; rng=np.random.default_rng(1)
if q=='mus':
    m=[]
    for f in sorted(glob.glob('son/genres/*/*.wav')+glob.glob('son/genres/*/*.au')):
        if '/._' in f or f.split('/')[2] in('classical','jazz'): continue
        try: a=l16(f)[:28*16000]
        except Exception: continue
        if len(a)==28*16000: m.append((a/(np.abs(a).max()+1e-9)*30000).astype(np.int16))
    m=np.stack(m); m=m[rng.permutation(len(m))]; np.save('musique.npy',m); print(m.shape)
elif q=='lu':
    for part in('test','dev'):
        out=[]
        for b in pq.ParquetFile(f'dl/{part}.parquet').iter_batches(batch_size=32,columns=['audio']):
            for r in b.to_pylist():
                a=l16(io.BytesIO(r['audio']['bytes'])); out.append((a/(np.abs(a).max()+1e-9)*20000).astype(np.int16))
        np.save(f'fr_{part}.npy',np.concatenate(out)); print(part,sum(map(len,out))/16000/3600,flush=True)
else:
    # Conversations : la parole de chacun, sans ses longs silences.
    out=[]; mots=0
    for f in sorted(glob.glob(f'dl/r{q}*.parquet')):
        for b in pq.ParquetFile(f).iter_batches(batch_size=1,columns=['audio','segments']):
            for r in b.to_pylist():
                a=l16(io.BytesIO(r['audio']['bytes'])); p=np.percentile(np.abs(a[::7]),99.9)+1e-6; a=np.clip(a/p*12000,-32768,32767).astype(np.int16)
                fin=0
                for s in r['segments']:
                    d=max(fin,int((s['start']-.4)*16000)); e=int((s['end']+.4)*16000)
                    if e>d: out.append(a[d:e]); fin=e
                mots+=sum(len(s['words']) for s in r['segments'])
        print(f,round(sum(map(len,out))/16000/3600,2),'h',mots,'mots',flush=True)
    np.save(f'conv_{q}.npy',np.concatenate(out))
