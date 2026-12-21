"""Clips du mot « Talos » (positifs) et de mots ou phrases proches (négatifs), 16 kHz int16, dans des .npy.

    python generer.py piper pos|neg <nombre> <graine> <sortie.npy> [train|test]
    python generer.py supertonic pos|neg <nombre> <graine> <sortie.npy> [train|test]

- `piper` : 900 locuteurs LibriTTS à qui l'on fait dire les phonèmes **français**, et les voix
  françaises siwis, tom et upmc. Les voix fr_FR-mls et fr_FR-gilles sont exclues : sur un mot
  isolé, elles inventent des phrases entières (96 à 100 % de clips ratés, vérifié). C'est ce qui
  avait gâché la première version du modèle.
- `supertonic` : les 10 voix Supertonic 3 et leurs mélanges, les plus naturelles.

La partie « test » n'utilise que des voix jamais entendues à l'entraînement."""
import json
import random
import re
import sys
import unicodedata
import warnings

import numpy as np
from scipy.signal import resample_poly

warnings.filterwarnings("ignore")

# Seuls ou en tête de phrase, comme on appelle vraiment un assistant.
APPELS = ["Talos", "Talos !", "Talos ?", "Talos.", "Talos…", "Talosse", "Dis Talos", "Hé Talos !", "Ok Talos", "Eh Talos"]
SUITES = ["mets un minuteur", "quelle heure est-il ?", "allume la lampe", "tu m'entends ?", "lance de la musique",
          "il fait quel temps ?", "appelle maman", "t'es là ?", "ouvre Spotify", "raconte-moi une blague"]

CONFUSABLES = [
    # Même finale, même rythme ou même attaque : les pires pièges en français.
    "colosse", "molosse", "Carlosse", "carrosse", "véloce", "féroce", "atroce", "négoce", "la noce",
    "la bosse", "la fosse", "la brosse", "la crosse", "albatros", "rhinocéros", "ta bosse", "ta brosse",
    "tout l'os", "à l'os", "un os", "Alosse", "Kalosse", "Malosse", "Palosse", "Valosse", "Talo", "Talon",
    "alors", "ah l'autre", "ta l'autre", "t'as l'autre", "talonne", "t'as l'heure",
    "t'as lu", "ta lotion", "ta locaux", "dalot", "Tarlosse", "Tabosse", "Tanosse", "Tamosse", "Carlos",
    "ça l'ose", "ta l'ose", "il ose", "elle ose", "overdose", "la dose", "la pause", "la chose", "Tolosa",
    "Toulouse", "Laos", "le Laos", "talc", "salope", "galoche", "taloche", "ta loche", "falot", "ballot",
    "tableau", "talon", "ta lotte", "Thalès", "total", "Carlos", "à l'eau", "allô", "salut",
    "ta photo", "talus", "ta place", "dalle", "t'as l'os", "tout le monde", "tes lacets", "ta loge",
    "chaos", "Paulo", "Lola", "Kalash", "Tallon", "talisman", "ta lessive", "t'es là", "tu l'as",
    "ta sauce", "là-haut", "galop", "pas loin", "Calypso", "Talia", "Atlas", "Thanos", "Pathos",
    "Tadoss", "tabac", "ta voix", "ta louche", "Delos", "Lagos", "Paros", "la loi", "talent",
    "ta classe", "ta caisse", "ta boss", "t'as los", "on s'en va", "Tatoss", "Talia", "Natalie",
    "ta lampe", "ta lumière", "ça roule", "papa", "tout à l'heure", "à tout à l'heure", "Tango",
    "palace", "Calvados", "ta mosse", "t'es lourd", "talo", "taller", "Tallahassee",
    "photos", "Polo", "Pablo", "Marco", "Thomas", "Lucas", "atchoum", "Théo", "Mattéo", "Talim",
]
PHRASES = [
    "quelle heure il est", "bonne nuit", "allume la lampe", "mets de la musique", "appelle maman",
    "ouvre Snapchat", "il fait quel temps", "baisse le volume", "monte le son", "mode avion",
    "tu peux répéter", "on mange quoi ce soir", "j'arrive dans dix minutes", "c'est trop bien",
    "attends deux secondes", "t'as vu le match hier", "je sais pas", "laisse tomber", "vas-y",
    "il est où mon chargeur", "envoie un message à Lucas", "ferme la porte s'il te plaît",
    "le bus passe à quelle heure", "j'ai pas fini mes devoirs", "tu viens ce soir", "on se voit demain",
    "allez on y va", "regarde ça", "c'est pas possible", "franchement c'est chaud", "t'as raison",
    "je reviens tout de suite", "mets le minuteur", "réveille-moi à sept heures", "coupe le wifi",
    "prends une capture d'écran", "retour à l'accueil", "combien de batterie", "lance Spotify",
    "il pleut encore", "le film commence à vingt heures", "j'ai faim", "on joue à Minecraft",
    "talons hauts", "le tableau noir", "c'est total", "à l'eau les canards", "le talus est glissant",
    "tu as les lacets défaits", "il y a du chaos partout", "la photo est floue", "Lola arrive",
]


