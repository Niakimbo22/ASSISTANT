# openWakeWord

- Modèles `app/src/main/assets/wake/melspectrogram.onnx`, `embedding_model.onnx` et
  `hey_jarvis.onnx` : publiés par le projet openWakeWord (github.com/dscripka/openWakeWord,
  release v0.5.1). Le code est sous licence Apache 2.0, les modèles pré-entraînés sous licence
  CC BY-NC-SA 4.0 (usage non commercial). L'embedding dérive du modèle `speech_embedding` de
  Google (Apache 2.0).
- `talos.onnx` et `talos_second.onnx` : classifieurs entraînés pour NicoAssistant sur des voix de synthèse Piper
  (rhasspy/piper-voices) et Supertonic 3 (OpenRAIL-M), sur de la parole française de Multilingual
  LibriSpeech (CC BY 4.0), sur les réunions du corpus SUMM-RE (LINAGORA, CC BY-SA 4.0) et sur les caractéristiques ACAV100M publiées par openWakeWord.
  Même licence que les modèles dont il dépend (CC BY-NC-SA 4.0), usage personnel.
- Exécution par ONNX Runtime (Microsoft, licence MIT).
