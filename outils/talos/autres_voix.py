"""Fabrique `app/src/main/assets/wake/autres_voix.bin` : « Talos » dit par d'autres, et les sons que
le modèle confond avec lui. L'app s'en sert pour apprendre en quoi la voix de l'utilisateur diffère.

    python autres_voix.py talos.onnx sortie.bin"""
import glob
import struct
import sys

import numpy as np

from mesurer import Modele, fenetres

if __name__ == "__main__":
    rng = np.random.default_rng(6)
    m = Modele(sys.argv[1])
    pos = np.concatenate([np.load(f) for f in sorted(glob.glob("data/X_pos_*.npy"))])
    pos = pos[rng.permutation(len(pos))[:500]]
    proches = np.concatenate([np.load("data/X_neg_st.npy"), np.load("data/X_neg_pi.npy"), fenetres(np.load("data/fr_dev.npy"))[::3]])
    durs = proches[np.argsort(-m(proches))[:3000]]
    durs = durs[rng.permutation(len(durs))[:400]]
    banal = proches[rng.permutation(len(proches))[:200]]
    X = np.concatenate([pos, durs, banal]).reshape(-1, 1536).astype(np.float32)
    np.save("data/autres_voix.npy", X)
    pas = np.abs(X).max(0) / 127 + 1e-9
    Q = np.clip(np.round(X / pas), -127, 127).astype(np.int8)
    with open(sys.argv[2], "wb") as f:
        # Gros-boutiste, comme DataInputStream.
        f.write(struct.pack(">ii", *X.shape))
        f.write(pas.astype(">f4").tobytes())
        f.write(Q.tobytes())
    # Faux réveils sur de la parole réservée à la mesure, pour simuler_voix.py.
    test = fenetres(np.load("data/fr_test.npy"))
    np.save("data/faux_reveils_test.npy", test[np.argsort(-m(test))[:400]])
    print("écrit", X.shape)
