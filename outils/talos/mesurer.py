"""Mesure honnête d'un modèle : que des voix et des sons jamais vus à l'entraînement.

    python mesurer.py talos.onnx [ancien.onnx …]

- rappel : « Talos » dits par des voix réservées, posés dans une vraie ambiance, en continu ;
  selon l'ambiance : au calme, bruits réels, musique, voix derrière ;
- faux réveils par heure : 10 h de français lu, le même avec bruits et musique, 3 h de conversations anglaises, 100 h de son de
  vidéos (télé, musique, toutes langues ; fenêtres isolées, donc légèrement sous-estimé).

Une détection demande [SUITE] trames d'affilée au-dessus du seuil, comme dans l'app."""
import sys

import numpy as np
import onnxruntime as ort

from features import Ambiances, augmenter, embeddings, placer

SUITE = 2


def fenetres(flux):
    return np.lib.stride_tricks.sliding_window_view(flux, (16, 96))[:, 0]


class Modele:
    def __init__(self, chemin):
        self.s = ort.InferenceSession(chemin, providers=["CPUExecutionProvider"])
        i = self.s.get_inputs()[0]
        self.nom, self.lot = i.name, not isinstance(i.shape[0], int)

    def __call__(self, x):
        pas = 8192 if self.lot else 1
        return np.concatenate([np.ravel(self.s.run(None, {self.nom: np.asarray(x[i:i + pas], np.float32)})[0]) for i in range(0, len(x), pas)])


def lisser(s, suite=SUITE):
    """Le score que doivent atteindre [suite] trames consécutives."""
    return np.min(np.stack([s[i:len(s) - suite + 1 + i] for i in range(suite)]), 0) if len(s) >= suite else s[:0]


def reveils(s, seuil, garde=25):
    n, dernier = 0, -10**9
    for i in np.nonzero(s >= seuil)[0]:
        if i - dernier > garde:
            n += 1
        dernier = i
    return n


# Ambiance imposée : (genre, écart en dB entre le mot et le fond). Petit écart : fond presque aussi fort.
CONDITIONS = {"calme": ("calme", 0), "bruit 10": ("bruit", 10), "bruit 5": ("bruit", 5), "musique 10": ("musique", 10),
              "musique 5": ("musique", 5), "voix 10": ("voix", 10), "voix 5": ("voix", 5)}


def flux_positifs(noms, maxi=250):
    """Les mêmes clips dans chaque ambiance, avec des bruits, pièces et voix jamais entraînés."""
    fonds = Ambiances("test", "data/fr_test_audio.npy")
    sortie = {}
    for cond, (genre, ecart) in CONDITIONS.items():
        rng = np.random.default_rng(99)
        sortie[cond] = []
        for nom in noms:
            for c in np.load(f"data/{nom}.npy", allow_pickle=True)[:maxi]:
                # Le mot, puis 0,6 s de la même ambiance : le modèle a droit à toutes les trames autour.
                b = placer(np.pad(augmenter(c, rng, fonds), (0, 9600)), rng, fonds, n=45600, genre=genre, ecart=ecart - 2)
                sortie[cond].append(fenetres(embeddings(b)).astype(np.float32))
    return sortie


if __name__ == "__main__":
    pos = flux_positifs(["c_pos_st_test", "c_pos_pi_test"])
    pieges = flux_positifs(["c_neg_pi_test"])
    pieges = pieges["calme"] + pieges["voix 10"]
    fr, frb = np.load("data/fr_test.npy"), np.load("data/fr_test_bruit.npy")
    val = np.load("dl/validation_set_features.npy", mmap_mode="r")
    val = np.asarray(val[int(len(val) * 0.7):])
    acav = np.load("dl/acav.npy", mmap_mode="r")[-300_000:]
    h = lambda n: n * 0.08 / 3600
    for chemin in sys.argv[1:]:
        m = Modele(chemin)
        s_pos = {k: np.array([lisser(m(x)).max() for x in v]) for k, v in pos.items()}
        s_pie = np.array([lisser(m(x)).max() for x in pieges])
        s_fr, s_frb, s_val, s_ac = lisser(m(fenetres(fr))), lisser(m(fenetres(frb))), lisser(m(fenetres(val))), m(acav)
        print(f"== {chemin}")
        print("seuil |", " | ".join(CONDITIONS), "| mots proches || faux/h : français", f"({h(len(s_fr)):.0f} h)", "français + bruit", f"({h(len(s_frb)):.0f} h)", "conversation", "vidéos")
        for t in (0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.85, 0.9, 0.95):
            print(f"{t:.2f}  |", " | ".join(f"{np.mean(v >= t):4.0%}" for v in s_pos.values()), f"| {np.mean(s_pie >= t):4.0%} ||",
                  *[f"{reveils(x, t) / h(len(x)):6.2f}" for x in (s_fr, s_frb, s_val)], f"{np.sum(s_ac >= t) / (len(s_ac) * 1.28 / 3600):6.2f}", flush=True)
