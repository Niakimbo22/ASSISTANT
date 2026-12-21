import sys,numpy as np,onnxruntime as o,time,kaldi_native_fbank as k,pyarrow.parquet as pq,collections
sys.path.insert(0,'scripts')
from flux_parole import lire
def fb(a):
    op=k.FbankOptions();op.frame_opts.dither=0;op.frame_opts.samp_freq=16000;op.frame_opts.window_type='hamming';op.mel_opts.num_bins=80;op.frame_opts.snip_edges=True
    f=k.OnlineFbank(op);f.accept_waveform(16000,(a*32768).tolist());f.input_finished()
    x=np.stack([f.get_frame(i) for i in range(f.num_frames_ready)]);return (x-x.mean(0)).astype(np.float32)
par=collections.defaultdict(list)
for f in('mls/test-00000-of-00001.parquet','mls/dev-00000-of-00001.parquet'):
  for b in pq.ParquetFile(f).iter_batches(batch_size=64,columns=['audio','speaker_id','chapter_id']):
    for r in b.to_pylist():
        if len(par[r['speaker_id']])<26: par[r['speaker_id']].append(r['audio']['bytes'])
gens=[g for g in par if len(par[g])>=26];print(len(gens),'personnes')
rng=np.random.default_rng(0)
def extrait(b,s):
    a=lire(b);n=int(s*16000);d=max(0,(len(a)-n)//2);a=a[d:d+n];return a/(abs(a).max()+1e-9)*rng.uniform(.1,.7)+rng.standard_normal(len(a))*rng.uniform(.0003,.004)
for m in sys.argv[1:]:
    so=o.SessionOptions();so.intra_op_num_threads=2;S=o.InferenceSession(m,so)
    print(m,[(i.name,i.shape) for i in S.get_inputs()],[(i.name,i.shape) for i in S.get_outputs()],S.get_modelmeta().custom_metadata_map)
    e=lambda a:(lambda v:v/np.linalg.norm(v))(np.ravel(S.run(None,{S.get_inputs()[0].name:fb(a)[None]})[0]))
    t=time.time();e(rng.standard_normal(48000)*.1);print('ms',(time.time()-t)*1000)
    R={g:(lambda v:v/np.linalg.norm(v))(np.mean([e(extrait(b,4)) for b in par[g][:7]],0)) for g in gens}
    for s in(0.7,1.2,2,3,4):
        soi,aut=[],[]
        for g in gens:
            for b in par[g][12:26]:
                v=e(extrait(b,s));
                for h in gens:(soi if h==g else aut).append(float(v@R[h]))
        soi,aut=np.array(soi),np.array(aut)
        print(f"{s}s soi p5 {np.quantile(soi,.05):.2f} med {np.median(soi):.2f} | autres med {np.median(aut):.2f} p95 {np.quantile(aut,.95):.2f} p99 {np.quantile(aut,.99):.2f} |",' '.join(f"{t:.2f}:{np.mean(soi>=t):.1%}/{np.mean(aut>=t):.1%}" for t in(.25,.3,.35,.4,.45,.5,.55)))
