"""Génère les clips d'entraînement du mot « Talos » (positifs) et des phrases proches (négatifs)
avec des voix Piper françaises (et quelques anglaises), en 16 kHz int16 dans des .npy."""
import json, random, sys, warnings
import numpy as np
from math import gcd
from scipy.signal import resample_poly

warnings.filterwarnings("ignore")
from piper import PiperVoice, SynthesisConfig

VOIX = {
    "fr_FR-mls-medium": 125, "fr_FR-upmc-medium": 2, "fr_FR-siwis-medium": 1,
    "fr_FR-tom-medium": 1, "fr_FR-gilles-low": 1, "en_US-libritts_r-medium": 904,
}
# Pondération : surtout les voix multi-locuteurs françaises.
POIDS_POS = {"fr_FR-mls-medium": 5, "fr_FR-upmc-medium": 1.2, "fr_FR-siwis-medium": 0.8,
             "fr_FR-tom-medium": 0.8, "fr_FR-gilles-low": 0.8, "en_US-libritts_r-medium": 1.4}

POSITIFS_FR = ["Talosse", "Talosse !", "Talosse ?", "Talosse.", "Talosse,", "Talôsse", "Ta losse",
               "Talosse !", "Talosse", "Talosse."]
POSITIFS_EN = ["Talos", "Tahloss", "Talos!", "Tallos"]

CONFUSABLES = [
    "tableau", "talon", "ta lotte", "Thalès", "total", "Carlos", "à l'eau", "allô", "salut",
    "ta photo", "talus", "ta place", "dalle", "t'as l'os", "tout le monde", "tes lacets", "ta loge",
    "chaos", "Paulo", "Lola", "Kalash", "Tallon", "talisman", "ta lessive", "t'es là", "tu l'as",
    "ta sauce", "là-haut", "galop", "pas loin", "Calypso", "Talia", "Atlas", "Thanos", "Pathos",
    "Tadoss", "tabac", "ta voix", "ta louche", "Delos", "Lagos", "Paros", "la loi", "talent",
    "ta classe", "ta caisse", "ta boss", "t'as los", "on s'en va", "Tatoss", "Talia", "Natalie",
    "ta lampe", "ta lumière", "ça roule", "papa", "tout à l'heure", "à tout à l'heure", "Tango",
    "palace", "Patos", "Calvados", "ta mosse", "t'es lourd", "talo", "taller", "Tallahassee",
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
PHRASES_EN = ["what time is it", "turn on the lights", "play some music", "hello there",
              "how are you doing", "let's go", "call mom", "the table is ready", "total control",
              "hey Jarvis", "Alexa", "okay Google", "the last one", "tell us", "salads", "talk to me"]


def charger(nom):
    v = PiperVoice.load(f"voices/{nom}.onnx")
    return v


def synth(v, texte, spk, rng):
    cfg = SynthesisConfig(
        speaker_id=spk,
        length_scale=float(rng.uniform(0.75, 1.35)),
        noise_scale=float(rng.uniform(0.35, 0.9)),
        noise_w_scale=float(rng.uniform(0.5, 1.0)),
    )
    a = np.concatenate([c.audio_int16_array for c in v.synthesize(texte, syn_config=cfg)])
    sr = v.config.sample_rate
    if sr != 16000:
        g = gcd(sr, 16000)
        a = resample_poly(a.astype(np.float32), 16000 // g, sr // g)
        a = np.clip(a, -32768, 32767).astype(np.int16)
    # Retire les silences de bord (Piper en ajoute).
    nz = np.nonzero(np.abs(a) > 300)[0]
    if len(nz):
        a = a[max(0, nz[0] - 800): nz[-1] + 800]
    return a


def main(kind, n, seed, out):
    rng = np.random.default_rng(seed)
    random.seed(seed)
    voix = {k: charger(k) for k in VOIX}
    noms = list(VOIX)
    poids = np.array([POIDS_POS[k] for k in noms]); poids /= poids.sum()
    clips = []
    for i in range(n):
        nom = noms[rng.choice(len(noms), p=poids)]
        nspk = VOIX[nom]
        spk = int(rng.integers(nspk)) if nspk > 1 else None
        en = nom.startswith("en_")
        if kind == "pos":
            texte = random.choice(POSITIFS_EN if en else POSITIFS_FR)
        else:
            if en:
                texte = random.choice(PHRASES_EN)
            else:
                r = rng.random()
                texte = random.choice(CONFUSABLES) if r < 0.55 else random.choice(PHRASES)
        try:
            clips.append(synth(voix[nom], texte, spk, rng))
        except Exception as e:
            print("échec", nom, texte, e, file=sys.stderr)
        if i % 500 == 0:
            print(kind, i, flush=True)
            np.save(out, np.array(clips, dtype=object), allow_pickle=True)
    np.save(out, np.array(clips, dtype=object), allow_pickle=True)
    print("fini", kind, len(clips))


if __name__ == "__main__":
    main(sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), sys.argv[4])