class Piper:
    TEST_LIBRI = range(800, 904)

    def __init__(self, part):
        from piper import PiperVoice, SynthesisConfig
        self.config = SynthesisConfig
        noms = ["fr_FR-tom-medium"] if part == "test" else ["fr_FR-siwis-medium", "fr_FR-upmc-medium"]
        self.fr = {n: PiperVoice.load(f"voices/{n}.onnx") for n in noms}
        self.libri = PiperVoice.load("voices/en_US-libritts_r-medium.onnx")
        self.part = part

    def dire(self, texte, rng):
        libri = rng.random() < 0.75
        nom = random.choice(list(self.fr))
        fr = self.fr[nom]
        voix = self.libri if libri else fr
        if libri:
            spk = int(rng.choice(self.TEST_LIBRI)) if self.part == "test" else int(rng.integers(self.TEST_LIBRI.start))
        else:
            spk = int(rng.integers(2)) if "upmc" in nom else None
        # Les phonèmes viennent toujours du français, même pour les voix anglaises.
        phonemes = [p for phrase in fr.phonemize(texte) for p in phrase]
        phonemes = [p for p in phonemes if p in voix.config.phoneme_id_map]
        if libri and rng.random() < 0.5:
            # Sans accent tonique, plus proche d'une diction française.
            phonemes = [p for p in phonemes if p != "ˈ"]
        cfg = self.config(speaker_id=spk, length_scale=float(rng.uniform(0.8, 1.35)),
                          noise_scale=float(rng.uniform(0.4, 0.8)), noise_w_scale=float(rng.uniform(0.5, 0.9)))
        a = voix.phoneme_ids_to_audio(voix.phonemes_to_ids(phonemes), cfg)
        return (a[0] if isinstance(a, tuple) else a), voix.config.sample_rate


class Supertonic:
    VOIX = {"train": ["M1", "M2", "M3", "M5", "F1", "F2", "F3", "F5"], "test": ["M4", "F4"]}

    def __init__(self, part="train", dossier="st", threads=1):
        import onnxruntime as ort
        so = ort.SessionOptions()
        so.intra_op_num_threads = threads
        ouvrir = lambda n: ort.InferenceSession(f"{dossier}/{n}.onnx", so, providers=["CPUExecutionProvider"])
        self.duree, self.encodeur = ouvrir("duration_predictor"), ouvrir("text_encoder")
        self.estimateur, self.vocodeur = ouvrir("vector_estimator"), ouvrir("vocoder")
        cfg = json.load(open(f"{dossier}/tts.json"))
        self.freq = cfg["ae"]["sample_rate"]
        k = cfg["ttl"]["chunk_compress_factor"]
        self.bloc, self.dim = cfg["ae"]["base_chunk_size"] * k, cfg["ttl"]["latent_dim"] * k
        self.index = json.load(open(f"{dossier}/unicode_indexer.json"))
        self.styles = {}
        for v in self.VOIX["train"] + self.VOIX["test"]:
            j = json.load(open(f"{dossier}/{v}.json"))
            lire = lambda c: np.array(j[c]["data"], np.float32).reshape(j[c]["dims"])
            self.styles[v] = lire("style_ttl"), lire("style_dp")
        self.voix = self.VOIX[part]

    def style(self, rng):
        """Une voix, ou un mélange de deux : une personne de plus."""
        a, b = rng.choice(self.voix, 2, replace=False) if len(self.voix) > 1 else self.voix * 2
        t = rng.uniform(0, 0.5) if rng.random() < 0.7 else 0.0
        return tuple((1 - t) * x + t * y for x, y in zip(self.styles[a], self.styles[b]))

    def indices(self, texte):
        t = re.sub(r" ([!?.,;:])", r"\1", unicodedata.normalize("NFKD", texte))
        if t[-1] not in ".!?;:,…":
            t += "."
        return [i for i in (self.index[ord(c)] for c in f"<fr>{t}</fr>" if ord(c) < len(self.index)) if i >= 0]

    def lot(self, texte, styles, vitesses, etapes, rng):
        """Le même texte par plusieurs voix d'un coup : bien plus rapide."""
        n = len(styles)
        ids = np.repeat(np.array([self.indices(texte)], np.int64), n, 0)
        ttl = np.concatenate([s[0] for s in styles]).astype(np.float32)
        dp = np.concatenate([s[1] for s in styles]).astype(np.float32)
        masque = np.ones((n, 1, ids.shape[1]), np.float32)
        s = np.ravel(self.duree.run(None, {"text_ids": ids, "style_dp": dp, "text_mask": masque})[0]) / vitesses
        emb = self.encodeur.run(None, {"text_ids": ids, "style_ttl": ttl, "text_mask": masque})[0]
        tailles = (s * self.freq).astype(int)
        blocs = np.maximum(1, np.ceil(tailles / self.bloc).astype(int))
        ml = (np.arange(blocs.max())[None] < blocs[:, None]).astype(np.float32)[:, None]
        x = rng.standard_normal((n, self.dim, blocs.max())).astype(np.float32) * ml
        for pas in range(etapes):
            x = self.estimateur.run(None, {
                "noisy_latent": x, "text_emb": emb, "style_ttl": ttl, "text_mask": masque, "latent_mask": ml,
                "current_step": np.full(n, pas, np.float32), "total_step": np.full(n, etapes, np.float32)})[0]
        ondes = self.vocodeur.run(None, {"latent": x})[0].reshape(n, -1)
        return [o[:t] for o, t in zip(ondes, tailles)]


