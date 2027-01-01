from rappel import *
import torch,types
src=open('/home/claude/assistant/outils/talos/entrainer.py').read().replace('ACAV = np.load("dl/acav.npy", mmap_mode="r")','ACAV = None').replace('N_ACAV = len(ACAV) - 300_000','')
E=types.ModuleType('E'); exec(src.split('if __name__')[0],E.__dict__)
def pt(f):
    d=torch.load(f); m=E.Classifieur(d['conv.0.weight'].shape[0],d['fin.5.weight'].shape[1]) ; m.load_state_dict(d); return lambda x:E.scores(m,x,8192)
if __name__=='__main__':
    for f in sys.argv[1:]:
        m=pt(f) if f.endswith('.pt') else Modele(f)
        for se in(.5,.85): print(f,se,'\n  ',rappel(m,se,rep=False),'\n  ',faux(m,se,rep=False),flush=True)
