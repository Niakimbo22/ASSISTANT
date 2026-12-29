import pickle,numpy as np
def dec(s,v,se,voix='dur',fort=None,rattrape=None,faible=.5,portee=62,bas=0,repvoix=0):
    out=[];suite=0;tenu=prec=vx=0.;garde=0;prem=-1;proch=0;av=0.;pv=0.
    pl=min(se*.8,rattrape or 9)
    for t,x in enumerate(s,1):
        a,av=av,x;w=False
        if t>=garde and t>=proch and max(a,x)>=se*faible and min(a,x)>=se*faible/2:
            if prem>=0 and 10<=t-prem<=portee and max(v[t-1],v[t-2] if t>1 else 0,pv)>=repvoix:w=True
            else: prem,proch,pv=t,t+10,max(v[max(0,t-2):t+6])
        if not w:
            if x<pl: suite=0;tenu=vx=0.;continue
            suite+=1
            if suite>=2: tenu=max(tenu,min(prec,x))
            prec=x; vx=max(vx,v[t-1])
            if suite>=2 and t>=garde:
                if voix=='dur': w=.65*tenu+.35*vx>=se and vx>=.5
                elif voix=='sans': w=tenu>=se
                elif voix=='bas': w=tenu>=se and vx>=bas or tenu>=(fort or 9)
                else: w=tenu>=fort or tenu>=se and vx>=.3 or (rattrape is not None and tenu>=rattrape and vx>=.6)
        else: suite=2
        if w: garde=t+25;prem=-1;proch=garde;out.append(t)
    return out
