import json
from piece import *; from generer import Supertonic,en_16k; from simuler_voix import FixeUn
from ev3 import moy,regles,fenetres
r=np.random.default_rng(5); st=Supertonic('test',threads=2); sil=lambda s:np.zeros(int(s*S))
def suite(ts):
    o=[sil(2.5)]
    for t in ts:
        for v in('M4','F4'): o+=[en_16k(st.lot(t,[st.styles[v]],np.array([1.08]),6,r)[0],st.freq,FixeUn()).astype(float)*.5,sil(2.6)]
    x=np.concatenate(o); return np.clip(x+r.standard_normal(len(x))*6,-32768,32767).astype(np.int16)
for n,ts in(('appels',['Talos','Talos !','Talos, mets un minuteur']),('bavardage',['Regarde le tableau, c\'est un vrai colosse','Ta loge est là-haut, à tout à l\'heure','On mange quoi ce soir, des pâtes ?','Il a mis ses talons dans la fosse'])):
    x=suite(ts); s=moy(fenetres(embeddings(x))); print(n,len(x)/S,'s',[t for t,_ in regles.regle2(s,.85)],s.max().round(3)); x.astype('<i2').tofile(f'{n}.pcm')
