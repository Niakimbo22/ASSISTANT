"""La mise à jour intégrée, du message jusqu'à l'installation par Android."""
import sys, time
from adbtel import *
R = sys.argv[1]
def etape(nom):
    photo(f"{R}/maj-{nom}.png"); print(nom, "·", [n.nom for n in ecran() if n.touchable][:14], flush=True)
sh(f"am start -W -n {P}/com.nico.assistant.MainActivity"); time.sleep(8); etape("1-ouverture")
n = None
for _ in range(8):
    n = attendre(r"mettre à jour|installer|télécharger la mise", 8)
    if n: break
    p = attendre(r"continuer|passer|commencer|c'est parti|suivant|terminer|fermer", 12, taper=True)
    print("passe", p.nom if p else [x.nom for x in ecran() if x.touchable][:6], flush=True); time.sleep(2)
etape("2-proposition")
if n: n.toucher(); print("touché", n.nom)
for i in range(60):
    time.sleep(3)
    if devant() != P: break
    if i % 5 == 0: etape(f"3-telechargement-{i:02d}")
etape("4-android")
a = attendre(r"^(mettre à jour|installer|update|install)$", 30, taper=True); print("android :", a.nom if a else None)
time.sleep(15); etape("5-apres")
sh(f"am start -W -n {P}/com.nico.assistant.MainActivity"); time.sleep(8); etape("6-relance")
