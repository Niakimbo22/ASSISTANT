"""Rejoue le calcul de l'app (WakePipeline.kt), bloc de 80 ms par bloc, et compte les « Talos » entendus.

    python verifier_flux.py talos.onnx [seuil]"""
import sys
from collections import deque

import numpy as np

from features import EMB, MEL, augmenter, placer
from mesurer import Modele, lisser


def flux(audio, m):
    mels = deque([np.ones(32, np.float32)] * 76, 76)
    emb = deque([np.zeros(96, np.float32)] * 16, 16)
    brut, s = np.zeros(1760, np.int16), []
    for i in range(0, len(audio) - 1279, 1280):
        brut = np.r_[brut[1280:], audio[i:i + 1280]]
        x = MEL.run(None, {MEL.get_inputs()[0].name: brut.astype(np.float32)[None]})[0].reshape(-1, 32) / 10 + 2
        mels.extend(x)
        e = EMB.run(None, {EMB.get_inputs()[0].name: np.stack(mels)[None, :, :, None].astype(np.float32)})[0]
        emb.append(e.reshape(96))
        s.append(m(np.stack(emb)[None])[0])
    return np.array(s)


if __name__ == "__main__":
    m, seuil = Modele(sys.argv[1]), float(sys.argv[2]) if len(sys.argv) > 2 else 0.8
    rng = np.random.default_rng(8)
    fonds = np.load("data/fr_test_audio.npy", mmap_mode="r")
    for nom in ("c_pos_st_test", "c_pos_pi_test"):
        clips = np.load(f"data/{nom}.npy", allow_pickle=True)[:120]
        ok = [lisser(flux(np.r_[placer(augmenter(c, rng, fonds), rng, fonds), np.zeros(9600, np.int16)], m)).max() >= seuil for c in clips]
        print(nom, f"{np.mean(ok):.1%}", flush=True)
