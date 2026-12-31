s=open('juger.py').read(); a,b=s.split("for ch,seuils in")
import sys; sys.argv=['x']; exec(a)
o,n=Modele('models/talos.onnx'),Modele('models/final.onnx')
class Duo:
    def __init__(s,d): s.d=d
    def __call__(s,x):
        p,q=np.clip(o(x),1e-6,1-1e-6),np.clip(n(x),1e-6,1-1e-6)
        l=lambda z:np.log(z/(1-z)); return np.maximum(p,1/(1+np.exp(-(l(q)-s.d))))
for d in(0,.8,1.6):
    m=Duo(d); r=[]
    for k,L in X.items():
        q=[(reveils(m(y),.85),l) for y,l in L]; r.append(f"{k} {np.mean([any(t<=l for t in y) for y,l in q]):.0%}/{np.mean([bool(y) for y,l in q]):.0%}")
    A=m(ac); print('duo',d,' | '.join(r),'||',' '.join(f"{k} {len(reveils(m(x),.85))/(len(x)*.08/3600):.2f}" for k,x in F.items()),f'vidéos {np.sum(A>=.85)/(len(A)*1.28/3600):.2f}',flush=True)
