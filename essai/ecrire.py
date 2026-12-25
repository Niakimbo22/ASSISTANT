"""Écrire à Talos avec le vrai clavier d'Android : il s'ouvre, il ne cache rien, la réponse reste, la discussion se relit."""
import sys
from adbtel import *
R = sys.argv[1]
rates = 0

def verifier(quoi, ok):
    global rates
    rates += not ok
    print("OK  " if ok else "RATÉ", quoi, flush=True)

def clavier():
    return "mInputShown=true" in sh("dumpsys input_method")

def patienter(test, delai=15):
    fin = time.time() + delai
    while time.time() < fin:
        if test(): return True
        time.sleep(0.5)
    return False

def voir(motif, delai=20, taper=False):
    """Le plus petit élément qui correspond : le fond de la carte contient tous les textes à la fois."""
    fin = time.time() + delai
    while time.time() < fin:
        trouves = [n for n in ecran() if n.pkg == P and any(re.search(motif, t, re.I) for t in n.textes)]
        if trouves:
            n = min(trouves, key=lambda n: (n.b[2] - n.b[0]) * (n.b[3] - n.b[1]))
            if taper: n.toucher()
            return n
        time.sleep(1)
    return None

def ecrit():
    """Ce que contient le champ."""
    for n in ecran():
        if n.e.get("class") == "android.widget.EditText" and n.pkg == P: return n.e.get("text", "")
    return None

def taper(texte, lettre_a_lettre=True):
    if not lettre_a_lettre: sh("input text '" + texte.replace(" ", "%s") + "'")
    else:
        for c in texte: sh("input text '" + ("%s" if c == " " else c) + "'")
    time.sleep(1.5)
    return ecrit()

def hauteur_clavier():
    m = re.search(r"type=ime frame=\[\d+,(\d+)\]\[\d+,(\d+)\] visible=true", sh("dumpsys window InsetsStateController; dumpsys window"))
    return int(m.group(1)) if m else None

def ouvrir():
    sh(f"am start -W -a com.nico.assistant.action.ECRIRE -n {P}/com.nico.assistant.ui.assist.AssistActivity")

sh("settings put secure show_ime_with_hard_keyboard 1")
sh("input keyevent HOME"); time.sleep(2)
ouvrir()
verifier("le clavier s'ouvre tout seul", patienter(clavier))
time.sleep(2); photo(f"{R}/1-carte.png")
champ = voir("^Écrire à Talos$")
haut = hauteur_clavier()
print("champ", champ and champ.b, "clavier à", haut)
verifier("le champ est au-dessus du clavier", bool(champ) and (haut is None or champ.b[3] <= haut + 4))
for _ in range(3):
    print("tapé d'un coup :", taper("quelle heure est-il", False))
    for _ in range(25): sh("input keyevent DEL")
print("effacé :", ecrit())
lent = taper("quelle heure est-il"); print("lettre à lettre :", lent)
verifier("tout ce qui est tapé est là", (lent or "").lower() == "quelle heure est-il")
photo(f"{R}/2-tape.png")
verifier("le bouton Envoyer apparaît", voir("^Envoyer$", 15, taper=True) is not None)
verifier("il répond par écrit", voir(r"\bIl est\b|\d+ (h|heures?)\b") is not None)
photo(f"{R}/3-reponse.png")
time.sleep(12)
verifier("la réponse reste affichée", voir("Écouter la réponse", 6) is not None)
b = voir("^Voir toute la discussion$", 10, taper=True)
verifier("la discussion s'agrandit", b is not None and voir("^Fermer la discussion$", 10) is not None)
photo(f"{R}/4-discussion.png")
champ = voir("^Écrire à Talos$", 5)
if champ:
    champ.toucher(); patienter(clavier); time.sleep(1.5)
    taper("blablabla"); photo(f"{R}/5-discussion-clavier.png")
    voir("^Envoyer$", 10, taper=True)
    verifier("une phrase pas comprise se réessaie", voir("^Réessayer$") is not None)
    photo(f"{R}/6-pas-compris.png")
sh("input keyevent BACK"); time.sleep(1)
if devant() == P: sh("input keyevent BACK"); time.sleep(1.5)
verifier("retour referme tout", devant() != P)
ouvrir(); time.sleep(3)
b = voir("^Voir toute la discussion$", 8, taper=True)
verifier("en revenant, page blanche", b is not None and voir("Écris-moi comme tu me parles", 8) is not None)
photo(f"{R}/7-page-blanche.png")
voir("^Discussions passées$", 5, taper=True)
verifier("l'ancienne est dans l'historique", voir("^Quelle heure est-il$", 8, taper=True) is not None)
verifier("elle se rouvre", voir(r"\bIl est\b", 8) is not None)
photo(f"{R}/8-retrouvee.png")
sh("input keyevent BACK"); time.sleep(1)
if devant() == P: sh("input keyevent BACK"); time.sleep(1.5)
ouvrir(); time.sleep(3)
verifier("la carte propose les trois modes", all(voir(f"^{m}$", 5) for m in ("Voix", "Texte", "Écrire")))
voir("^Texte$", 5, taper=True)
# Le téléphone simulé n'a pas la dictée française : le micro s'ouvre, puis la carte le dit.
verifier("toucher Texte ouvre le micro", voir("prenant mon temps|^Je t'écoute|dictée", 12) is not None)
photo(f"{R}/9-mode-texte.png")
time.sleep(5); photo(f"{R}/9b-mode-texte.png")
voir("^Écrire$|^Écrire à Talos$", 5, taper=True)
verifier("on revient au clavier", voir("^Écrire à Talos$", 10) is not None)
time.sleep(2); photo(f"{R}/9c-retour-ecrire.png")
print("BILAN", rates, "ratés")
