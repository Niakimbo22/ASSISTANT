"""Prépare le banc d'essai de l'oreille du téléphone. Voir LISEZMOI.md.

    python preparer.py dossier

À mettre d'abord dans `dossier` :
    modele/    les quatre fichiers de l'oreille (adresses dans `ModeleOreille.kt`)
    st/        la voix de Talos, Supertonic 3 (adresses dans `ModeleVoix.kt`)
    massive/   facultatif : les fichiers `fr-FR/validation-*.parquet` de FBK-MT/Speech-MASSIVE, de vraies
               personnes. Licence CC BY-NC-SA : pour mesurer, jamais pour livrer.

    pip install onnxruntime scipy soundfile pyarrow
"""
import io
import os
import sys
from pathlib import Path

import numpy as np
import soundfile as sf
from scipy.signal import resample_poly

ICI = Path(__file__).resolve().parent
sys.path.insert(0, str(ICI.parent / "voix"))
import diction  # noqa: E402

VOIX = "M1 F1 M2 F2 M3 F3 M4 F4 M5 F5".split()
diction.VOIX = VOIX

# Le prénom tombe au milieu, à la fin, ou devant un verbe : là où il se perd le plus.
TOURNURES = ["appelle {}", "envoie un message à {} pour dire que j'arrive", "rappelle {} en haut-parleur",
             "c'est quand l'anniversaire de {} ?", "dis à {} que je suis en retard"]


def lignes(nom):
    return (ICI / nom).read_text(encoding="utf-8").split("\n")[:-1]


def dire(voix, dossier, liste, phrases, fois):
    """`liste.tsv` : fichier, phrase, et le nom qu'elle contient s'il y en a un."""
    (dossier / liste).mkdir(exist_ok=True)
    with open(dossier / f"{liste}.tsv", "w", encoding="utf-8") as t:
        for i, (phrase, nom) in enumerate(phrases):
            ecrite = phrase[0].upper() + phrase[1:] + ("" if phrase.endswith("?") else ".")
            # Une voix différente à chaque phrase, et seulement celles qui servent.
            diction.VOIX = [VOIX[(i * 3 + j * 5) % 10] for j in range(fois)]
            for j, onde in enumerate(voix.dire(ecrite, graine=i)):
                fichier = f"{liste}/{i}_{j}.wav"
                sf.write(dossier / fichier, onde, 16000, subtype="PCM_16")
                t.write("\t".join([fichier, phrase] + ([nom] if nom else [])) + "\n")


def vraies_personnes(dossier):
    import pyarrow.parquet as pq
    (dossier / "reels").mkdir(exist_ok=True)
    n = 0
    with open(dossier / "reels.tsv", "w", encoding="utf-8") as t:
        for f in sorted((dossier / "massive").glob("*.parquet")):
            for lot in pq.ParquetFile(f).iter_batches(batch_size=64, columns=["utt", "audio", "is_validated"]):
                for r in lot.to_pylist():
                    x, freq = sf.read(io.BytesIO(r["audio"]["bytes"]), dtype="float32")
                    x = x.mean(1) if x.ndim > 1 else x
                    x = resample_poly(x, 16000, freq).astype(np.float32) if freq != 16000 else x
                    if not r["is_validated"] or not 4000 <= len(x) <= 15 * 16000:
                        continue
                    sf.write(dossier / f"reels/{n}.wav", x, 16000, subtype="PCM_16")
                    t.write(f"reels/{n}.wav\t{r['utt']}\n")
                    n += 1


if __name__ == "__main__":
    dossier = Path(sys.argv[1])
    voix = diction.Supertonic(str(dossier / "st"))
    essayes, autres = (l.split() for l in lignes("noms.txt"))
    (dossier / "noms.txt").write_text("\n".join(essayes + autres), encoding="utf-8")
    dire(voix, dossier, "phrases", [(TOURNURES[(i + j * 2) % 5].format(n), n) for i, n in enumerate(essayes) for j in range(3)], 1)
    dire(voix, dossier, "ordres", [(p, "") for p in lignes("ordres.txt")], 2)
    dire(voix, dossier, "pieges", [(p, "") for p in lignes("pieges.txt")], 2)
    if os.path.isdir(dossier / "massive"):
        vraies_personnes(dossier)
