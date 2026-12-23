"""Touche tout ce qui se touche dans Talos, écran par écran, et note ce qui casse."""
import sys, time, json
from adbtel import *
R, DUREE = sys.argv[1], int(sys.argv[2])
EVITER = re.compile(r"t[ée]l[ée]charger|d[ée]sinstaller|installer\b|talos \| .*lampe torche$", re.I)
debut, vus, faits, textes, journal, n_photo = time.time(), {}, set(), set(), [], 0
crash = len(plantages())

def signature(noeuds):
    return "¦".join(sorted({t[:40] for n in noeuds for t in (n.e.get("text"), n.e.get("content-desc")) if t and not re.search(r"\d", t)}))[:900]

def lancer():
    sh(f"am start -W -n {P}/com.nico.assistant.MainActivity"); time.sleep(1.5)

def noter(quoi):
    global crash
    c = plantages()
    if len(c) > crash:
        journal.append({"PLANTAGE_APRES": quoi, "trace": c[crash:][:2500]}); crash = len(c); print("PLANTAGE après", quoi, flush=True)

chemin = []
sans_nouveau = 0
while time.time() - debut < DUREE and sans_nouveau < 12:
    if devant() != P:
        journal.append({"sorti_vers": devant(), "apres": chemin[-1:] })
        sh("input keyevent BACK"); time.sleep(1)
        if devant() != P: lancer()
        continue
    if "mInputShown=true" in sh("dumpsys input_method | grep mInputShown"):
        photo(f"{R}/clavier-{n_photo:03d}.png"); sh("input keyevent BACK"); time.sleep(.6)
    ns = [n for n in ecran() if n.pkg == P]
    sig = signature(ns)
    for n in ns:
        for t in (n.e.get("text"), n.e.get("content-desc")):
            if t: textes.add(t)
    if sig not in vus:
        vus[sig] = n_photo
        photo(f"{R}/ecran-{n_photo:03d}.png"); n_photo += 1
    libres = [n for n in ns if n.touchable and n.nom and "EditText" not in n.e.get("class", "") and not EVITER.search(n.nom) and (n.nom[:60]) not in faits and n.b[3] - n.b[1] > 8]
    # Les réglages d'abord, les « Retour » en dernier : on va au fond de chaque écran.
    libres.sort(key=lambda n: (n.nom.startswith(("Retour", "Raccourcis", "Annuler", "Fermer")), n.nom != "Réglages"))
    cible = libres[0] if libres else None
    muet = next((n for n in ns if n.touchable and not n.nom and n.b[3] - n.b[1] > 8), None)
    if muet: journal.append({"bouton_sans_nom": muet.b, "ecran": vus[sig]})
    if cible:
        sans_nouveau = 0
        faits.add(cible.nom[:60]); chemin.append(cible.nom); journal.append({"touche": cible.nom, "ecran": vus[sig]})
        cible.toucher(); time.sleep(1.1); noter(cible.nom)
    else:
        defilable = next((n for n in ns if n.e.get("scrollable") == "true"), None)
        if defilable:
            sh("input swipe 540 1700 540 700 250"); time.sleep(.7)
            ns2 = [n for n in ecran() if n.pkg == P]
            if any(n.touchable and n.nom and n.nom[:60] not in faits and not EVITER.search(n.nom) for n in ns2) or signature(ns2) != sig: continue
        sans_nouveau += 1
        sh("input keyevent BACK"); time.sleep(1); noter("retour")
        if devant() != P: lancer()
json.dump(journal, open(f"{R}/exploration.json", "w"), ensure_ascii=False, indent=1)
open(f"{R}/textes.txt", "w").write("\n".join(sorted(textes)))
print(len(faits), "boutons touchés,", len(vus), "écrans,", sum("PLANTAGE_APRES" in j for j in journal), "plantages")
