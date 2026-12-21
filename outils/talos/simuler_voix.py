"""Vérifie l'apprentissage de la voix (SignatureVoix.kt) sur des personnes simulées.

Chaque « personne » est un mélange fixe de voix Supertonic. Elle lit les 11 phrases de la séance ;
on mesure ensuite, sur d'autres phrases et dans d'autres ambiances, si Talos la reconnaît encore,
et s'il ignore les autres personnes et les faux réveils du modèle.

    python simuler_voix.py talos.onnx data/autres_voix.npy"""
import re
import sys

import numpy as np

from features import augmenter, embeddings, placer
from generer import Supertonic, en_16k
from mesurer import Modele, fenetres

KOTLIN = "/home/claude/assistant/app/src/main/java/com/nico/assistant/core/wake/ApprentissageVoix.kt"
NOUVELLES = ["Talos", "Talos, il est quelle heure ?", "Talos, allume la lampe du salon", "Talos !", "Dis Talos, tu peux monter le son ?", "Talos, t'es là ?"]
N = 14


def apprendre(P, Q, tours=250, retenue=0.02, pas=2.0):
    """La même descente de gradient que l'app."""
    X = np.concatenate([P, Q])
    m, e = X.mean(0), 1 / (np.sqrt(X.var(0) + 1e-3) * np.sqrt(X.shape[1]))
    Z = (X - m) * e
    y = np.r_[np.ones(len(P)), np.zeros(len(Q))]
    c = np.r_[np.full(len(P), 0.5 / len(P)), np.full(len(Q), 0.5 / len(Q))]
    w, b, v, vb = np.zeros(X.shape[1]), 0.0, np.zeros(X.shape[1]), 0.0
    for _ in range(tours):
        r = c * (1 / (1 + np.exp(-(Z @ w + b))) - y)
        v = 0.9 * v + Z.T @ r + retenue / 100 * w
        w -= pas * v
        vb = 0.9 * vb + r.sum()
        b -= pas * vb
    return lambda F: 1 / (1 + np.exp(-(((F - m) * e) @ w + b)))


def flux(a, volume, bruit, rng):
    a = np.r_[np.zeros(1280 * 20), a * volume, np.zeros(9600)]
    a = a + rng.standard_normal(len(a)) * (bruit + 3)
    F = fenetres(embeddings(a.clip(-32768, 32767).astype(np.int16)))
    return np.asarray(F, np.float32)


def main(chemin, autres):
    rng = np.random.default_rng(4)
    modele = Modele(chemin)
    autres = np.load(autres).reshape(-1, 1536).astype(np.float32)
    st = Supertonic("train", threads=2)
    noms = list(st.styles)
    gens = []
    for i in range(N):
        a, b = rng.choice(noms, 2, replace=False)
        t = rng.uniform(0.1, 0.5)
        gens.append((tuple((1 - t) * x + t * y for x, y in zip(st.styles[a], st.styles[b])), rng.uniform(0.9, 1.13)))
    phrases = re.findall(r'PhraseAApprendre\("« (.+?) »"', open(KOTLIN).read())
    phrases = [p.replace("$mot", "Talos") for p in phrases]

    def dire(texte, etalement=0.12):
        """Une prise par personne, avec sa hauteur de voix à elle."""
        v = rng.uniform(1 - etalement, 1 + etalement, N) * 1.08
        return [en_16k(o, st.freq * h, FixeUn()) for o, (_, h) in zip(st.lot(texte, [g[0] for g in gens], v, 6, rng), gens)]

    lectures = [dire(p) for p in phrases]
    essais = [dire(p, 0.2) for p in NOUVELLES for _ in range(2)]
    fonds = np.load("data/fr_test_audio.npy", mmap_mode="r")
    reponses = {}
    F_essais = []
    for e in essais:
        ligne = []
        for a in e:
            x = augmenter(a, rng, None)
            f = fonds[rng.integers(len(fonds))]
            x = x / (np.abs(x).max() + 1) * 10 ** (rng.uniform(-22, -3) / 20) * 32767
            x[: len(f)] += f[: len(x)] / (np.abs(f).max() + 1.0) * np.abs(x).max() * 10 ** (rng.uniform(-30, -10) / 20)
            ligne.append(flux(x, 1, rng.uniform(5, 60), rng))
        F_essais.append(ligne)
    faux = np.load("data/faux_reveils_test.npy").reshape(-1, 1536).astype(np.float32)
    voix = []
    for i in range(N):
        P, Q = [], []
        for p, l in zip(phrases, lectures):
            for volume, bruit in ((1, 0), (0.35, 40), (0.7, 150)):
                F = flux(l[i], volume, bruit, rng)
                s = modele(F)
                k = int(np.argmax(s))
                if "Talos" not in p:
                    Q.append(F[::3])
                elif s[k] > 0.08:
                    P.append(F[max(0, k - 1): k + 2])
                    Q.append(F[k + 20::3])
        P, Q = (np.concatenate(z).reshape(-1, 1536) for z in (P, Q))
        voix.append((P, Q))
    for retenue in (0.02, 0.2):
        for tours in (120, 250, 500):
            soi, autre, rejet = [], [], []
            for i, (P, Q) in enumerate(voix):
                s = apprendre(P, np.concatenate([Q, autres]), tours, retenue)
                rejet.append(np.mean(s(faux) < 0.5))
                for ligne in F_essais:
                    for j in range(N):
                        F = ligne[j]
                        haut = np.nonzero(modele(F) >= 0.4)[0]
                        if len(haut) < 2:
                            continue
                        ok = s(F[haut].reshape(-1, 1536)).max() >= 0.5
                        (soi if i == j else autre).append(ok)
            print(f"retenue {retenue} tours {tours} | reconnaît la bonne voix {np.mean(soi):.1%} | accepte une autre {np.mean(autre):.1%} | faux réveils écartés {np.mean(rejet):.1%}", flush=True)
    print("détection du modèle seul sur ces essais :", np.mean([np.sum(modele(l[j]) >= 0.4) >= 2 for l in F_essais for j in range(N)]))


class FixeUn:
    """Pas de variation de hauteur : la personne garde sa voix."""

    @staticmethod
    def uniform(a, b):
        return 1.0


if __name__ == "__main__":
    main(*sys.argv[1:3])
