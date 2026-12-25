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

def voir(motif, delai=20):
    fin = time.time() + delai
    while time.time() < fin:
        for n in ecran():
            if n.pkg == P and re.search(motif, n.nom, re.I): return n
        time.sleep(1)
    return None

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
champ = voir("Écrire à Talos")
haut = hauteur_clavier()
print("champ", champ and champ.b, "clavier à", haut)
verifier("le champ est au-dessus du clavier", bool(champ) and (haut is None or champ.b[3] <= haut + 4))
sh("input text 'quelle%sheure%sest-il'"); time.sleep(1); photo(f"{R}/2-tape.png")
b = attendre("^Envoyer$", 15)
verifier("le bouton Envoyer apparaît", b is not None)
if b: b.toucher()
verifier("il répond par écrit", voir(r"\bIl est\b|\d+ (h|heures?)\b") is not None)
photo(f"{R}/3-reponse.png")
time.sleep(12)
verifier("la réponse reste affichée", voir("Écouter la réponse", 6) is not None)
b = attendre("Voir toute la discussion", 10, taper=True)
verifier("la discussion s'agrandit", b is not None and voir("Nouvelle discussion", 10) is not None)
photo(f"{R}/4-discussion.png")
champ = voir("Écrire à Talos", 5)
if champ:
    champ.toucher(); patienter(clavier); time.sleep(1.5)
    sh("input text 'blablabla'"); time.sleep(1); photo(f"{R}/5-discussion-clavier.png")
    b = attendre("^Envoyer$", 10, taper=True)
    verifier("une phrase pas comprise se réessaie", voir("^Réessayer$") is not None)
    photo(f"{R}/6-pas-compris.png")
sh("input keyevent BACK"); time.sleep(1)
if devant() == P: sh("input keyevent BACK"); time.sleep(1.5)
verifier("retour referme tout", devant() != P)
ouvrir(); time.sleep(3)
verifier("la discussion est toujours là en revenant", voir("Voir toute la discussion", 8) is not None)
b = attendre("Voir toute la discussion", 5, taper=True); time.sleep(2)
photo(f"{R}/7-retrouvee.png")
b = attendre("Nouvelle discussion", 5, taper=True)
verifier("« Nouvelle » l'efface", voir("Écris-moi comme tu me parles", 8) is not None)
photo(f"{R}/8-vide.png")
print("BILAN", rates, "ratés")
