# Applis NC.OS

Talos pilote Dial, Ping, Brume et Clock. Le côté applis est décrit dans `docs/PONT_TALOS.md` du dépôt NC.OS.

- **Accord** : il se donne dans chaque appli, une fois. Réglages › Applis NC.OS (`ui/ncos/`) l'ouvre ou le retire ; l'étape existe aussi dans l'accueil quand une appli de la suite est installée.
- **Appel** (`ncos/ClientNcos`) : une demande, une phrase en réponse, dite telle quelle. Sans réponse à temps, on ne sait pas si c'est fait : jamais de second essai (un SMS partirait deux fois).
- **Phrases** (`core/moteur/PhrasesNcos`) : comprises sans IA, pour les applis installées. Pas encore raccordée, Talos dit où l'autoriser.
- **IA** : elle reçoit les outils des applis installées. C'est elle qui comprend une demande dite autrement ; c'est Talos qui agit.

## Messages privés

- Choix de Nico : pas de lecture si la voix reconnue est celle d'un autre. Dans le doute, Talos lit.
- Leur contenu ne part jamais chez Gemini : l'IA lance la lecture, Talos dit le résultat lui-même (`ResultatOutil.aDire`), et elle sait seulement « Messages lus à voix haute ». À la voix d'un autre, l'outil et les raccourcis qui lisent des messages ne sont pas proposés.
- Les conversations masquées de Ping ne sont pas transmises à Talos.

## Limite connue

Pendant un appel, Android coupe en général le micro des autres applis : « raccroche » à la voix a peu de chances de marcher. « Décroche » se dit pendant que ça sonne.
