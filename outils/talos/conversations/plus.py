import sys; src,out=sys.argv[1:3]; sys.argv=['x','rien']
import re,io,numpy as np
t=open('sons.py').read(); exec(t.split("q=sys.argv[1]")[0]); import pyarrow.parquet as pq
o=[]
for b in pq.ParquetFile(src).iter_batches(batch_size=1,columns=['audio','segments']):
    for r in b.to_pylist():
        a=l16(io.BytesIO(r['audio']['bytes'])); p=np.percentile(np.abs(a[::7]),99.9)+1e-6; a=np.clip(a/p*12000,-32768,32767).astype(np.int16); fin=0
        for s in r['segments']:
            d=max(fin,int((s['start']-.4)*16000)); e=int((s['end']+.4)*16000)
            if e>d: o.append(a[d:e]); fin=e
np.save(out,np.concatenate(o)); print(out,round(sum(map(len,o))/57.6e6,2),'h',flush=True)
