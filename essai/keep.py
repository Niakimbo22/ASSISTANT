"""Copie de Google Keep dans Trace, de bout en bout, avec le faux Keep (essai/fauxkeep)."""
import json, re, sys, time
from adbtel import P, sh, photo, attendre, ecran, devant, plantages

R = sys.argv[1]
KEEP, TRACE = "com.google.android.keep", "fr.niakimbo.ncos.trace"
rates = 0

def verifier(nom, ok, detail=""):
    global rates
    rates += not ok
    print(("OK    " if ok else "RATÉ  ") + nom + (f" : {detail}" if detail else ""), flush=True)

def numero(n):
    """Les mêmes notes que Notes.java."""
    if n % 10 == 7:
        cases = [(f"Article {n}.{i}", i % 4 == 0) for i in range(1, 61)]
        return f"Liste {n}", [c for c in cases if not c[1]] + [c for c in cases if c[1]]
    t = f"Début de la note {n}."
    for i in range(1, (400 if n % 5 == 0 else 2) + 1):
        t += ("\n" if i % 7 == 0 else " ") + f"Phrase {i} de la note {n}."
    return "" if n % 6 == 0 else f"Note {n}", [(l, None) for l in t.split("\n")]

def activer():
    sh(f"settings put secure enabled_accessibility_services {P}/com.nico.assistant.a11y.MusicAccessibilityService; settings put secure accessibility_enabled 1")

sh(f"am start -W -a com.nico.talos.action.COPIER_KEEP -p {P}"); time.sleep(4)
verifier("sans le droit de lire l'écran, Talos l'explique", attendre("Ouvrir le réglage", 20) is not None); photo(f"{R}/keep-1-droit.png")
sh("input keyevent HOME"); activer(); time.sleep(3)
sh(f"am start -W -a com.nico.talos.action.COPIER_KEEP -p {P}"); time.sleep(3)
bouton = attendre("C'est parti", 20)
verifier("prêt", bouton is not None); photo(f"{R}/keep-2-pret.png")
# Lire l'écran d'ici coupe les services d'accessibilité un instant : on le laisse revenir, et on n'y touche plus pendant la copie.
time.sleep(6)
debut = time.time()
if bouton: bouton.toucher()
k = 0
while time.time() - debut < 600:
    time.sleep(5); k += 1
    if k in (1, 3, 6, 12): photo(f"{R}/keep-3-copie-{k}.png")
    if devant() in (TRACE, P): break
duree = time.time() - debut
time.sleep(3); photo(f"{R}/keep-4-fin.png")
print(f"copie finie en {duree:.0f} s, devant : {devant()}")
verifier("Trace s'ouvre à la fin", devant() == TRACE, devant())
for _ in range(6):
    time.sleep(2)
    # La feuille entière est « touchable » aussi : le bouton est le plus petit.
    bons = [n for n in ecran() if n.touchable and re.search("Les ajouter|Passer", n.nom)]
    b = min(bons, key=lambda n: (n.b[2] - n.b[0]) * (n.b[3] - n.b[1]), default=None)
    photo(f"{R}/keep-5-trace-{_}.png")
    if not b: break
    b.toucher(); time.sleep(3)
    if "ajouter" in b.nom: break
time.sleep(4); photo(f"{R}/keep-6-ajoutees.png")
brut = sh(f"cat /data/data/{TRACE}/files/trace.json")
open(f"{R}/trace.json", "w").write(brut)
try: notes = json.loads(brut)["notes"]
except Exception as e: notes = []; print("notes illisibles", e)
lues = {}
for n in notes:
    blocs = [(b.get("texte", ""), b.get("fait", False) if b.get("genre") == "CASE" else None) for b in n.get("blocs", []) if b.get("texte", "").strip()]
    lues[(n.get("titre", ""), blocs[0][0] if blocs else "")] = blocs
verifier("40 notes", len(notes) == 40, str(len(notes)))
for n in range(1, 41):
    titre, attendu = numero(n)
    eu = lues.get((titre, attendu[0][0]))
    if eu != attendu:
        verifier(f"note {n} entière", False, "absente" if eu is None else f"{len(eu)} lignes sur {len(attendu)}")
if not rates: verifier("les 40 notes sont entières, dans leurs mots et leurs cases", True)
c = plantages()
verifier("Keep n'a rien vu passer (ni création, ni suppression, ni case)", KEEP not in c, c[:600] if KEEP in c else "")
print(f"BILAN {rates}")
