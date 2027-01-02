# L'oreille du téléphone (`core/ecoute/`)

Parakeet TDT 0.6B v3 (NVIDIA, CC BY 4.0), exécuté par ONNX Runtime, déjà dans l'appli pour le mot « Talos ».
660 Mo à télécharger une fois, environ 700 Mo de mémoire quand elle sert. Elle écoute sans Internet, et vérifie
les noms quand Google écoute.

## Pourquoi celui-là

300 vrais ordres, dits en français par de vraies personnes (Speech-MASSIVE) :

| Modèle | Mots faux | Phrases parfaites |
|---|---|---|
| **Parakeet v3, export d'istupakov** (choisi) | **7,7 %** | **64,0 %** |
| Le même, export de sherpa-onnx | 8,1 % | 62,0 % |
| Canary 180M Flash | 8,4 % | 59,0 % |
| Orukeet | 9,2 % | 58,7 % |

Une phrase de quatre secondes : un quart de seconde sur deux cœurs d'ordinateur, trois secondes et demie sur le téléphone
simulé de GitHub, qui calcule très mal. Pas mesuré sur un vrai téléphone.

Talos mesure donc son allure (`OreilleTelephone.cout`). Lente, l'oreille ne relit plus la phrase pendant qu'il parle, et ne
vérifie plus les noms de Google. Trop lente (plus de 0,6 s de calcul par seconde de son), elle laisse la place au moteur
vocal d'Android s'il sait écouter sans Internet.

## Ce qu'on lui souffle (`NomsAttendus`, `Faisceau`)

Seule, elle écrit « appelle Maélis » quand le contact s'appelle Maëlys. Le faisceau garde cinq débuts de phrase
en parallèle ; un mot attendu (contact, appli, verbe d'ordre) y gagne un petit bonus, rendu s'il n'est pas écrit
jusqu'au bout. Un mot entendu clairement l'emporte toujours.

| | Sans rien souffler | Avec |
|---|---|---|
| 120 phrases avec un prénom : prénoms justes | 59 | **102** |
| … phrases parfaites | 43 | **94** |
| 93 ordres de vraies personnes : les deux premiers mots justes (`Ecoutes.DEBUTS`) | 77 | **85** |
| 40 pièges (« mais la question, c'est… ») : toujours justes | 37 | 37 |

« Mais le son » est bien plus courant en français que « Mets le son » : c'est pour ça que les débuts d'ordre comptent à part.

## De la voix à l'ordre

Ce que fait le moteur interne de la phrase entendue, comparé à la phrase écrite :

- **ordres** (voix de synthèse) : 98 sur 108 avant que le moteur relise les autres écritures, **102** après ;
- **vraies personnes** (2 031 phrases de Speech-MASSIVE) : 80 demandes comprises de la voix à l'action, **133 sur 149** depuis que
  l'oreille connaît les débuts d'ordre et que le moteur connaît plus de tournures. Les 16 autres sont surtout des noms de
  chanteurs (« Maikel Jackson ») ;
- **pris à tort pour un ordre** : 3 phrases sur 1 882, et les 3 en étaient vraiment un (« rappelez à vingt heures de prendre mon médicament »).

Le moteur essaie aussi les autres écritures de la même voix (« Couple Wi-Fi » → « Coupe le Wi-Fi ») si un son sur quatre au
plus les sépare (`Oreille.sonnePareil`).

## Refaire les mesures

1. Un dossier avec `modele/`, `st/` et, si possible, `massive/` : voir l'en-tête de `preparer.py`.
2. `python preparer.py dossier` fabrique les phrases (`noms.txt`, `ordres.txt`, `pieges.txt` : en ajouter est le meilleur moyen de corriger un raté).
3. `./gradlew testDebugUnitTest -Poreille=dossier --tests '*ParakeetVraiTest*'` : le vrai code de l'appli, sur ordinateur.
   Dix minutes pour les 2 031 vraies phrases ; ce qui a été entendu reste dans `…-lus.tsv`, à effacer pour réécouter,
   et les ratés sont dans `…-rates.txt`.
