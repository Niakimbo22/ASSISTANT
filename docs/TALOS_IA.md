# Talos, vraie IA

Talos comprend n'importe quelle phrase, choisit seul les actions du téléphone, répond à voix haute et garde le fil de la conversation. Les demandes simples, elles, se font sur le téléphone, sans IA ni Internet.

## Parcours d'une phrase

1. Talos écoute la phrase avec ses propres oreilles (voir « Ses oreilles ») ; à défaut, le moteur vocal d'Android, comme avant.
2. **Voie express** : un raccourci sûr, puis le **moteur interne** (voir plus bas). Tout de suite, sans IA ni réseau, même en pleine conversation.
3. Sinon, la phrase part à l'IA (`ia/TalosIa`) :
   - le cerveau répond avec du texte et/ou des appels d'outils ;
   - Talos exécute les outils et renvoie les résultats, puis recommence (6 tours au plus) ;
   - la réponse finale est dite à voix haute et s'affiche sur la carte d'écoute, avec la liste des actions faites.
4. **Conversation suivie** (`Personnalite.attendLaSuite`) : le micro se rouvre seulement si l'échange continue (Talos a posé une question, ils discutent, ou l'utilisateur enchaîne sans l'avoir rappelé). Après une recette, une explication ou un fait demandé une fois, il reste fermé : rouvrir lui redemandait la parole pour rien (retour de Nico, 01/01/2027). Une longue réponse reste affichée 90 s, lumières éteintes (`Answered.aSuivre`). Un silence ou un « merci » termine l'échange. Le micro ne se rouvre pas non plus après une action qui ouvre une appli ou lance de la musique.
5. Pendant 5 minutes, l'IA garde le contexte. Elle apprend aussi ce que le téléphone a fait sans elle (`TalosIa.noter`).

## Moteur interne (`core/moteur/`)

Demande de Nico : « appelle papa » ne doit pas passer par Gemini. `MoteurInterne` comprend le français parlé avec des règles : rien à télécharger, instantané, hors ligne.

