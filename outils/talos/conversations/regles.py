"""Variantes de règle avec voix apprise."""
from evv import *
def regle2(s,se,v=None,vmin=.3,sur=9,rep=True,vrep=.1,faible=.5,creux=.25,**_):
    out=[];suite=0;tenu=prec=vx=0.;garde=0;prem=-1;av=0.;bas=True
    for t in range(1,len(s)+1):
        x=s[t-1];a,av=av,x;w=r=False
        if x<se*creux: bas=True
        if rep and t>=garde and max(a,x)>=se*faible and min(a,x)>=se*faible/2 and bas and (v is None or v(t-1)>=vrep):
            if prem>=0 and 10<=t-prem<=62: w=r=True
            else: prem=t
            bas=False
        if not w:
            if x<se*.9: suite=0;tenu=vx=0.;continue
            suite+=1
            if suite>=2: tenu=max(tenu,min(prec,x))
            prec=x
            if v is not None: vx=max(vx,v(t-1))
            w=suite>=2 and t>=garde and tenu>=se and (v is None or vx>=vmin or tenu>=sur)
        else: suite=2
        if w: garde=t+25;prem=-1;bas=False;out.append((t,r))
    return out
