from ev2 import *
import rappel,regles
n1,n2=Modele('models/n1.onnx'),Modele('models/n2.onnx')
L=lambda z:np.log(np.clip(z,1e-6,1-1e-6)/(1-np.clip(z,1e-6,1-1e-6)))
def moy(x): return 1/(1+np.exp(-(L(n1(x))+L(n2(x)))/2))
if __name__=='__main__':
    print('— sans voix apprise')
    rappel.regle=lambda s,se,**k:regles.regle2(s,se,None,**k); rappel.rapide=lambda f,s,se,**k:evv.rapide(f,s,se,**k) 
    import juge
    for lab,m in(('n1',n1),('n2',n2),('moyenne',moy)):
        for se in(.7,.85): print(lab,se,'\n  ',rappel.rappel(m,se),'\n  ',rappel.faux(m,se),flush=True)
    print('— avec voix apprise')
    for lab,m in(('n2',n2),('moyenne',moy)):
        go(lab,m,vrep=.1); go(lab,m,vrep=.1,sur=.95)
    go('moyenne',moy,.7,vrep=.1); go('moyenne',moy,.7,vrep=.1,sur=.95)
