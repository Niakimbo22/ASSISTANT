"""Mesure honnête d'un modèle : que des voix et des sons jamais vus à l'entraînement.

    python mesurer.py talos.onnx [ancien.onnx …]

- rappel : « Talos » dits par des voix réservées, posés dans une vraie ambiance, en continu ;
- faux réveils par heure : 10 h de français lu, 3 h de conversations anglaises, 100 h de son de
  vidéos (télé, musique, toutes langues ; fenêtres isolées, donc légèrement sous-estimé).

Une détection demande [SUITE] trames d'affilée au-dessus du seuil, comme dans l'app."""
import sys

import numpy as np
import onnxruntime as ort

from features import augmenter, embeddings, placer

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


def flux_positifs(noms):
    rng = np.random.default_rng(99)
    fonds = np.load("data/fr_test_audio.npy", mmap_mode="r")
    sortie = {}
    for nom in noms:
        sortie[nom] = []
        for c in np.load(f"data/{nom}.npy", allow_pickle=True):
            # Le mot, puis 0,6 s de suite : le modèle a droit à toutes les trames autour.
            b = placer(augmenter(c, rng, fonds), rng, fonds, n=36000)
            suite = (rng.standard_normal(9600) * 20).astype(np.int16)
            sortie[nom].append(fenetres(embeddings(np.concatenate([b, suite]))).astype(np.float32))
    return sortie


if __name__ == "__main__":
    pos = flux_positifs(["c_pos_st_test", "c_pos_pi_test", "c_neg_pi_test"])
    fr = np.load("data/fr_test.npy")
    val = np.load("dl/validation_set_features.npy", mmap_mode="r")
    val = np.asarray(val[int(len(val) * 0.7):])
    acav = np.load("dl/acav.npy", mmap_mode="r")[-300_000:]
    for chemin in sys.argv[1:]:
        m = Modele(chemin)
        if not m.lot:
            acav_, fr_, val_ = acav[::30], fr[: len(fr) // 4], val[: len(val) // 4]
        else:
            acav_, fr_, val_ = acav, fr, val
        s_pos = {k: np.array([lisser(m(x)).max() for x in v]) for k, v in pos.items()}
        s_fr, s_val, s_ac = lisser(m(fenetres(fr_))), lisser(m(fenetres(val_))), m(acav_)
        h = lambda n: n * 0.08 / 3600
        print(f"== {chemin}")
        print("seuil | rappel Supertonic / Piper | mots proches | faux/h français  conversation  vidéos")
        for t in (0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 0.95):
            r = [np.mean(s_pos[k] >= t) for k in pos]
            print(f"{t:.2f}  | {r[0]:.3f} / {r[1]:.3f} | {r[2]:.3f} | {reveils(s_fr, t) / h(len(s_fr)):6.2f} {reveils(s_val, t) / h(len(s_val)):6.2f} {np.sum(s_ac >= t) / (len(s_ac) * 1.28 / 3600):6.2f}", flush=True)
