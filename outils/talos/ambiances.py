"""De vrais bruits, de la musique et de vraies pièces, pour que « Talos » s'entende ailleurs qu'au calme.

    python ambiances.py            (écrit data/ambiances_train.npz et data/ambiances_test.npz)

Sources : MUSAN (bruits et musique), et les réponses de 270 pièces mesurées par le MIT. Un fichier
sert soit à l'entraînement, soit à la mesure, jamais aux deux."""
import glob
import io

import numpy as np
import pyarrow.parquet as pq
import soundfile as sf
from scipy.signal import resample_poly

MORCEAU = 64000  # 4 s


def lire(source):
    a, sr = sf.read(source, dtype="float32")
    if a.ndim > 1:
        a = a.mean(1)
    if sr != 16000:
        g = np.gcd(sr, 16000)
        a = resample_poly(a, 16000 // g, sr // g)
    return a


def decouper(a, maxi):
    """Des morceaux de 4 s ; un son plus court se répète. Les silences sont écartés."""
    if len(a) < 1600:
        return []
    if len(a) < MORCEAU:
        a = np.resize(a, MORCEAU)
    m = [a[i:i + MORCEAU] for i in range(0, len(a) - MORCEAU + 1, MORCEAU)]
    m = [x / (np.abs(x).max() + 1e-9) * 30000 for x in m if np.sqrt((x ** 2).mean()) > 1e-3]
    pas = max(1, len(m) // maxi)
    return [x.astype(np.int16) for x in m[::pas][:maxi]]


if __name__ == "__main__":
    bruits, salles = sorted(glob.glob("sons/bruit/**/*.wav", recursive=True)), sorted(glob.glob("sons/salles/**/*.wav", recursive=True))
    for part in ("train", "test"):
        garde = lambda i: (i % 6 == 0) == (part == "test")
        b = [m for i, f in enumerate(bruits) if garde(i) for m in decouper(lire(f), 6)]
        s = []
        for i, f in enumerate(salles):
            if garde(i):
                r = lire(f)[:16000]
                s.append(np.pad(r / (np.abs(r).max() + 1e-9), (0, 16000 - len(r))).astype(np.float32))
        z = []
        for lot in pq.ParquetFile(f"sons/musique_{part}.parquet").iter_batches(batch_size=4, columns=["audio"]):
            for ligne in lot.to_pylist():
                z += decouper(lire(io.BytesIO(ligne["audio"]["bytes"])), 40)
        np.savez(f"data/ambiances_{part}.npz", bruit=np.stack(b), musique=np.stack(z), salles=np.stack(s))
        print(part, "bruits", len(b), "musiques", len(z), "pièces", len(s), flush=True)
