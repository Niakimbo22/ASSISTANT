"""Vraie parole française (Multilingual LibriSpeech, licence CC BY 4.0) → flux continu d'embeddings.

    python flux_parole.py mls/train-00000-of-00034.parquet data/fr_train0.npy [heures_max] [train|test]

Le dernier mot, facultatif, mêle à la parole les bruits et musiques d'ambiances.py.

Sert de négatifs d'entraînement, et de mesure des faux réveils (shard « test », jamais entraîné).
Garde aussi quelques extraits audio bruts, mêlés aux positifs par features.py."""
import io
import sys

import numpy as np
import pyarrow.parquet as pq
import soundfile as sf
from scipy.signal import resample_poly

from features import embeddings


def lire(octets):
    a, sr = sf.read(io.BytesIO(octets), dtype="float32")
    if a.ndim > 1:
        a = a.mean(1)
    if sr != 16000:
        g = np.gcd(sr, 16000)
        a = resample_poly(a, 16000 // g, sr // g)
    return a


def main(src, out, heures_max=1e9, part=None):
    rng = np.random.default_rng(0)
    amb = np.load(f"data/ambiances_{part}.npz") if part else None
    amb = [amb["bruit"], amb["musique"]] if part else None
    flux, extraits, tampon, taille, total = [], [], [], 0, 0
    for lot in pq.ParquetFile(src).iter_batches(batch_size=32, columns=["audio"]):
        for ligne in lot.to_pylist():
            a = lire(ligne["audio"]["bytes"])
            # Niveaux variés, comme un micro de téléphone plus ou moins loin.
            a = a / (np.abs(a).max() + 1e-9) * 10 ** (rng.uniform(-26, -1) / 20) * 32767
            if amb:
                b = amb[rng.integers(2)]
                f = np.resize(b[rng.integers(len(b))].astype(np.float32), len(a))
                a = a + f / (f.std() + 1e-9) * a.std() / 10 ** (rng.uniform(0, 20) / 20)
            tampon.append(a.clip(-32768, 32767).astype(np.int16))
            taille += len(a)
            if len(extraits) < 3000 and len(a) > 40000 and rng.random() < 0.5:
                d = rng.integers(0, len(a) - 36000)
                extraits.append(tampon[-1][d:d + 36000])
        if taille > 16000 * 60:
            flux.append(embeddings(np.concatenate(tampon)).astype(np.float16))
            total += taille
            tampon, taille = [], 0
            print(f"{total / 16000 / 3600:.2f} h", flush=True)
            if total / 16000 / 3600 >= heures_max:
                break
    np.save(out, np.concatenate(flux))
    np.save(out.replace(".npy", "_audio.npy"), np.array(extraits, dtype=np.int16))
    print("fini", out)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], *(float(x) for x in sys.argv[3:4]), *sys.argv[4:5])
