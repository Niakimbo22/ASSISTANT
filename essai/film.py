"""Le premier lancement, comme quelqu'un qui découvre : tout voir, tout passer, arriver à l'accueil."""
import sys, time, subprocess
from adbtel import *
R = sys.argv[1]
sh(f"am start -n {P}/com.nico.assistant.MainActivity")
v = subprocess.Popen(["adb", "shell", "screenrecord --size 540x1200 --bit-rate 6000000 --time-limit 110 /sdcard/film.mp4"])
time.sleep(7)
def bouton(motif, attente=0):
    time.sleep(attente)
    # L'image bouge sans cesse : uiautomator attend le calme. Le grand bouton est toujours en bas.
    w, h = map(int, re.search(r"(\d+)x(\d+)", sh("wm size")).groups())
    sh(f"input tap {w // 2} {int(h * .945)}"); print("touché :", motif, flush=True)
for i, nom in enumerate(["montre-moi", "parler", "appeler", "raccourci", "idée", "chez toi"]):
    photo(f"{R}/film-{i + 1}.png"); bouton(nom, 5 if i != 2 else 9)
time.sleep(2)
sorti = devant() != P
print("OK aucune fenêtre d'Android par-dessus la présentation" if not sorti else "RATÉ sorti vers " + devant())
for i in range(8):
    photo(f"{R}/reglage-{i + 1}.png")
    n = attendre(r"^(continuer|plus tard|terminer)$", 15)
    if not n: print("RATÉ pas de bouton à l'étape", i + 1); break
    print("étape", i + 1, ":", n.nom, flush=True); n.toucher(); time.sleep(2)
    if n.nom == "Terminer": break
time.sleep(4)
photo(f"{R}/fin.png"); print("devant :", devant()); v.wait(timeout=130)