def en_16k(a, sr, rng):
    """16 kHz int16 sans silence aux bords, avec un léger changement de hauteur et de débit."""
    a = resample_poly(np.asarray(a, np.float32), 1600, int(sr / 10 * rng.uniform(0.87, 1.15)))
    a = a / (np.abs(a).max() + 1e-9) * 24000
    fort = np.nonzero(np.abs(a) > 400)[0]
    return a[max(0, fort[0] - 400): fort[-1] + 400].astype(np.int16) if len(fort) else a[:0].astype(np.int16)


def premier_mot(a):
    """« Talos, mets un minuteur » → le « Talos » du début, coupé à la pause de la virgule."""
    pas = 160
    e = np.abs(a[: len(a) // pas * pas].reshape(-1, pas).astype(np.float32)).max(1)
    muet = e < 0.04 * e.max()
    for i in range(30, len(e) - 6):
        if muet[i:i + 6].all():
            return a[: (i + 3) * pas]
    return a[:0]


def main(moteur, kind, n, seed, out, part="train"):
    rng = np.random.default_rng(seed)
    random.seed(seed)
    clips, essais = [], 0
    m = Piper(part) if moteur == "piper" else Supertonic(part)
    while len(clips) < n:
        essais += 1
        tete = kind == "pos" and rng.random() < 0.35
        if kind == "pos":
            texte = f"{random.choice(APPELS).rstrip(' !?.…')}, {random.choice(SUITES)}" if tete else random.choice(APPELS)
        else:
            texte = random.choice(CONFUSABLES if rng.random() < 0.65 else PHRASES)
        if moteur == "piper":
            nouveaux = [m.dire(texte.replace("Talos", "Talosse").replace("Talossese", "Talosse"), rng)]
        else:
            b = 8
            nouveaux = [(a, m.freq) for a in m.lot(texte, [m.style(rng) for _ in range(b)], rng.uniform(0.85, 1.5, b), int(rng.choice([4, 5, 6])), rng)]
        for a, sr in nouveaux:
            a = en_16k(a, sr, rng)
            if tete:
                a = premier_mot(a)
            # Un « Talos » dure entre 0,35 et 1,2 s : au-delà, la voix a déraillé.
            if len(a) < 5600 or (kind == "pos" and len(a) > 19200):
                continue
            clips.append(a)
        if essais % (500 if moteur == "piper" else 40) == 0:
            print(moteur, kind, len(clips), "sur", essais, flush=True)
    np.save(out, np.array(clips[:n], dtype=object), allow_pickle=True)
    print("fini", moteur, kind, len(clips))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4]), sys.argv[5], *sys.argv[6:7])
