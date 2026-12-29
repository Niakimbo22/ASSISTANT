import torch,numpy as np
exec(open('passe1.py').read().split("pos=np.concatenate")[0].replace('int(sys.argv[1])','0'))
a=torch.load('b_2.pt'); b=base.state_dict()
m=E.Classifieur(); m.load_state_dict({k:.25*b[k]+.75*a[k] for k in b}); E.caler(m,.93,.85); E.exporter(m,'models/final.onnx'); torch.save(m.state_dict(),'final.pt')
