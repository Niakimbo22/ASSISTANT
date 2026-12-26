# Verre liquide de Talos

Le moteur des apps NC.OS, dosé à 80 % (`DoseVerre` dans `ui/theme/Verre.kt`). Les couleurs
restent celles d'`IosColors` : le verre n'ajoute que de la lumière.

## Lequel prendre

- **Flotte au-dessus d'une liste** (barre du bas, bouton d'en-tête) : `verreFlottant(forme)`.
  `IosScreen` fournit déjà ce qui passe dessous. Ailleurs, sans rien dessous, il devient `verrePose`.
- **Posé sur le fond** (carte, champ, bouton gris) : `verrePose(forme, couleur)`.
- **Coloré** (bouton bleu, dégradé de l'orbe, pictogramme) : `verreTeinte(forme, couleur)`.
- **Liste paresseuse** : `verreRang(premier, dernier)`, une seule grande carte.
- **Feuille, alerte, carte sur une autre appli** : `verreFenetre(forme, floute)`, presque plein sans flou.
- **Réponse de Talos** : `verreReponse(rayon, lueur, ecran)`. Sur une autre appli, entourer l'activité
  de `SurUneAppli(this) { }` : Android floute l'appli dans une fenêtre glissée sous la carte
  (`FlouCarte`). Refusé par le téléphone : carte presque pleine.
- **Photo** : `verreBord(forme)` par-dessus, légende en `verreSurPhoto`.
- **Message éphémère** : `mobile(cle) { }`, le doigt le déplace ou le chasse.

## Règles

- Jamais deux textes l'un sur l'autre : `IosScreen` efface la liste sous la barre du haut.
- Aucune surface plate dans un nouvel écran ; aucune couleur nouvelle non plus.

Relire les réponses sans téléphone : `FONDS=<dossier de PNG> ./gradlew testDebugUnitTest -Pcaptures
--tests '*ApercuReponses*'` (images dans `app/build/captures/reponses`).

## Compatibilité

Android 13+ : flou et bords courbes. Android 12, économie d'énergie, ou lentille refusée : flou
seul. Android 9 à 11 : verre presque plein, sans flou.
