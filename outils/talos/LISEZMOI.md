# Entraînement du mot « Talos » (openWakeWord)

Scripts qui ont produit `app/src/main/assets/wake/talos.onnx` (version bêta).

1. `generer.py` : clips « Talosse » (positifs) et phrases proches (négatifs) avec des voix
   Piper françaises (rhasspy/piper-voices, dossier `voices/`).
2. `features.py` : augmentation (réverbération, bruit, filtre, volume) puis fenêtres de
   16 embeddings openWakeWord (modèles `models/melspectrogram.onnx` et `embedding_model.onnx`).
3. `entrainer.py` : classifieur 1536 → 192 → 192 → 1, deux passes (la seconde avec les faux
   positifs les plus forts), export ONNX.

Négatifs génériques : `validation_set_features.npy` et un extrait de
`openwakeword_features_ACAV100M_2000_hrs_16bit.npy` (Hugging Face, davidscripka/openwakeword_features).

Résultat bêta (3,2 h de parole réelle jamais vue) : rappel ≈ 0,73 et ≈ 48 faux réveils par
heure de parole continue au seuil 0,5. Pistes : beaucoup plus de positifs et de voix, extrait
ACAV complet, entraînement plus long.