- **Couvre** : appeler, SMS, WhatsApp, ouvrir une appli ou les réglages, musique, volume, luminosité, minuteur, réveil, lampe, Wi-Fi, Bluetooth, mode avion, Ne pas déranger, itinéraire, note, capture d'écran, heure, date, batterie. Et les applis NC.OS raccordées (`docs/NCOS.md`).
- **Règle d'or** : la phrase entière doit être comprise, et le contact ou l'appli doit exister. Un mot de trop (« quand je rentre », « du salon », « pas ») et la phrase va à l'IA. Les pièges connus sont dans `MoteurInterneTest` : en ajouter à chaque raté.
- **Deux demandes** (« … et coupe le son ») : toutes comprises, ou l'IA s'occupe du tout.
- **Rien ne part vers quelqu'un sans un « oui »** : appel, SMS, WhatsApp, et raccourcis qui en contiennent, que la demande vienne du moteur ou de l'IA (`EnvironnementIa.verifier`). La question dit le nom exact du carnet d'adresses et la carte affiche le numéro. Deux contacts du même nom : Talos demande lequel, par la fin du numéro.
- **Haut-parleur** : « appelle papa en haut-parleur ».
- **Rappels et réveils** : « rappelle-moi à 18 h de sortir le linge », « réveille-moi à 7 h tous les lundis », minuteurs nommés ou nus (« 10 minutes », « un chrono de 5 minutes »). « Baisse à fond » coupe le son.
- **`Oreille`** : si la phrase telle quelle ne donne rien, le moteur relit avec les confusions courantes de la dictée (« mais un réveil » → « mets », « étaient la lampe » → « éteins »), puis essaie les autres écritures de la même voix : « Couple Wi-Fi » → « Coupe le Wi-Fi », tant qu'un son sur quatre au plus les sépare. Mesuré sur 1 937 vraies phrases qui n'étaient pas des ordres : aucune prise à tort de plus. Jamais sur un texte libre (message, note, recherche) : ce que l'utilisateur dicte n'est pas corrigé.
- **Gestes** : « retourne à l'accueil », « retour », « montre mes notifications », « verrouille le téléphone » (accessibilité).
- **Négation** : « n'appelle pas papa » ne lance jamais le raccourci « appelle {contact} » (`MatchEngine`).
- **Questions simples, dites n'importe comment** (`QuestionsSimples`, 02/01/2027, après « à quelle heure elle est ma prochaine alarme » en mode avion) : alarmes, minuteurs, heure, date, batterie, appels manqués, messages. L'ordre des mots ne compte pas : le mot du sujet, un signe de question, et rien d'autre que des mots connus. Réservé à ce qui ne fait que lire. Si Clock ne répond pas ou n'est pas autorisée, `ProchainReveil` lit ce qu'Android annonce.
- **Calculs** (`Calcul`) : « 12 fois 8 », « 20 % de 45 ». Gemma a répondu 64 au premier. Jusqu'au 02/01/2027, le « x » de « six », « dix » et « deux » passait pour une multiplication : tout calcul écrit en lettres partait à l'IA.
- **Dates** (`Calendrier`, 02/01/2027) : « le 14 juillet tombe quel jour », « combien de jours avant Noël », « c'est quand Pâques », « on sera quel jour dans trois semaines ». Fêtes mobiles et changement d'heure compris. Une IA devine les jours de la semaine, le téléphone les compte.
- **L'heure ailleurs** (`Ailleurs`, 02/01/2027) : « quelle heure est-il à Tokyo », « combien de décalage avec New York ». Les fuseaux d'Android, heure d'été comprise. Un pays à plusieurs fuseaux donne deux villes. Ajouter un lieu : un mot dans `TABLE`.
- **S'il manque quelque chose** (durée, heure, homonyme, message), Talos le demande et comprend la réponse sans l'IA.
- **Face aux raccourcis** (`Arbitrage`) : ceux de l'utilisateur passent d'abord. Ceux livrés avec l'app et jamais modifiés laissent la main au moteur, comme les phrases très larges (« mets {titre} » n'attrape plus « mets un minuteur »).
- **Réponses** (choix de Nico) : muet quand ça se voit ou s'entend (lampe, volume, pause, appli), phrase très courte sinon, avec une formule selon le ton une fois sur trois (`StyleReponse`). Un échec est toujours dit.
- **Micro** : se rouvre seulement si une conversation était en cours.
- **Réveils, chrono, dernier appel** (`PhrasesUtiles`) : « annule mon réveil de 7 h » (l'horloge du téléphone n'obéit pas toujours : Talos relit le prochain réveil annoncé par Android avant d'en parler), chronomètre de Talos (`core/chrono`), « rappelle le dernier numéro », « qui m'a appelé » (autorisation « Historique d'appels »).
- **Se corriger** (`OuiNon`, `Accord.Corrige`) : à « J'appelle Papa ? », répondre « non, plutôt maman », « maman » ou « oui, mais en haut-parleur ». La nouvelle demande repose toujours sa propre question. Si le moteur ne comprend pas la correction, l'IA prend la suite en sachant que rien n'est parti.
- À l'écran : « Sur le téléphone ». L'IA locale s'affiche « Gemma ».

### Répliques (`Repliques`)

Demande de Nico (26/12/2026) : des expressions qui le font rire, comprises sans IA. « Clip-moi ça », « rapport de situation », « protocole soirée », « autodestruction »…

- **En ajouter une** : une ligne dans `Repliques.TOUTES` (ce qu'il dit, ce que Talos répond, et les `ordres`, écrits comme des phrases ordinaires). Un cas dans `RepliquesTest`.
- **La blague attend la réussite** : si l'action rate, Talos dit la raison, pas la réplique. Elle vient avant l'action quand le son va être coupé ou monté, ou le téléphone verrouillé.
- **En pleine discussion avec l'IA**, celles qui ne font que répondre lui sont laissées.
- **Les Avengers** : son groupe Snap (`OPEN_SNAP_CHAT`, `a11y/PiloteSnap`). Le nom se demande une fois et reste sur le téléphone, jamais dans ce dépôt, qui est public. « Les Avengers, c'est … » le change. Snap n'a pas de lien vers un groupe : il faut le pilotage de l'écran. Les repères sont ceux de Snapchat 14.33, pris au projet libre Puma (NFI) ; la loupe n'a pas de nom lisible, seulement un identifiant. Un nom mal dicté se rattrape avec ceux que Snap affiche. Introuvable, Talos redemande le nom (`Commande.siRate`). Écran inconnu : « envoie le rapport » partage sa forme, sans aucun nom. Essai simulé : partie `snap`.
- **Doom** : son père. Même question que « appelle papa » avant d'appeler ; un vrai contact de ce nom passe avant.
- **Sieste** : le minuteur favori de Clock nommé « Sieste » (demande `lancerFavori`), sinon vingt minutes.

### Vite, puis il se corrige (`CerveauGemini.courir`, `Relecture`)

Choix de Nico (02/01/2027), après des réponses trop lentes, absentes ou fausses. Jusque-là, une vraie question partait d'abord aux modèles Flash : vingt réponses gratuites par jour chacun, et 2 à 12 secondes avant le premier mot. À la voix, depuis :

1. **Le plus rapide répond** : `ModeGemini.RAPIDE`, des Flash-Lite (premier mot en 0,4 s environ, 500 réponses par jour chacun), puis les Gemma hébergées par Google (des milliers par jour).
2. **Une course** : sans un mot après 1,1 s (1,9 s quand il compte ou réfléchit un peu), la même question part aussi à un deuxième modèle, puis à un troisième. Un sur deux passe par une autre connexion (`TransportHttp.renfort`) : si la première est morte, l'autre ne l'est pas. Le premier qui parle gagne, les autres sont coupés. Sept secondes au plus, neuf pour une question.
3. **Une réponse vide ou illisible** ne devient plus « Je préfère ne pas répondre à ça » : le modèle suivant essaie. Un vrai refus reste un refus (`FormatGemini.estUnRefus`).
4. **Un modèle plus malin relit** (`TalosIa.relire`, quinze secondes au plus) ce qui se vérifie : un fait, un calcul (`Personnalite.seVerifie`). Juste : rien ne se passe. Faux : « Je me corrige. … », dans la foulée s'il parle encore, sinon dès qu'il s'est tu (`AssistantPipeline.corrections`). S'il a déjà enchaîné, l'IA le lui dit au début de la réponse suivante, pendant une minute.

- **Une action qui se voit** (« mets du Jul ») ne repasse plus par le cerveau pour la phrase de fin : une seconde de gagnée (`SessionCerveau.conclure`).
- **L'actualité** (`Personnalite.estDActualite`) part droit à la recherche Google : de tête, un modèle raconte l'an dernier.
- **La température n'est plus forcée** pour Gemini 3 et après : Google demande de laisser celle d'origine, la baisser fait tourner en rond.
- Un appel d'outil commencé par un modèle et fini par un autre portait une signature refusée (erreur 400) : elle est remplacée par celle que Google prévoit pour ça.
- Un quota du jour épuisé n'est redemandé qu'après minuit, heure de Californie.

Il ne cherche en ligne que ce qui change ou se vérifie. Une recherche ratée ne se raconte pas : il répond avec ce qu'il sait.

### Courte ou complète (`Personnalite.veutTout`)

« Donne-moi une recette » ne donnait que les ingrédients : la consigne « une phrase, deux au maximum » valait pour tout. Le réglage de longueur ne vaut plus que pour les questions simples et les discussions. Ce qui se suit ou se garde (recette, étapes, liste, comparaison, explication, histoire, texte) se donne en entier, et un rappel accompagne la phrase (`rappelDeContenu`), car les petits modèles oublient vite une consigne générale. « Juste les ingrédients » ou « en deux mots » l'emporte.

### « Recommence » (`Reprise`)

« Vas-y, rappelle-les », « réessaie », « encore » : la dernière chose faite sur le téléphone se refait tout de suite, sans IA, pendant cinq minutes. Un appel ou un message redemande son « oui ». Si l'IA a répondu entre-temps, la phrase est pour elle.

### L'attente (`tts/naturelle/Patience`, `ClipsAttente`)

« Une seconde » se calculait pendant que la réponse arrivait, puis se faisait couper au milieu d'un mot : c'était la voix bizarre d'une demi-seconde. Choix de Nico (02/01/2027) :

- rien avant 3,5 secondes, puis toutes les 5 secondes : **un son doux et une phrase courte, chacun son tour**. L'attente suivante commence par l'autre ;
- les phrases sont calculées d'avance et gardées : elles partent tout de suite, et ne sont jamais coupées. La réponse suit ;
- toute voix coupée (il lui parle par-dessus, il ferme la carte) s'éteint en 90 millisecondes au lieu de claquer.

Si Gemma prend le relais, il le dit.

## Les cerveaux (`ia/Cerveau.kt`)

| Choix | Comportement |
|---|---|
| Les deux (par défaut) | Gemini d'abord ; si le réseau ou le quota manque, l'IA du téléphone prend le relais |
| Gemini | API REST gratuite (Google AI Studio). Clé et modèle choisis dans l'accueil. Le modèle est pris dans la liste réelle autorisée par la clé (mode Rapide : Flash-Lite, mode Malin : Flash). Si Google le renomme, Talos le re-détecte |
| Sur le téléphone | Gemma 4 E2B via LiteRT-LM 0.16.1, environ 2,5 Go téléchargés une fois (version du modèle figée). Utilise le GPU s'il est disponible, sinon le processeur. Libéré de la mémoire après 8 minutes sans usage |
| Désactivée | Seulement les raccourcis, comme avant |

LiteRT-LM 0.16.1 est compilé en Kotlin 2.2 : `-Xskip-metadata-version-check` permet de l'utiliser sans faire monter tout le projet (Compose, Room, KSP). Les versions suivantes exigent Kotlin 2.4.

**Panne de Gemini** (`CerveauGemini`) : surcharge (5xx), quota (429) ou modèle retiré (404), le modèle suivant de `ModeGemini.ordre` prend la suite dans la même conversation. Le modèle en panne est évité 1 min, 5 min ou 24 h. Le journal de l'app note le code et le modèle. « Vérifier » dans les réglages pose une vraie question : une clé peut être bonne sans qu'aucun modèle ne réponde.

**Internet marche, mais Gemini ne répond pas** (02/01/2027 : un fait divers de Grenoble, et Gemma a répondu « Je ne sais pas ce que tu veux dire »). Dans l'ordre :

1. Une coupure de connexion est retentée une fois (`COUPURE_MS`), et la course passe par une deuxième connexion. Du Wi-Fi à la 5G, les connexions sont rouvertes (`Reseau.verifier`) : s'en servir laissait Gemini muet jusqu'au bout.
2. Une question sur le monde (`Personnalite.demandeUnFait`) part à la recherche Google (`TalosIa.parGoogle`), qui passe par un autre modèle. Sa réponse se dit telle quelle.
3. Sinon, Gemma. Si elle ne connaît pas l'événement, elle dit que Gemini n'a pas répondu (`Personnalite.SANS_GEMINI`).

La cause (code, modèle, silence ou coupure) est écrite dans l'historique de l'appli, même quand Gemma a répondu : ce jour-là, elle n'était notée nulle part.

**Place de l'IA du téléphone** (`Carrure`) : Gemma lit 6 144 jetons en tout. Jusqu'au 02/01/2027, elle recevait la même consigne et les mêmes outils que Gemini (7 512 jetons) et refusait chaque question : « L'IA du téléphone a calé ». Vérifié avec le même modèle sur ordinateur.

- **PETITE** : consigne courte (`Personnalite.court`) et outils les plus utiles (`CatalogueOutils.alleger`), environ 2 000 jetons. Ceux qui demandent Internet n'y sont pas sans réseau. Une discussion qui s'allonge repart dans une session neuve, derniers échanges rappelés en court. `CatalogueOutilsTest` échoue si ça redevient trop gros.
- **MINIMALE** : si elle cale quand même, un seul second essai, sans outil et sans rien dire. Si la cause n'est pas la longueur, le moteur est rechargé sur le processeur. La phrase d'après repart normalement.
- **Toujours rien** (choix de Nico) : deux phrases courtes, pourquoi et ce qui marche sans Internet (`TalosIa.horsLigne`).
- Essayé sur ordinateur, pas sur son téléphone : culture générale, blague, recette, message à relire, minuteur et lampe, tous bons. Elle date un peu : sans Internet, elle doit dire qu'elle ne peut pas vérifier l'actualité.

## Outils (`ia/Outils.kt`)

- Ils sont générés depuis l'`ActionRegistry` : nom `action_<type>`, description, et paramètres tirés du `paramsSchema`. Une nouvelle action du catalogue devient donc utilisable par l'IA sans rien écrire.
- Ne sont proposées que les actions dont le moyen d'agir est disponible (Shizuku, accessibilité), ou qui ont un repli.
- Exclues : SPEAK, SHOW_TOAST, WAIT, SEND_INTENT, RUN_AUTOMATION, ASK, AI_TASK. Les raccourcis passent par `lancer_raccourci`, avec leurs vrais noms.
- `memoriser` et `oublier` alimentent la mémoire.
- **Appeler sans redemander** (demande de Nico, 31/12 ; `core/apprentissage/Confiance`) : au troisième appel vers la même personne, Talos propose de répondre « toujours » (bouton « Oui, et ne plus me demander » dès le premier). Ensuite, il annonce l'appel, finit sa phrase (`Speaker.attendre`), puis appelle. Par contact, jamais pour un numéro dicté ni pour la voix de quelqu'un d'autre. « Redemande-moi avant d'appeler papa » ou la corbeille de « Ce que tu lui as appris » l'annule. Un message se relit toujours.
- **Confirmation** (choix de Nico) : les commandes système (`RUN_SHELL`) demandent un « oui », par bouton ou à la voix. Tout appel ou message aussi (choix de Nico) ; un SMS est relu, puis envoyé sans ouvrir d'appli. Toucher ou écrire à l'écran d'une autre appli demande aussi un « oui ».
- **Jamais deux fois** : si le cerveau lâche après une action, l'action n'est pas refaite ; Talos dit ce qui est fait.
- **« C'est fait » se vérifie** : SMS (accusé d'envoi d'Android), Ne pas déranger, musique, Wi-Fi et Bluetooth sont relus avant de l'annoncer. Un écran seulement ouvert est dit comme tel.

## Mémoire et personnalité

- `MemoireTalos` : au plus 60 faits, stockés sur le téléphone, visibles et effaçables dans Réglages › Intelligence. Ils sont injectés dans le prompt.
- `Personnalite` : Jarvis par défaut (ou Pote, ou Neutre), longueur des réponses, humour, nom à utiliser (« Monsieur » fait passer au vouvoiement). Les réponses sont écrites pour être écoutées : pas de markdown ni d'émojis, et `TalosIa.nettoyer` filtre le reste.
- Voix : vitesse et hauteur de la synthèse vocale.

## Apprendre en parlant (`core/apprentissage/`)

Demande de Nico : qu'il devine quand il a un indice, qu'il demande sinon, et qu'il retienne.

- **Proches** (`Liens`) : « appelle ma copine ». Indices : un cœur dans le nom du contact (sauf la famille : « Maman ❤️ »), ou un fait déjà raconté. Une piste : « Ta copine, c'est Angelina ? ». Aucune : « C'est qui, ta copine ? ». « Ma copine, c'est Angelina » marche aussi, et « c'est qui ma copine ? », « oublie qui est ma copine ».
- **Lieux** (`Lieux`) : la maison, le travail, le lycée, « chez ma copine ». L'adresse se demande une fois.
- **Choses** (`Choses`) : « ma playlist du matin », « ma banque », « mon jeu préféré ».
- **Tournures** : une phrase pas comprise puis redite (`Reformulation`) : « Quand tu dis « balance la loupiote », je fais ça aussi ? ». Ou deux fois la même phrase et les mêmes actions de l'IA (`Habitudes`) : ensuite, Talos s'en passe. Rien qui parte vers quelqu'un, rien qui dépende du moment (« encore », « demain »). « Non, pas ça » juste après fait oublier.
- **Où** : `Reperes`, dans le fichier de la mémoire, visible et effaçable dans Réglages › Intelligence. L'IA reçoit seulement la liste des mots connus (« ma copine », « la maison ») ; le nom et l'adresse n'y sont pas, le téléphone fait la correspondance (`EnvironnementAndroid`). Ce que tu réponds à ces questions ne lui est pas raconté non plus.
- La voix de quelqu'un d'autre n'apprend rien à Talos, et n'apprend rien de lui.

## Téléphone verrouillé (`core/verrou/`)

Choix de Nico : l'inoffensif pour tout le monde, tout le reste s'il reconnaît sa voix.

- **Inoffensif** (`Verrou.inoffensive`) : lampe, volume, luminosité, musique, minuteur, réveil à mettre, chrono, météo, heure. Une nouvelle action est refusée tant qu'elle n'est pas dans la liste. Le Wi-Fi et le mode avion n'y sont pas : ils rendraient un téléphone volé introuvable.
- **Le reste** : sa voix, avec un seuil plus strict que d'habitude (`Locuteur.decider`), ou son code, demandé tout de suite par-dessus la carte. Un appel ou un message demande en plus son « oui ».
- Vaut pour le bouton power, le mot d'activation et les écouteurs, et pour les raccourcis, jugés sur toutes leurs actions. L'IA n'a alors que les outils inoffensifs, et rien de personnel.
- La voix n'est pas un vrai verrou : un enregistrement ou une voix proche peut passer. Réglage pour s'en tenir au code : Réglages › « Talos », Téléphone verrouillé.

## Rapidité

Temps entre la fin de la phrase et le premier son de la réponse, mesuré par `core/pipeline/Chrono` (journal `NICO_IA`, et affiché dans Réglages › Intelligence › Rythme).

- **Fin de parole** : 0,7 s de silence (réglable). Avec ses oreilles (`core/ecoute/FinDePhrase`), c'est la voix qui compte, pas les mots : dès 280 ms de blanc, la phrase se fait écrire, et le texte est déjà là quand le silence est confirmé. Avec le moteur d'Android (`core/stt/FinDeParole`), plus de mot nouveau et micro retombé au bruit de fond. Phrase en suspens (« envoie un message à… ») : 2,5 fois plus de temps.
- **Gemini en flux** (`streamGenerateContent`, SSE) : `DecoupeurPhrases` sort chaque phrase dès qu'elle est complète, et la voix la dit pendant que la suite s'écrit. Réflexion interne au minimum (`thinkingConfig`), avec repli si le modèle le refuse.
- **Jusqu'à trois modèles en course** : voir « Vite, puis il se corrige ». Un modèle trop lent est évité 90 s.
- **Connexion** (`ia/gemini/Reseau`, OkHttp) : gardée ouverte d'une question à l'autre, et ouverte dès que l'écoute commence.
- **Voix** : première phrase en 5 étapes, les suivantes en 8.
- **Une seule carte par demande** : `AssistantState.Running.heard` garde la question affichée pendant qu'il cherche ou agit ; seule la légende change (`ListeningIsland.Demande`, vérifié image par image par `CarteStableTest`).
- **Repli sur Gemma** : après une panne, Gemini est redemandé au bout de 30 s (5 min pour un quota), avec les derniers échanges en rappel. Avant, Gemma restait en place jusqu'à la fin de la conversation.

## Ses oreilles (`core/ecoute/`)

Demande de Nico (02/01/2027) : « il comprend encore mal certains mots ». Jusque-là, Talos n'avait que le moteur vocal d'Android, et le début des phrases se perdait pendant que le micro passait de l'un à l'autre. Ses choix : Google à chaque phrase quand il y a Internet, les noms de ses contacts soufflés (jamais un numéro), et une oreille précise dans le téléphone.

| Oreille | Quand | Comment |
|---|---|---|
| **Google** (`OreilleGoogle`) | avec son accord, Internet et une clé Gemini | `gemini-transcribe-live-1`, en direct : le son part pendant qu'il parle, le texte est fini 0,1 à 0,4 s après |
| **Le téléphone** (`OreilleTelephone`) | sans Internet, si Google lâche, ou s'il bute sur un nom | Parakeet, 660 Mo téléchargés une fois. Mesures et banc d'essai : `outils/oreille/LISEZMOI.md` |
| **Android** (`SpeechManager`) | ni l'une ni l'autre | comme avant |

- **Talos tient le micro du premier au dernier mot** (`EcouteMaison`). La veille lui passe le sien tout ouvert, avec la dernière seconde de son (`RelaisMicro`) : « Talos, appelle Maman » se dit d'une traite. Après sa réponse, il écoute dès son dernier mot, et trie son propre écho.
- **Qui a raison** (`Arbitre`) : Google sur les mots, le téléphone sur les noms. « Appelle Élise » chez Google et « Appelle Maëlys » sur le téléphone, avec Maëlys dans le carnet : c'est Maëlys.
- **Les mots soufflés** (`Carnet`) : à Google, 200 au plus, ceux qu'il écrirait mal (un « Thomas » n'en a pas besoin) ; au téléphone, tout le carnet, qui n'en sort pas, et la façon dont s'ouvre un ordre.
- **Internet lâche en pleine phrase** : le téléphone l'écrit, sinon Gemini réécoute le son d'un bloc, sinon Android. Ensuite, trois minutes sans Internet pour l'écoute.
- **Un bruit, ou « Talos » tout seul** : il continue d'écouter, sans rouvrir le micro.
- **La musique se met en pause** le temps de la phrase, puis reprend (`FocusEcoute`).
- **Accord** (`ChoixEcoute`) : demandé une fois, à la première vraie question, ou par un bouton dans « Quoi de neuf ». Sinon, Réglages › Intelligence, Compréhension : la dernière panne de Google s'y lit, et « Rythme » dit quelle oreille a entendu la dernière phrase.
- **Essais** : le protocole de Google face à un faux serveur (`OreilleGoogleTest`) ; l'oreille du téléphone sur un vrai Android (`essai.yml`, partie `oreille`, du téléchargement au texte). `GeminiVraiTest` (workflow « Essai de Gemini ») essaie le vrai Google, avec une clé mise dans le secret `GEMINI_ESSAI`. Pas encore vérifié sur un vrai téléphone.

## Comprendre la dictée

Ce qui suit vaut pour toutes les oreilles, sauf mention contraire.

- **Vocabulaire soufflé** (`core/stt/Vocabulaire`, Android 13+) : prénom, applis et contacts sont donnés au moteur vocal d'Android, qui les préfère à un mot voisin. Les contacts restent de côté si l'écoute ne peut pas se faire sur le téléphone.
- **Le résultat complet** est attendu jusqu'à 1,2 s après la fin de la phrase (0,5 s avant), au lieu de garder un texte partiel.
- **L'IA** reçoit jusqu'à trois autres transcriptions, et demande en cas de doute.
- **Noms rares** (`core/noms`) : `Phonetique` donne le même code à « Deklan », « Déclan » et « des clans ». Un contact ou un proche qui sonne pareil donne une autre lecture de la phrase, essayée par le moteur interne et proposée à l'IA ; la phrase d'origine reste. Un mot appris en corrigeant Talos (outil `retenir_mot`, après un « oui ») est remplacé d'office. Un nom de contact peut partir à Gemini s'il sonne comme ce qui vient d'être dit.
- **Ponctuation** (demande de Nico, 24/12) : `EXTRA_ENABLE_FORMATTING` la demande à Android 13+ (en priorité rapide, soignée quand il dicte un message ou explique un réflexe). En contrepartie, Android ne rend alors que deux textes, avec et sans ponctuation, au lieu de cinq variantes. Si le moteur vocal n'en met pas, `Ponctuation` s'en charge pour les messages et les notes, sur le téléphone, avec des règles prudentes qui ne changent aucun mot.
- **Réécouter en cas de doute** (choix de Nico, 24/12, après « Bouc émissaire »), quand Google n'écoutait pas déjà :
  - `core/stt/Doute` cherche les indices d'une erreur : mots seuls sans contexte, sens d'un mot demandé, moteur vocal qui hésite ou note un mot faible (Android 14+), phrase redite, « non, j'ai dit… ». Une demande comprise en entier par le moteur interne n'est jamais réécoutée, sauf un titre de chanson.
  - `ReecouteGemini` envoie le son à `gemini-transcribe-1` (gratuit, avec les mots appris en `customVocabulary`), relayé après 1,5 s ou en cas de refus par un modèle Flash-Lite. 5 s au plus, puis Talos répond à ce qu'il avait entendu.
  - Le son n'existe que si Talos tient le micro (voix apprise et partage accepté). Sinon, l'IA peut appeler l'outil `reecouter` : Talos fait redire la phrase, et l'enregistre lui-même (`SpeechManager.enregistrer`) sans repasser par le moteur vocal.
  - `Reentendus` retient la correction : la même phrase mal écrite est corrigée sur place, et le mot est soufflé au moteur vocal. Effaçable dans Réglages › Intelligence.
  - **Accord** : demandé une fois, au premier doute (`ChoixReecoute`). Jamais pour la voix d'un autre, ni téléphone verrouillé sans voix reconnue, ni pour une réponse sur ses proches.
  - Mesuré avec un autre moteur vocal (Vosk) et trois voix de synthèse : 11 ratés repérés sur 15, et 2 réécoutes inutiles sur 60 phrases courantes. Pas mesuré avec le moteur de Google, ni avec une vraie clé.
- **Internet lâche** pendant l'écoute précise : Talos demande de répéter et reste sur le téléphone 3 minutes.
- **« Non, j'ai dit… »** : avec Google, la phrase redite est la bonne ; l'ancienne est oubliée et la correction retenue. S'il répète la même phrase, c'est la réponse qui n'allait pas : l'IA en est prévenue.
- **Écoute précise** (coupée par défaut) : la transcription en ligne d'Android. Le son quitte alors le téléphone. Ne se propose plus quand Talos a ses oreilles.
- **Mémoire** : Talos relit ce qu'il va noter et attend un « oui » (choix de Nico, après un « Clermont-Ferrand » mal entendu).
- **Prénom** (`tts/Prononciation`) : plusieurs écritures à écouter, la voix lit celle choisie, l'écran ne change pas.

## Écrire à Talos

Demande de Nico (25/12). Ses choix : sur la carte, sur l'accueil et depuis l'écran du téléphone ; petite carte agrandissable en discussion ; réponse écrite et muette, avec un bouton pour l'écouter ; phrase mal entendue corrigée au doigt et retenue ; page blanche à chaque arrivée, les anciennes discussions dans un historique (sa correction du 25/12, avant : une seule, qui continuait).

- **Entrées** : la barre en bas de l'accueil, le petit clavier de la carte pendant l'écoute, l'icône « Écrire » (appui long sur l'icône de Talos) et la barre `WidgetEcrire`, à poser depuis Réglages › Écrire à Talos. Les deux dernières ouvrent `AssistActivity` avec `ACTION_ECRIRE`, sans ouvrir l'appli ni le micro.
- **`AssistantSession.ecrit`** : tant qu'il est vrai, le micro reste fermé, `Speaker` est muet, et la carte ne se referme pas seule. Parler (micro, « Talos », bouton power) le repasse à faux. Ouvrir le clavier pendant une réponse à la voix la laisse finir, sans le son.
- **`AssistantPipeline.repondreAuClavier`** : même chemin qu'à la voix (réflexes, moteur interne, IA), sans doute, sans noms corrigés ni phrase « déjà mal entendue ». L'IA est prévenue que c'est tapé. Une question posée (« J'appelle Papa ? ») se règle aussi en tapant « oui », « non » ou « plutôt maman ».
- **Corriger** (`corrigerAuClavier`) : toucher la phrase entendue la met dans le champ. La correction rejoint `Reentendus` seulement si la phrase avait été dite et que les deux textes sonnent pareil.
- **`core/discussion/Discussion`** : la discussion en cours et 50 anciennes, de 100 échanges au plus, dans `noBackupFilesDir/discussion.json`. Arriver pour écrire (carte fermée) range la précédente et fait oublier son fil à l'IA. À la voix, une pause de 5 minutes fait pareil. N'y vont ni les ordres simples dits à la voix (« allume la lampe »), ni ce que dit quelqu'un d'autre.
- **Rouvrir une ancienne** : l'IA en retrouve les 5 derniers échanges. `Echange.pourIa` exclut les messages lus et ce qu'il dit de ses proches.
- **Téléphone verrouillé** : la discussion ne s'affiche pas, et une phrase tapée ne vaut pas sa voix : tout ce qui n'est pas inoffensif demande le code.
- Essai avec le vrai clavier d'Android : `essai/ecrire.py` (partie « ecrire »).

