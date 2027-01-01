import juge,evv,regles
from evv import *
def go(lab,m,se=.85,**k):
    vm=k.pop('vmin',.3); print(lab,se,vm,k,'\n  ',rappelv(m,se,vm,**k),'\n  ',fauxv(m,lab,se,vm,**k),flush=True)
evv.regle=regles.regle2
def r(f,s,se,**k):
    juge.regle,z=regles.regle2,juge.regle
    try: return juge.rapide(f,s,se,**k)
    finally: juge.regle=z
evv.rapide=r
if __name__=='__main__':
    n1=Modele('models/n1.onnx')
    go('n1',n1,rep=False); go('n1',n1,vrep=.3); go('n1',n1,vrep=.1); go('n1',n1,vrep=.1,sur=.97); go('n1',n1,vrep=.1,vmin=.1); go('n1',n1,vrep=.1,sur=.95,faible=.7)
