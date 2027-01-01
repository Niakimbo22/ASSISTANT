"""Faux réveils par heure : règle actuelle et variantes, avec des voix apprises simulées."""
import sys,pickle,os,numpy as np
sys.path.insert(0,'/home/claude/assistant/outils/talos')
from mesurer import Modele,fenetres
O,N=Modele('models/talos.onnx'),Modele('models/talos_musique.onnx')
def duo(p,q,d):
    l=lambda z:np.log(np.clip(z,1e-6,1-1e-6)/(1-np.clip(z,1e-6,1-1e-6))); return np.maximum(p,1/(1+np.exp(-(l(q)-d))))
def regle(s,se,v=None,vmin=.3,faible=.5,rep=True,vrep=0,suite_min=2,plancher=.9,journal=None):
    """DecisionReveil : scores, seuil, voix (fonction trame→score) ; rend [(trame, par répétition)]."""
    out=[];suite=0;tenu=prec=vx=0.;garde=0;prem=-1;proch=0;av=0.;pv=0.
    for t in range(1,len(s)+1):
        x=s[t-1];a,av=av,x;w=r=False
        if rep and t>=garde and t>=proch and max(a,x)>=se*faible and min(a,x)>=se*faible/2:
            vv=1 if v is None or not vrep else max(v(t-1),v(max(0,t-2)))
            if prem>=0 and 10<=t-prem<=62:
                if vv>=vrep: w=r=True
            elif vv>=vrep: prem,proch=t,t+10
        if not w:
            if x<se*plancher: suite=0;tenu=vx=0.;continue
            suite+=1
            if suite>=suite_min: tenu=max(tenu,min(prec,x))
            prec=x
            if v is not None: vx=max(vx,v(t-1))
            w=suite>=suite_min and t>=garde and tenu>=se and (v is None or vx>=vmin)
        else: suite=2
        if w: garde=t+25;prem=-1;proch=garde;out.append((t,r))
    return out
def rapide(f,s,se,**k):
    """Seulement autour de ce qui dépasse un peu."""
    i=np.nonzero(s>se*.2)[0]; out=[]
    if not len(i): return out
    for g in np.split(i,np.nonzero(np.diff(i)>130)[0]+1):
        a,z=max(0,g[0]-2),g[-1]+3; v=k.get('v'); kk=dict(k)
        if v is not None: kk['v']=lambda t,a=a:v(f[a+t])
        out+=[(t+a,r) for t,r in regle(s[a:z],se,**kk)]
    return out