## Les trois modes

Demande de Nico (25/12). Ils se choisissent sur la carte (`ChoixMode`) et dans Réglages ; le dernier choisi reste.

| Mode | Il | Talos | Cerveau |
|---|---|---|---|
| Voix | parle | répond à voix haute, avec ou sans le texte (`Prefs.texteVisible`) | Flash-Lite, réflexion minimale (légère pour un calcul), puis relecture par un modèle Flash |
| Texte | parle | écrit, sans parler | Flash, réflexion moyenne (`CerveauGemini.pose`) |
| Écrire | écrit | écrit, sans parler | pareil |

- `Prefs.speakReplies` porte le choix Voix ou Texte. `AssistantSession.ecrit` : la réponse s'écrit ; `tape` : il est au clavier.
- En mode Texte, la fin de sa phrase est guettée 1,1 s au lieu de 0,7, la carte reste ouverte, et le micro ne se rouvre seul que si Talos pose une petite question.
- Changer de mode en pleine discussion change de cerveau : `TalosIa` ouvre une session neuve et lui rappelle le fil.
- Bouton des écouteurs : toujours à voix haute, le téléphone est dans la poche.
- « Réfléchir plus à l'écrit » se coupe dans Réglages. Le choix Rapide ou Malin de Gemini ne vaut plus que pour la voix, et repart sur Rapide.

