"""La règle de réveil de l'app (`DecisionReveil`, sans voix apprise), rejouée sur les sons de mesurer.py.

    python regle.py talos.onnx seuil [seuil …]

- « 1er appel » : « Talos » dit une fois ; « en deux » : le même dit deux fois, dans la même ambiance ;
- faux réveils par heure, avec et sans la règle de répétition."""
import sys

import numpy as np

from features import Ambiances, augmenter, embeddings, placer
from mesurer import CONDITIONS, Modele, fenetres


def reveils(scores, seuil, repetition=True):
    """Les trames où l'app se réveille. Doit suivre DecisionReveil.kt."""
    sortie, suite, tenu, precedent, garde, premier, silence, avant = [], 0, 0.0, 0.0, 0, -1, True, 0.0
    for t, s in enumerate(scores, 1):
        a, avant = avant, s
        reveil = False
        if s < seuil * 0.25:
            silence = True
        if repetition and t >= garde and silence and max(a, s) >= seuil * 0.5 and min(a, s) >= seuil * 0.25:
            silence = False
            if premier >= 0 and 10 <= t - premier <= 62:
                reveil = True
            else:
                premier = t
        if not reveil:
            if s < seuil * 0.9:
                suite, tenu = 0, 0.0
                continue
            suite += 1
            if suite >= 2:
                tenu = max(tenu, min(precedent, s))
            precedent = s
            reveil = suite >= 2 and t >= garde and tenu >= seuil
        else:
            suite = 2
        if reveil:
            garde, premier, silence = t + 25, -1, False
            sortie.append(t)
    return sortie


def appels(maxi=150):
    """[condition] → liste de (scores d'un appel, scores du même répété 2 s plus tard), en embeddings."""
    fonds = Ambiances("test", "data/fr_test_audio.npy")
    sortie = {}
    for cond, (genre, ecart) in CONDITIONS.items():
        rng = np.random.default_rng(7)
        sortie[cond] = []
        for nom in ("c_pos_st_test", "c_pos_pi_test"):
            for c in np.load(f"data/{nom}.npy", allow_pickle=True)[:maxi]:
                un, deux = (placer(np.pad(augmenter(c, rng, fonds), (0, 9600)), rng, fonds, n=45600, genre=genre, ecart=ecart - 2) for _ in range(2))
                sortie[cond].append((fenetres(embeddings(un)), fenetres(embeddings(np.concatenate([un, deux])))))
    return sortie


if __name__ == "__main__":
    m = Modele(sys.argv[1])
    seuils = [float(x) for x in sys.argv[2:]] or [0.85]
    dits = {k: [(m(a), m(b)) for a, b in v] for k, v in appels().items()}
    parole = {k: m(fenetres(np.load(f"data/{f}.npy"))) for k, f in (("français lu", "fr_test"), ("français + bruit", "fr_test_bruit"))}
    for s in seuils:
        print(f"== {sys.argv[1]}, seuil {s}")
        for k, v in dits.items():
            print(f"  {k:11s} 1er appel {np.mean([bool(reveils(a, s)) for a, _ in v]):4.0%} | en deux {np.mean([bool(reveils(b, s)) for _, b in v]):4.0%}")
        for k, x in parole.items():
            h = len(x) * 0.08 / 3600
            print(f"  faux/h {k} : {len(reveils(x, s)) / h:.2f} (sans répétition {len(reveils(x, s, False)) / h:.2f})", flush=True)
