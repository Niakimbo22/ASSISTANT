# Entraînement du mot « Talos » (openWakeWord)

Scripts qui produisent `app/src/main/assets/wake/talos.onnx`. À lancer depuis un dossier de travail
contenant `models/` (melspectrogram.onnx, embedding_model.onnx), `voices/` (voix Piper), `st/`
(Supertonic 3), `mls/` (Multilingual LibriSpeech français, parquet) et `dl/` (openwakeword_features :
`acav.npy`, `validation_set_features.npy`), avec `PYTHONPATH` sur ce dossier-ci.

1. `generer.py` : clips « Talos » (positifs) et mots proches (négatifs), avec des voix contrôlées.
2. `flux_parole.py` : heures de vraie parole française → embeddings.
   `ambiances.py` : vrais bruits et musiques (MUSAN) et vraies pièces (réponses du MIT), une part gardée pour la mesure.
3. `features.py` : ambiance (pièce, bruit, musique, voix derrière, suite de phrase), puis fenêtres de 16 embeddings.
4. `entrainer.py` : petit réseau convolutif, trois passes avec recherche des faux réveils dans
   ~1 900 h de son réel (ACAV100M).
   Il faut environ 6 Go de mémoire et 50 min sur 2 cœurs. `caler` décale les scores pour que le réglage
   « confiance » de l'app garde le même sens.
5. `mesurer.py` : rappel par ambiance et faux réveils par heure, sur des voix, bruits et heures jamais entraînés.
   `regle.py` : la même chose avec la règle exacte de l'app, appel répété compris.
6. `autres_voix.py` : « Talos » dit par d'autres, pour l'apprentissage de la voix dans l'app.
7. `simuler_voix.py` : vérifie cet apprentissage sur des personnes simulées.

**Écouter ou transcrire les clips avant d'entraîner.** La première version avait plus de la moitié
de positifs inutilisables : les voix Piper fr_FR-mls et fr_FR-gilles inventent des phrases entières
quand on leur donne un mot isolé.

`verifier_flux.py` rejoue le calcul exact de l'app, bloc par bloc.

## Résultats (24/12/2026)

Réglage par défaut de l'app (0,85), règle de `DecisionReveil`, premier appel / en deux appels :

| Ambiance (écart entre le mot et le fond) | Modèle du 21/12 | Modèle du 24/12 |
|---|---|---|
| Calme | 95 % / 99 % | 94 % / 98 % |
| Bruit, 10 dB | 71 % / 92 % | 86 % / 97 % |
| Bruit, 5 dB | 61 % / 83 % | 83 % / 96 % |
| Musique, 10 dB | 51 % / 72 % | 84 % / 96 % |
| Musique, 5 dB | 38 % / 57 % | 74 % / 92 % |
| Voix derrière, 10 dB | 68 % / 86 % | 70 % / 87 % |
| Voix derrière, 5 dB | 49 % / 72 % | 51 % / 74 % |
| Faux réveils/h, français lu (10 h) | 0,70 | 0,20 |
| Faux réveils/h, français avec bruit et musique (4 h) | 0,97 | 0,49 |
| Faux réveils/h, conversation anglaise (3 h) | 0,62 | 0,62 |

Le modèle est calé avec `caler(model, 0.90, 0.85)`. À reprendre un jour : les voix derrière (télé, plusieurs
personnes), où il n'a presque pas progressé.

Voix apprise (`simuler_voix.py`, 14 personnes simulées) : une voix apprise avec l'ancien modèle est reconnue
96 % du temps avec le nouveau, et 99,7 % des sons les plus trompeurs restent écartés.

## Résultats du modèle précédent (21/12/2026)

| | Seuil | « Talos » entendus (Supertonic / LibriTTS et tom) | Faux réveils/h, français lu | Conversation anglaise |
|---|---|---|---|---|
| Ancien modèle | 0,5 | 62 % / 53 % | 20,3 | 6,2 |
| Nouveau | 0,5 | 98 % / 91 % | 2,6 | 0,6 |
| Nouveau, réglage par défaut | 0,8 | 97 % / 88 % | 1,1 | 0,6 |

Mesuré sur des voix de synthèse réservées et des enregistrements jamais entraînés, pas sur téléphone.
Avec la voix apprise (14 personnes simulées) : 99 % des appels de la bonne personne passent, 99 % des
sons les plus trompeurs sont écartés, mais 95 % des « Talos » d'une autre personne passent aussi.
