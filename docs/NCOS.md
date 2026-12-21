# Applis NC.OS

Talos pilote Dial, Ping, Brume et Clock. Le côté applis est décrit dans `docs/PONT_TALOS.md` du dépôt NC.OS.

- **Accord** : il se donne dans chaque appli, une fois. Réglages › Applis NC.OS (`ui/ncos/`) l'ouvre ou le retire ; l'étape existe aussi dans l'accueil quand une appli de la suite est installée.
- **Appel** (`ncos/ClientNcos`) : une demande, une phrase en réponse, dite telle quelle. Sans réponse à temps, on ne sait pas si c'est fait : jamais de second essai (un SMS partirait deux fois).
- **Phrases** (`core/moteur/PhrasesNcos`) : comprises sans IA, seulement pour les applis raccordées. Sinon, rien ne change.
- **IA** : elle reçoit les outils de Dial, Brume et Clock quand ils sont prêts.

## Messages privés

- Choix de Nico : pas de lecture si la voix reconnue est celle d'un autre. Dans le doute, Talos lit.
- Leur contenu ne part jamais chez Gemini : l'outil ne lui est pas proposé, les raccourcis qui lisent des messages lui sont cachés, et le fil de la conversation note seulement « Messages lus à voix haute ».
- Les conversations masquées de Ping ne sont pas transmises à Talos.

## Limite connue

Pendant un appel, Android coupe en général le micro des autres applis : « raccroche » à la voix a peu de chances de marcher. « Décroche » se dit pendant que ça sonne.
