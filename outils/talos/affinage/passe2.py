import sys; sys.argv=['x','0']
s=open('passe1.py').read().split("m=base; dur=None")[0]; exec(s)
dev=np.concatenate([np.load('emb_dev0.npy'),np.load('emb_dev1.npy')]); D1=f(dev,1)
parole=np.concatenate([f(dev,4),reel]).astype(np.float16)
m=E.Classifieur(); m.load_state_dict(torch.load('affine_1.pt')); dur=None
for p in range(3):
    blocs=[gen[i:i+50000] for i in range(0,len(gen),50000)]+[D1[i:i+60000] for i in range(0,len(D1),60000)]+[f(np.concatenate([mix,mus]),1),f(val,1),pr]
    n=E.durs(m,blocs,seuil=.25); dur=n if dur is None else np.concatenate([dur,n])
    if p==0: k=E.scores(m,pos)>.05; print('écartés',np.mean(~k).round(3)); pos=pos[k]
    m=E.entrainer(pos,[(.15,pr),(.2,gen),(.3,parole),(.35,dur)],4500,depart=m)
    torch.save(m.state_dict(),f'b_{p}.pt')
E.exporter(m,'models/talos_b.onnx')
