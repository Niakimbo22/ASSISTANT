"""Mesure la prononciation de Supertonic, pour choisir une écriture dans `Diction.kt`.

    python diction.py mots mots.txt        # quelle écriture sonne le plus juste ?
    python diction.py lire phrases.txt     # ce que disent vraiment les voix

`mots.txt`, une ligne par mot : « phrase avec {} | sons attendus | écriture;autre écriture » :

    Avec {}, c'est différent.|jutub|YouTube;Youtoube
    Il a {} ans.|swasɔ̃t|soixante;soissante

La note va de 0 (parfait) à 1. Prendre l'écriture la plus basse, et seulement si l'écart est net :
le modèle qui écoute se trompe lui aussi (« œ », « ɛ̃ » et les finales sont ses points faibles).

Les phrases de `lire` partent telles quelles : passer d'abord par `TexteSupertonic.preparer`.

À côté du script : `st/` avec les fichiers de Supertonic 3 (voir `ModeleVoix.kt`).
    pip install onnxruntime scipy torch transformers huggingface_hub
"""
import json
import re
import sys
import unicodedata

import numpy as np
import onnxruntime as ort
from scipy.signal import resample_poly

VOIX = ["M5", "M1", "F1"]
ECOUTE = "facebook/wav2vec2-lv-60-espeak-cv-ft"


class Supertonic:
    """Le même enchaînement que `MoteurSupertonic.kt`, plusieurs voix d'un coup."""

    def __init__(self, dossier="st"):
        ouvrir = lambda n: ort.InferenceSession(f"{dossier}/{n}.onnx", providers=["CPUExecutionProvider"])
        self.duree, self.encodeur = ouvrir("duration_predictor"), ouvrir("text_encoder")
        self.estimateur, self.vocodeur = ouvrir("vector_estimator"), ouvrir("vocoder")
        cfg = json.load(open(f"{dossier}/tts.json"))
        self.freq = cfg["ae"]["sample_rate"]
        k = cfg["ttl"]["chunk_compress_factor"]
        self.bloc, self.dim = cfg["ae"]["base_chunk_size"] * k, cfg["ttl"]["latent_dim"] * k
        self.index = json.load(open(f"{dossier}/unicode_indexer.json"))
        self.styles = {}
        for v in VOIX:
            j = json.load(open(f"{dossier}/{v}.json"))
            self.styles[v] = tuple(np.array(j[c]["data"], np.float32).reshape(j[c]["dims"]) for c in ("style_ttl", "style_dp"))

    def dire(self, texte, etapes=8, graine=2):
        """Une onde à 16 kHz par voix."""
        t = unicodedata.normalize("NFKD", texte)
        ids = [i for i in (self.index[ord(c)] for c in f"<fr>{t}</fr>" if ord(c) < len(self.index)) if i >= 0]
        n = len(VOIX)
        ids = np.repeat(np.array([ids], np.int64), n, 0)
        masque = np.ones((n, 1, ids.shape[1]), np.float32)
        ttl = np.concatenate([self.styles[v][0] for v in VOIX])
        dp = np.concatenate([self.styles[v][1] for v in VOIX])
        s = np.ravel(self.duree.run(None, {"text_ids": ids, "style_dp": dp, "text_mask": masque})[0]) / 1.05
        emb = self.encodeur.run(None, {"text_ids": ids, "style_ttl": ttl, "text_mask": masque})[0]
        tailles = (s * self.freq).astype(int)
        blocs = np.maximum(1, np.ceil(tailles / self.bloc).astype(int))
        ml = (np.arange(blocs.max())[None] < blocs[:, None]).astype(np.float32)[:, None]
        x = np.random.default_rng(graine).standard_normal((n, self.dim, blocs.max())).astype(np.float32) * ml
        for pas in range(etapes):
            x = self.estimateur.run(None, {
                "noisy_latent": x, "text_emb": emb, "style_ttl": ttl, "text_mask": masque, "latent_mask": ml,
                "current_step": np.full(n, pas, np.float32), "total_step": np.full(n, etapes, np.float32)})[0]
        ondes = self.vocodeur.run(None, {"latent": x})[0].reshape(n, -1)
        return [resample_poly(o[:t], 160, 441).astype(np.float32) for o, t in zip(ondes, tailles)]


class Oreille:
    """Rend les sons entendus, un par un, sans deviner les mots."""

    def __init__(self):
        from huggingface_hub import snapshot_download
        from transformers import Wav2Vec2ForCTC
        d = snapshot_download(ECOUTE, allow_patterns=["*.json", "*.txt", "pytorch_model.bin"])
        self.sons = {v: k for k, v in json.load(open(f"{d}/vocab.json")).items()}
        self.modele = Wav2Vec2ForCTC.from_pretrained(d).eval()

    def entendre(self, onde):
        import torch
        onde = (onde - onde.mean()) / (onde.std() + 1e-7)
        with torch.inference_mode():
            suite = self.modele(torch.from_numpy(onde)[None]).logits[0].argmax(-1).tolist()
        return "".join(self.sons[i] for i, p in zip(suite, [None] + suite) if i != p and i > 3)


def simple(sons):
    """Les nuances que l'oreille confond d'une fois sur l'autre ne comptent pas."""
    sons = re.sub("[ˈˌ ː.\u0361ʲə-]", "", sons)
    for avant, apres in (("ɑ̃", "ɔ̃"), ("œ̃", "ɛ̃"), ("ɐ", "a"), ("ɑ", "a"), ("o", "ɔ"), ("e", "ɛ"), ("ø", "œ"), ("ɡ", "g"), ("r", "ʁ"),
                         ("ɹ", "ʁ"), ("j", "i"), ("w", "u"), ("ʊ", "u"), ("ɪ", "i"), ("h", "")):
        sons = sons.replace(avant, apres)
    return sons


def ecart(attendu, entendu):
    """Distance entre [attendu] et le bout d'[entendu] qui lui ressemble le plus."""
    ligne = [0] * (len(entendu) + 1)
    for i, x in enumerate(attendu, 1):
        suite = [i]
        for j, y in enumerate(entendu, 1):
            suite.append(min(ligne[j] + 1, suite[-1] + 1, ligne[j - 1] + (x != y)))
        ligne = suite
    return min(ligne) / max(1, len(attendu))


if __name__ == "__main__":
    quoi, fichier = sys.argv[1:3]
    voix, oreille = Supertonic(), Oreille()
    for l in filter(None, map(str.strip, open(fichier, encoding="utf-8"))):
        if quoi == "lire":
            print(l, *(f"    {v} {oreille.entendre(o)}" for v, o in zip(VOIX, voix.dire(l))), sep="\n", flush=True)
            continue
        phrase, attendu, ecritures = l.split("|")
        print(attendu)
        for e in ecritures.split(";"):
            sons = [oreille.entendre(o) for o in voix.dire(phrase.format(e))]
            print(f"    {np.mean([ecart(simple(attendu), simple(s)) for s in sons]):.2f} {e:20s}", *sons, flush=True)
