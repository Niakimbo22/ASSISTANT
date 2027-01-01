# Entraînement du mot « Talos » (openWakeWord)

Scripts qui produisent `app/src/main/assets/wake/talos.onnx` et `talos_second.onnx`. À lancer depuis un dossier de travail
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

## Réentraînement du 01/01/2027 : les gens qui discutent

Nico : « il s'active pour rien ». Jusque-là, les faux réveils se mesuraient sur du français **lu**, au micro, sans pièce.
Sur de vraies **réunions** (SUMM-RE, parole spontanée) passées dans de vraies pièces, c'était huit fois pire. Deux causes :

1. **Le modèle n'avait jamais entendu de conversation.** Il a été repris avec 48 h de réunions, dans des pièces, de loin,
   avec musique ou télé derrière ; les « Talos » passent par les mêmes pièces, pour que l'écho ne trahisse pas la réponse.
2. **« Deux appels faibles » sautait la vérification de la voix apprise**, et un son de plus de 0,8 s comptait pour deux.
   C'étaient deux tiers des faux réveils avec voix apprise.

L'app a maintenant deux modèles entraînés séparément et fait la **moyenne** de leurs avis (`WakePipeline.accord`), au lieu de
croire le plus sûr des deux : `talos.onnx` (`n1`, repris de celui du 29/12) et `talos_second.onnx` (`n2`, parti de zéro, un peu
plus gros). `talos_musique.onnx` a disparu. Scripts dans `conversations/`, dans l'ordre : `sons`, `plus`, `generer`, `embs`,
`flux`, `exemples`, `reentrainer` (une fois par modèle), `appels`, `voix`, puis `ev3` pour comparer. Ce sont des scripts de
travail : ils lisent et écrivent dans le dossier courant, sous les noms utilisés ce jour-là.

Réunions, pièces, voix et morceaux jamais entraînés, confiance 0,85. Faux réveils **par heure de parole continue** :

| | Avant, sans voix apprise | Après | Avant, avec voix apprise | Après |
|---|---|---|---|---|
| Réunions, vraies pièces, fond sonore (3,2 h) | 13,1 | 0,9 | 5,2 | 0,03 |
| Réunions, pièce simulée (3,2 h) | 9,1 | 0 | 4,7 | 0 |
| Réunions, micro proche (3,2 h) | 2,5 | 0 | 0,3 | 0 |
| Français lu (10 h) | 1,6 | 0,7 | 0,7 | 0,3 |
| Français lu et musique (5 h) | 2,6 | 1,0 | 0,7 | 0,1 |
| Musique (1 h) | 0,9 | 0 | 0 | 0 |

« Talos » entendus, premier appel / en deux :

| | Avant, sans voix apprise | Après | Avant, avec voix apprise | Après |
|---|---|---|---|---|
| Calme | 99 / 99 % | 98 / 100 % | 100 / 100 % | 100 / 100 % |
| Dans une pièce | 100 / 100 % | 97 / 98 % | 96 / 98 % | 98 / 98 % |
| Loin, dans une pièce | 97 / 98 % | 94 / 96 % | 92 / 95 % | 94 / 94 % |
| Musique 10 dB sous la voix | 82 / 92 % | 82 / 89 % | 94 / 94 % | 92 / 95 % |
| Aussi forte que la voix | 45 / 51 % | 47 / 57 % | 60 / 61 % | 64 / 65 % |
| Télé 10 dB sous la voix | 85 / 91 % | 85 / 91 % | 82 / 88 % | 81 / 81 % |

Avec voix apprise : 10 personnes simulées, mélanges de voix d'entraînement ; à lire en écart, pas en absolu. Peu de faux
réveils restent, donc les derniers chiffres sont à une ou deux unités près. Rien n'est mesuré sur un vrai téléphone.

## Affinage du 29/12/2026 : la musique du haut-parleur

Nico devait dire « Talos » cinq ou six fois. Deux causes trouvées à la mesure :

1. **La voix apprise refusait la moitié des appels dans la musique.** Apprise au calme, elle comptait pour un
   tiers de la confiance et devait dépasser 0,5 ; dans la musique, elle tombe vers 0,35. Elle ne sert plus qu'à
   écarter ce qui ne lui ressemble pas du tout (0,3, ou 0,2 quand le téléphone joue du son).
2. **Le modèle n'avait jamais entendu de fond plus fort que le mot**, ce qui est le cas du haut-parleur du téléphone.

Le modèle du 24/12 a été repris (pas refait) avec 13 800 « Talos » jusqu'à 13 dB sous la musique, et 28 h de son
piège. Scripts dans `affinage/`, dans l'ordre : `sons`, `generer`, `sous_la_musique`, `fauxemb`, `plus`, `passe1`, `passe2`,
`melanger` (trois quarts du nouveau, un quart de l'ancien : moins de faux réveils que le nouveau seul), `juger`. Ce sont des
scripts de travail : ils lisent et écrivent dans le dossier courant.

Seul, il perdait un peu au calme (98 → 94 %). L'app garde donc les deux : `talos.onnx` (24/12) et
`talos_musique.onnx` (29/12), et croit le plus sûr des deux. Quand le téléphone ne joue rien, le second doit être
bien plus sûr de lui (1,6 en logit, `WakePipeline.retenue`).

Voix, morceaux et heures de parole jamais entraînés, sans voix apprise, 0,85, premier appel / en deux (`duo.py`) :

| | 24/12 seul | Les deux, téléphone muet | Les deux, téléphone qui joue |
|---|---|---|---|
| Calme | 98 / 98 % | 98 / 98 % | |
| Très loin, pièce qui résonne | 94 / 96 % | 95 / 96 % | |
| Musique 10 dB sous la voix | 92 / 95 % | 93 / 96 % | 96 / 97 % |
| Musique 5 dB sous la voix | 82 / 90 % | 90 / 93 % | 93 / 95 % |
| Aussi forte que la voix | 65 / 75 % | 74 / 81 % | 78 / 86 % |
| 5 dB plus forte | 32 / 40 % | 43 / 51 % | 52 / 58 % |
| 10 dB plus forte | 10 / 11 % | 13 / 16 % | 18 / 22 % |
| Faux réveils/h, français lu (10 h) | 1,09 | 1,59 | 2,09 |
| Faux réveils/h, musique (1 h) | 1,10 | 1,10 | 2,20 |

Avec la voix apprise (`voix_apprise.py`, 10 personnes simulées, mélanges de voix d'entraînement : à lire en écart, pas en
absolu), ancienne règle et ancien modèle → les deux modèles et la nouvelle règle, premier appel : calme 99 → 100 %,
musique 10 dB dessous 90 → 100 %, aussi forte 71 → 96 %, 5 dB plus forte 30 → 74 %, 10 dB plus forte 12 → 40 %.
Faux réveils/h : français lu 0 → 0,6 au plus, musique 0 → 0,7.

Rien de tout ça n'est mesuré sur un vrai téléphone, ni l'anti-écho d'Android (`AntiEcho`), qui devrait aider en plus.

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
