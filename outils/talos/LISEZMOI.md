# Entraînement du mot « Talos » (openWakeWord)

Scripts qui produisent `app/src/main/assets/wake/talos.onnx`. À lancer depuis un dossier de travail
contenant `models/` (melspectrogram.onnx, embedding_model.onnx), `voices/` (voix Piper), `st/`
(Supertonic 3), `mls/` (Multilingual LibriSpeech français, parquet) et `dl/` (openwakeword_features :
`acav.npy`, `validation_set_features.npy`), avec `PYTHONPATH` sur ce dossier-ci.

1. `generer.py` : clips « Talos » (positifs) et mots proches (négatifs), avec des voix contrôlées.
2. `flux_parole.py` : heures de vraie parole française → embeddings.
3. `features.py` : ambiance (réverbération, bruit, voix derrière, suite de phrase), puis fenêtres de 16 embeddings.
4. `entrainer.py` : petit réseau convolutif, trois passes avec recherche des faux réveils dans
   ~1 900 h de son réel (ACAV100M).
5. `mesurer.py` : rappel et faux réveils par heure, sur des voix et des heures jamais entraînées.
6. `autres_voix.py` : « Talos » dit par d'autres, pour l'apprentissage de la voix dans l'app.
7. `simuler_voix.py` : vérifie cet apprentissage sur des personnes simulées.

**Écouter ou transcrire les clips avant d'entraîner.** La première version avait plus de la moitié
de positifs inutilisables : les voix Piper fr_FR-mls et fr_FR-gilles inventent des phrases entières
quand on leur donne un mot isolé.