## Faire connaissance

- **« Parle-moi de toi »** (`ia/Entretien`, `ui/connaissance`) : six questions au plus, à la voix, dans l'accueil ou depuis Réglages › Intelligence. Rien n'est retenu avant que l'utilisateur ait relu la liste. Corriger un prénom dans la liste l'apprend aussi.
- **Petit à petit** (`ia/Curiosite`) : au plus une petite question par jour, et seulement quand il discute (« salut ça va », « je suis crevé ») : `Personnalite.bavarde`. Jamais après une question pratique. Se coupe dans les réglages.

## Couper la parole

Réglages › Intelligence › Rythme : **Ma voix** (par défaut), **Son nom**, ou **Toucher** (toucher la carte marche toujours).

- `core/interruption/EcouteInterruption` ouvre le micro pendant que Talos parle (`VOICE_COMMUNICATION` + annulation d'écho). Rien n'est enregistré.
- **Entendre par-dessus lui** (`DetecteurEcho`, 01/01/2027) : on sait ce que le haut-parleur joue (`SonJoue`), donc on prédit l'écho bande par bande. Une voix s'entend dans les bandes où Talos ne dit rien, même moins fort que lui. Avant, on comparait seulement les volumes.
- **Se taire d'abord, juger ensuite** (`JugeCoupure`) : au bout de 100 ms de parole, sa voix se met en pause (`VoixNaturelle.pauser`). Le micro n'entend plus que la pièce : il reconnaît la voix de l'utilisateur, ou juge au volume pour un mot aussi court que « stop ». Si ce n'était pas pour lui, il reprend au même mot.
- **Après la coupure** (`Coupure`, `AssistantPipeline.apresCoupure`) : « stop » ou « merci » ferme, « attends » le fait patienter, « continue » ou « ok » lui fait reprendre ce qui n'avait pas été entendu, sans IA. Trois secondes sans un mot, ou la voix de quelqu'un d'autre : fausse alerte, il reprend aussi, un peu plus dur à couper, et au bout de trois seul un toucher l'arrête. Le reste part à l'IA, avec ce que l'utilisateur n'a pas entendu. Coupé avant d'avoir fini d'écrire, l'IA termine sa réponse et la carte garde le début.
- **Mesuré** en simulation (six voix de synthèse françaises, voix apprise, écho saturé et mal annulé, 36 essais par case), avant → après :

  | Ta voix face à l'écho de Talos | « Stop » | Quelques mots | Une phrase |
  |---|---|---|---|
  | 20 dB plus forte | 50 → 86 % | 89 → 100 % | 100 → 100 % |
  | 10 dB plus forte | 19 → 78 % | 39 → 100 % | 31 → 100 % |
  | 5 dB plus forte | 3 → 61 % | 6 → 94 % | 3 → 97 % |
  | Aussi forte | 0 → 31 % | 3 → 83 % | 0 → 89 % |

  Il se tait en 0,1 s au lieu de 0,7 à 1,3 (0,2 à 0,3 quand l'écho est aussi fort). Quelqu'un d'autre : aucune coupure, avant comme après. Talos seul : au plus une courte pause toutes les cinq minutes. Repères de ressemblance recalés sur 18 vrais lecteurs (`ConfianceCoupure`). Pas mesuré sur un vrai téléphone.
- La synthèse d'Android ne dit pas ce qu'elle joue : avec elle, l'ancien `DetecteurInterruption` reste, et il faut parler nettement plus fort.
- Pas de coupure à la voix quand Talos vient de lancer de la musique ou une appli : leurs voix le couperaient.
- **Ce qui se voit ne se dit pas** (demande de Nico, 28/12, après « remets ma musique » suivi d'une phrase qui baissait la musique). `ActionType.seVoit` liste ces actions : musique, volume, applis, réglages, appel accepté… Réussies, la réponse s'affiche sur la carte, sans la voix, et le micro ne se rouvre pas. Vaut pour le moteur, l'IA (`ResultatIa.muet`), les habitudes et les réflexes sans phrase choisie. Se disent toujours : un échec, une question, une réponse demandée dans la même phrase (`Personnalite.attendUneReponse`), et ce qui se vérifie mal d'un coup d'œil (minuteur, réveil, message envoyé). Une proposition de Talos se fait aussi en silence quand de la musique joue.

## Mot d'activation

- **Règle de réveil** (`core/wake/DecisionReveil`) : une confiance d'au moins 85 % (réglable), tenue sur deux trames, puis 2 s de garde. La voix apprise n'entre plus dans la confiance (29/12) : elle écarte seulement ce qui ne lui ressemble pas du tout. Mêlée au score, elle refusait un appel sur deux dans la musique. Avant le 22/12, elle *baissait* le seuil, d'où des réveils pour rien. Avec les modèles du 01/01/2027, la confiance revient une fois à 85 % (`Prefs.recalerConfiance`).
- **Musique sur le haut-parleur** (`AntiEcho`) : tant que le téléphone joue sur son haut-parleur, Talos demande à Android de retirer ce son du micro. Éteint le reste du temps. Si le micro devient muet, il y renonce. Réglage « M'entendre par-dessus ». Pas encore vérifié sur un vrai téléphone.
- **Tampon du micro** : 2 s au lieu de 0,3, pour ne rien perdre quand le téléphone est occupé.
- **Deux modèles du mot** (01/01/2027), entraînés séparément, entre autres sur 48 h de vraies conversations : Talos se fie à la moyenne des deux. Avant, il croyait le plus sûr des deux et n'avait jamais entendu de gens discuter : 13 réveils pour rien par heure de conversation dans une pièce, 0,9 maintenant ; avec la voix apprise, 5,2 → 0,03. Aussi bon pour entendre son nom. Mesures dans `outils/talos/LISEZMOI.md`.
- **Derniers appels entendus** (`JournalReveils`) : les 6 derniers réveils et refus avec leur confiance ; toucher un réveil inutile remonte l'exigence juste au-dessus.
- **Répété** (`DecisionReveil`, « Talos » seulement) : deux appels faibles (la moitié de la confiance demandée) à moins de 5 s l'un de l'autre le réveillent, s'ils ressemblent un peu à la voix apprise et si le son est vraiment retombé entre les deux.
- **Modèle du 24/12** (`outils/talos/LISEZMOI.md`), entraîné avec de vrais bruits, de la musique et des voix derrière. Réglage par défaut, voix de synthèse jamais entraînées, ancien → nouveau, du premier coup : calme 95 → 94 %, bruit 61 à 71 → 83 à 86 %, musique 38 à 51 → 74 à 84 %, voix derrière 49 à 68 → 51 à 70 %. En deux appels : 96 % dans le bruit, 74 à 87 % avec des voix derrière. Faux réveils par heure de français lu : 0,7 → 0,2. Pas mesuré sur un vrai téléphone.
- **Après une mise à jour ou un redémarrage** : Android arrête l'écoute et n'autorise le micro que depuis une fenêtre visible. `TalosBootReceiver` ouvre `TalosStartActivity` (invisible) si Talos peut s'afficher par-dessus les autres applis ; sinon, ou si ça n'a pas suffi en 6 s, une notification. Toute fenêtre de Talos relance aussi l'écoute (`TalosService.reparer`), carte du bouton power comprise.
- **Micro ouvert mais muet** : un service relancé sans fenêtre ne reçoit que des zéros. Au bout de 5 s, le micro est rouvert ; s'il reste muet, l'état l'affiche et Talos se relance par sa fenêtre invisible (une fois par quart d'heure au plus), puis réessaie chaque minute.
- **« Talos ? » tout seul** pendant qu'il écoute : il réécoute aussitôt, sans passer par l'IA.
- **« S'aider de ma voix »** (`ApprentissageVoix`, `SignatureVoix`) : 11 phrases lues, et une petite régression logistique apprise sur le téléphone. Aucun enregistrement gardé. Elle écarte presque tous les faux réveils, mais **ne distingue pas les personnes** : simulé, le « Talos » de quelqu'un d'autre passe 9 fois sur 10.
- **Jamais sourd** (`GardeMicro`, `TalosService.veiller`) : si la détection s'arrête ou reste en pause sans session en cours, elle est relancée. Le micro prêté se rend avec un ticket (`MicArbiter`) : seul le dernier emprunteur peut le rendre.
- **Plantages** (`core/session/Plantages`) : un arrêt brutal est noté dans l'historique au lancement suivant (Android 11+).
- Entraînement et mesures : `outils/talos/LISEZMOI.md`.

## Qui parle

Demande de Nico : quand Talos reconnaît sa voix, il sait que c'est lui ; sinon il répond quand même, sans rien de personnel.

- **Sur la phrase, pas sur le mot** (`core/voix/QuiParle`) : CAM++ (512 nombres), appris sur les phrases longues de la séance. Mesuré sur 36 vrais lecteurs français, avec 7 phrases d'apprentissage : à 2 s de parole, la bonne personne est reconnue 98 % du temps, une autre est prise pour elle 1,5 % du temps.
- **Trois réponses** : `TOI` (tout comme avant), `AUTRE` (conversation neuve, sans prénom, ni souvenirs, ni mémorisation), `INCERTAIN` (la conversation en cours continue).
- **Les raccourcis et le moteur interne** marchent pour tout le monde ; un appel ou un message attend toujours un « oui ».
- **Le son** (`core/voix/MicroPartage`) : Talos tient le micro et passe le son au moteur vocal (`EXTRA_AUDIO_SOURCE`, Android 13+). Tous les moteurs ne l'acceptent pas : la séance se termine par un test, en lui repassant une phrase enregistrée. S'il échoue, l'écoute reste comme avant et la reconnaissance est coupée.
- **Jamais sourd** : si le moteur ne rend rien en direct alors qu'on a parlé, Talos lui repasse la phrase entière. Deux fois de suite, une phrase claire incomprise ou un plantage en pleine écoute : il lui rend le micro pour de bon et l'écrit dans « Ta voix » (`EcoutePartageeTest`).
- **Phrase dite par-dessus Talos** : avec le son partagé, son début est renvoyé au moteur vocal au lieu d'être perdu.
- **Avec ses propres oreilles**, Talos tient toujours le micro : sa voix apprise suffit, sans ce partage ni son test.
- Ça personnalise, **ça ne protège pas** : un enregistrement ou une voix proche peut tromper le modèle.

## Écrans

- **Accueil de l'IA** (`ui/ia/AccueilIaScreen`), façon Clock. Il s'affiche une fois après la mise à jour, et se rejoue depuis Réglages › Pour les curieux (seul ce qu'on y change est changé). Étapes : bienvenue, toi, ta voix, cerveau, Gemini, IA du téléphone, capacités, propositions, applis NC.OS (si installées), personnalité et voix, récapitulatif avec « Essayer maintenant ».
- **Réglages › Intelligence** (`ui/ia/ReglagesIaScreen`) : les mêmes sections (`SectionsIa.kt`), plus la mémoire et « Nouvelle conversation ».
- **Carte d'écoute** : nouveaux états `Thinking(brain)`, `Running(type)`, `Answered` (réponse et actions) et `Confirming` (Oui / Non).

## Fichiers et confidentialité

- **Statistiques de Microsoft retirées** : depuis la 1.32, ONNX Runtime ajoute au manifeste un `TelemetryInitializer` (envoi de statistiques, 36 Mo chargés à chaque ouverture sur le fil d'affichage). `AndroidManifest.xml` le retire, `BibliothequesTest` vérifie qu'aucune bibliothèque n'en remet un.
- La clé Gemini est dans `talos_ia.xml`, un fichier exclu de la sauvegarde Google. La mémoire est dans `talos_memoire.xml`.
- En gratuit, Google peut utiliser les échanges faits avec Gemini : l'accueil le dit. Avec « M'écouter avec Google », il reçoit aussi le son de ses phrases et jusqu'à 200 noms et mots : la question et les réglages le disent.
- L'oreille du téléphone n'envoie rien. Ses pannes sont comptées dans `talos_oreille.xml` : deux plantages au chargement, et elle est mise de côté jusqu'à « Réessayer ».

## Voix naturelle

- **Supertonic 3** (Supertone, licence OpenRAIL-M) tourne sur le téléphone avec ONNX Runtime, déjà présent dans l'app. Environ 400 Mo à télécharger une fois, en Wi-Fi par défaut. Le téléchargement démarre tout seul à l'ouverture de l'accueil. La version des fichiers est figée.
- **10 voix** (M1 à M5, F1 à F5) ; M5 est la voix par défaut, choisie par Nico. La voix d'Android sert de secours tant que la voix naturelle n'est pas prête, ou en cas d'erreur.
- **Lecture** : le texte est découpé en phrases. La première se joue pendant que les suivantes se calculent (8 étapes, 44,1 kHz). Le modèle se charge dès que l'écoute commence, et il est libéré après 10 minutes sans parler.
- **Prononciation**, en deux temps : `TexteOral` écrit tout en toutes lettres (« 20 % », dates, « 10-20 », unités, y compris derrière les espaces insécables de l'IA), puis `Diction` triche sur l'orthographe des mots que Supertonic écorche. Mesuré le 31/12 : « soixante » se disait « soiksante », « vingt » « vang », « fille » « file », « les gens parlent » « parlan ». **Ajouter un mot** : une ligne dans `Diction.FRANCAIS` ou `Diction.ETRANGERS`, choisie avec `outils/voix/diction.py`.
- **Rythme** (`Rythme`, `VoixNaturelle.souffle`) : les phrases qui attendent se disent d'un même souffle, les silences laissés par le modèle sont coupés et la ponctuation décide de la pause.
- L'accueil ne parle plus avec la voix robotique : Talos ne se présente que si sa voix naturelle est déjà là.

## Sans Shizuku

Demande de Nico : l'appli doit marcher chez quelqu'un qui n'y connaît rien (« ma mère »).

- **Wi-Fi, Bluetooth, mode avion, économiseur** (`a11y/Interrupteurs`) : Android interdit à une appli de les changer. Avec le « Pilotage de l'écran » (facultatif), Talos ouvre l'écran, touche l'interrupteur, vérifie le vrai état et revient. Écran vide ou sans l'interrupteur : il essaie le petit panneau (Wi-Fi) ou le volet rapide (mode avion, économiseur). Sinon, il ouvre l'écran et l'utilisateur touche.
- **Autres réglages à deux positions** (`action/impl/ReglageActions`, action `TOGGLE_SETTING`) : économie d'énergie, mode sombre, localisation, données mobiles, NFC, partage de connexion, éclairage nocturne. Même méthode ; en ajouter un = une ligne dans `Reglage` et une dans `Interrupteurs.Cible`, puis ses mots dans `MoteurInterne.REGLAGES`. Pendant la charge, Android grise l'économie d'énergie : Talos le dit tout de suite.
- Sans le pilotage, il ouvre l'écran et dit une fois comment l'autoriser. Une phrase apprise du temps où l'IA ne savait qu'ouvrir les réglages est ignorée (`MoteurInterne.apprise`).
- **Applis récentes** : `essai.yml`, partie `recents`, vérifie qu'elles s'ouvrent encore après chaque chose que fait Talos (bouton et geste, Android 15 ou 17).
- **Bluetooth** : la fenêtre d'Android « Autoriser », que Talos accepte s'il a le pilotage ; sinon Préférences de connexion › Bluetooth, car Nothing n'a pas d'interrupteur sur le premier écran.
- **Tout autoriser** (`ui/settings/SectionAutorisations`) : les écrans d'Android s'enchaînent, dans l'accueil et dans les réglages.
- Shizuku reste possible, rangé dans « Pour les curieux ».
- Limites : rien ne change téléphone verrouillé, et une appli installée hors du Play Store peut devoir passer par « Autoriser les paramètres restreints ».

## Se taire, et se laisser couper

- **Fermé = muet** : quitter la carte ou l'appli (accueil, récents, verrouillage, balayage) coupe la voix et le micro (`AssistantSession.quitter`). Seule exception : Talos vient lui-même d'ouvrir une appli, il a six secondes pour finir sa confirmation. La carte ne se referme jamais pendant qu'il parle.
- **Écran verrouillé** : le bouton power (assistant par défaut) n'affiche pas la carte par-dessus le verrou, sinon n'importe qui pourrait appeler ou écrire. À décider avec Nico.
- **Musique** (`tts/FocusVoix`) : elle baisse pendant que Talos parle, puis remonte. Pendant qu'il écoute, elle se met en pause.
- **Coupure à la voix** (`core/interruption`) : une voix dépasse l'écho de Talos → il baisse le son, écoute 0,6 à 1,6 s, compare à la voix apprise et ne se tait qu'au-dessus du taux choisi (70 % par défaut). Sinon il remonte le son. Après deux fausses alertes, il vérifie sans baisser.
- **Voix non apprise** : il ne juge que le volume, c'est bien moins fiable dehors.
- Repères mesurés sur dix voix de synthèse avec un reste d'écho ; jamais sur un vrai téléphone. Les dernières mesures s'affichent dans les réglages, un toucher ajuste le taux.
- Limite : sans « Écoute précise », le début de ce qu'on dit pour le couper n'est pas repris.

## Savoir et montrer (`ia/savoir`, `ui/reponse`)

But de Nico : remplacer Gemini, pas seulement lancer des applis.

- **Recherche** (`Recherche`) : une demande à part à Gemini avec `google_search`. L'actualité y va directement (voir « Vite, puis il se corrige »). Sur une clé gratuite, il ne reste que 2.5 Flash-Lite, et pour ceux qui s'en servaient déjà : Google a coupé 2.5 Flash le 1er décembre 2026, et les suivants demandent une clé payante. Une réponse sans source est refusée. Sinon, Wikipédia, avec les mots du sujet et non la phrase entière ; une page dont le titre n'en parle pas est écartée (elle rendait « Mask Singer » pour un Burger King), et on ne lui demande ni horaires, ni prix, ni nouvelles du jour.
- **Autour de toi** (`LieuxProches`, outil `lieux_proches`) : enseignes et services les plus proches, avec distance, adresse, téléphone et horaires. Données d'OpenStreetMap par l'API Overpass, sans clé, deux serveurs. `Horaires` ne lit que les formes sûres. Les pastilles ouvrent l'itinéraire.
- **Ouvert, vraiment ?** (`GoogleMaps`, 01/01/2027, après un Intermarché donné ouvert un jour férié) : les trois premiers magasins trouvés sont vérifiés sur Google Maps, par l'outil `googleMaps` de Gemini 2.5 Flash-Lite, le seul gratuit (500 par jour). Ne compte que s'il a vraiment lu une fiche. Sans lui, un jour férié dont la fiche ne dit rien, l'IA ne voit plus les horaires habituels (prévenue, elle répondait « oui » quand même) : « sans doute fermé » pour un magasin le 1er janvier, le 1er mai et à Noël, « je ne sais pas » sinon, avec la fiche Google Maps à toucher. Pas vérifié avec une vraie clé.
- **Position** (`core/position`) : demandée par la fenêtre d'Android à la première recherche, lue seulement à ce moment-là, jamais gardée. OpenStreetMap la reçoit arrondie à 100 m, Open-Meteo à 1 km ; Gemini ne reçoit pas sa position, mais la commune, et le nom, l'adresse et la place des magasins trouvés. Le service d'écoute a le type « position » quand elle est autorisée, sinon Android la cache appli fermée.
- **Photos** (`ChercheurImages`) : l'article Wikipédia, puis Wikimedia Commons, avec auteur et licence. Sans clé.
- **Schémas** (`Dessinateur`) : le modèle « Malin » écrit un SVG pendant que Talos parle. Nettoyé, puis affiché dans une page sans code ni réseau.
- **Météo** : la carte vient de Brume (`carte` dans sa réponse) ; sans Brume, d'Open-Meteo, en donnant la ville.
- **Cartes** (`Cartes`) : à part de l'état de la conversation. Elles restent quand le micro se rouvre, et 25 s à la fin.
- **Texte** : l'IA met les mots importants entre `**` et utilise puces ou étapes ; l'écran les affiche, la voix ne les lit pas.
- Piste suivante, si les schémas de Gemini déçoivent : une clé Claude (payante) dans `Dessinateur`.

## Écouteurs

- Par défaut, Android donne le micro du téléphone, même écouteurs branchés : en poche, Talos n'entend rien.
- **Geste « Assistant vocal »** des écouteurs : ouvre `AssistActivity`, qui prend leur micro (`core/voix/MicroEcouteurs`) le temps d'écouter, puis le rend pour répondre en bonne qualité. Talos doit être l'assistant par défaut.
- **Dire son nom aux écouteurs** (`Prefs.wakeEcouteurs`, éteint par défaut) : leur micro en continu quand rien ne se joue. C'est le mode appel : batterie et qualité du son en pâtissent.
- **Micro perdu** : branchement, erreur ou quinze secondes de zéros → le micro est rouvert, avec des essais de plus en plus espacés.

## Identité

Depuis le 22/12/2026, l'appli s'appelle **Talos** et son `applicationId` est `com.nico.talos` (avant : `com.nico.assistant`, choix de Nico, réinstallation assumée). Le `namespace` du code, la clé de signature, le nom de l'APK et la release `latest-debug` ne changent pas : ils servent aux mises à jour et au lien de partage. Côté NC.OS, `ContratTalos.PAQUET_TALOS` doit suivre.

## Lancer sa musique (`musique/`)

- La touche « lecture » ne suffit pas : une appli fermée (Deezer) l'ignore. `LanceurMusique` essaie du plus discret au plus insistant : parler à l'appli (`MediaBrowser`), l'ouvrir avec un ordre de lecture, lui adresser la touche, puis toucher le bouton à l'écran si le pilotage est autorisé.
- **« Remets ma musique » n'est pas « mets de la musique »** (retour de Nico, 31/12). La première (`COMMAND_RESUME`) reprend le morceau d'avant : touche « lecture », quatre secondes pour laisser l'appli se réveiller, touche adressée à elle, puis l'appli ouverte sans ordre et son mini-lecteur. Jamais Flow ni une recherche vide : elles lançaient des titres au hasard dès que Deezer tardait plus de deux secondes. La seconde (`COMMAND_PLAY`) peut finir par Flow.
- Une seule preuve de réussite : de la musique sort, deux fois de suite (`TelephoneAndroid.joue`, qui ignore la voix de Talos).
- L'ordre de lecture : un lien propre à l'appli si elle le reconnaît (Deezer : `deezer://www.deezer.com/flow?autoplay=true`), sinon une recherche vide (`MEDIA_PLAY_FROM_SEARCH`), sinon son écran d'accueil.
- `AppliMusique` : celle choisie dans Réglages, ou la seule installée ; sinon la carte demande « Avec quelle appli ? » et retient.
- Le lien Deezer vient de forums d'utilisateurs, pas d'une doc officielle : à vérifier sur un vrai téléphone.

## Créer un réflexe en une phrase (`core/creation/`)

« Réflexe » est le mot montré et dit depuis le 24/12/2026 (choix de Nico). Dans le code et ce document, c'est toujours un raccourci (`Automation`).

- « Quand je dis bonne nuit, coupe le son et mets un réveil à 7 h » : `Compositeur` découpe et traduit sur le téléphone, avec le moteur interne. Où finit la phrase à dire, dans cet ordre : des **guillemets** (`Phrase.citation`), « tu » ou « alors », le premier verbe à partir duquel tout est compris, la première virgule. Une phrase à dire ne contient donc jamais un bout de la demande.
- Dès qu'il y a un choix, une condition, une question ou une longue explication (`Compositeur.estSimple`), tout part à l'IA **en réflexion poussée** (`Cerveau.approfondi` : modèles Flash d'abord, `thinkingLevel: high`, 60 s au plus, un second modèle appelé en renfort après 18 s de silence). Corriger un raccourci existant passe toujours par elle.
- Une demande sans piège que le téléphone n'a pas comprise passe d'abord par le modèle rapide (15 s au plus), contrôlé comme à la voix. Et si la réflexion poussée ne répond pas, le modèle rapide prend le relais (`Phase.SECOURS`) : Talos ne rend la main sans rien que si aucun modèle ne répond.
- `CompositeurIa` rend du JSON, vérifié étape par étape ; le reste est jeté. Commandes système et intents bruts exclus : l'IA ne voit pas leur contenu, elle peut seulement les garder.
- Pendant la réflexion, l'écran montre des étapes tirées de la demande (`Avancement` : ses heures, sa question, la météo…). Leur rythme est minuté tant que le cerveau réfléchit en silence ; « J'écris ton raccourci » et « Je vérifie » attendent les vrais signaux (`Phase`).
- S'il manque une information, elle pose UNE question au lieu d'inventer.
- **Talos redit ce qu'il a compris** (`core/recette/Recit.kt`), d'après les vraies actions et jamais d'après le texte de l'IA. L'utilisateur valide, ou corrige en parlant.
- À la voix aussi : « Talos, quand je te dis bonne nuit, coupe le son » (`Compositeur.explique`, puis `AssistantPipeline.batir`). Le micro attend plus longtemps pendant une explication (`FinDeParole`).
- **À la voix, il doit être rapide** : `Cerveau.vif` d'abord (modèle le plus rapide, réflexion légère, 9 s au plus). Son plan est contrôlé (`CompositeurIa.sansOubli` : rien d'incompris, chaque heure citée s'y retrouve) ; sinon seulement, réflexion poussée.
- « On peut créer un réflexe ? » (`Compositeur.annonce`) : réponse immédiate, sans IA, puis il écoute l'explication avec 2 s de patience.
- Sans IA, une demande compliquée est refusée franchement : pas de faux raccourci.
- « Quand je branche mon casque… » n'est pas un raccourci vocal : renvoyé vers Propositions.

### Connecter un appareil Bluetooth (`CONNECT_BLUETOOTH`, `core/appareils/`)

- « Connecte mes écouteurs », « connecte-toi à l'enceinte JBL » : par son nom, ou par ce qu'il est (écouteurs, enceinte, voiture). Plusieurs possibles : Talos les cite et demande le nom.
- Android n'a pas de commande pour ça. Talos allume le Bluetooth, attend 7 s que l'appareil revienne seul (le cas courant), puis le touche dans la liste d'Android (`Interrupteurs.connecter`, avec le pilotage de l'écran). Sans ce pilotage, ou écran verrouillé, il ouvre la liste et dit quoi toucher.
- La vraie connexion se lit auprès d'Android (`AppareilsBluetooth.estConnecte`), jamais supposée. À vérifier sur un vrai téléphone : le téléphone simulé n'a pas d'appareil associé.

### Un raccourci qui parle (`core/recette/`)

- `ASK` : une question et ses réponses, chacune avec ses actions, imbriquables. `Reponses` reconnaît la réponse sur le téléphone, sans Internet (« chez papa » vaut « chez mon père »). Pas compris : il redemande une fois, puis ne fait rien.
- `AI_TASK` : une consigne en français, suivie par l'IA au lancement, avec ses outils (météo, recherche, calcul). C'est la sortie pour tout ce que les actions fixes ne savent pas faire.
- `Deroule` les traduit pour la conversation. L'executor seul les refuse : il ne sait ni écouter ni réfléchir. « Tester maintenant » ouvre donc la carte de Talos (`AssistantSession.essayer`).
- Appels et messages demandent leur « oui » au moment de partir.

## Premier lancement (`ui/accueil/`, `ui/ia/AccueilIaScreen.kt`)

- Trois temps : six tableaux animés (`Tableau`), l'indispensable (accord, comment l'appeler, prénom, intelligence), puis « Régler le reste » pour qui veut.
- « Passer » saute les tableaux, puis les réglages. Android ne demande rien avant la fin des tableaux.
- Chaque scène est une fonction du temps (`Temps`) : à la milliseconde donnée, l'image est toujours la même. `LocalInstantFige` montre un instant précis dans les captures (`CapturesEcrans.film1` à `film6`, images dans `app/build/captures/film/`).
- Animations coupées dans Android : chaque tableau montre son instant de `repos`, immobile.
- Les phrases montrées en exemple (`DEMOS`) sont testées : le moteur interne doit les comprendre.

## Partager (`ui/settings/Partage.kt`)

- **Envoyer l'appli** : une copie du fichier installé, donnée par `FileProvider` (dossier `cache/partage` seulement). Ni GitHub ni Internet.
- **Envoyer le lien** : `releases/latest/download/Talos.apk`. Chaque build publie sa release `v<numéro>`, en brouillon puis d'un coup, donc le lien n'est jamais mort. Celui d'avant (`latest-debug`) l'était pendant chaque mise à jour, le temps de remplacer le fichier ; cette release ne sert plus qu'à la mise à jour intégrée.
- La CI télécharge le lien sans compte après chaque publication, et échoue s'il ne donne pas la bonne version.

## Signature et publication

- L'APK publié est la version `release` (non débogable), re-signée par `outils/cle/signer.sh` avec la clé du secret GitHub `TALOS_CLE`. `debug.keystore` est public : il ne sert qu'aux essais et à prouver le passage à la nouvelle clé (`outils/cle/lignee`).
- Un APK signé avec l'ancienne clé est refusé par-dessus la nouvelle. Android 9 au minimum : avant, Android ne connaît pas les lignées.
- La lignée garde à l'ancienne clé le droit « permission » : sans lui, Android refuse la mise à jour (la permission interne d'AndroidX change de propriétaire).
- NC.OS reconnaît Talos par `hasSigningCertificate`, qui accepte les anciennes clés d'une lignée : rien à y changer.
- Sans `TALOS_CLE`, rien ne se publie. Clé perdue : plus aucune mise à jour possible. Nico en a une copie.
- « Talos.apk » est le nom pour les gens ; « nicoassistant-debug.apk » est le même fichier, gardé pour les versions installées avant le build 120.
- Essais : « Essai sur téléphone simulé », parties `cle`, `cle9`, `cle13` et `film` (premier lancement filmé).
