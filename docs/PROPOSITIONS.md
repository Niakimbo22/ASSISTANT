# Propositions : Talos propose tout seul

Demande de Nico (21/12/2026) : « je mets le mode avion, il me propose de couper le son ».

## Parcours

1. `Guetteur` remarque la situation : mode avion, casque, batterie sous le seuil, chargeur le soir. Il vit dans l'écoute permanente **ou** dans le service d'accessibilité, sans notification de plus. Sans l'un des deux, Android ne prévient pas Talos : l'écran Propositions le dit.
2. `Propositions` attend que ça se stabilise, retire ce qui est déjà fait, et décide.
3. La carte (`ui/propositions/`) flotte en haut, sans bloquer l'appli. Touchée, elle s'agrandit : gestes à cocher, heure et jours du réveil, niveaux.
4. `Effets` applique par les mêmes actions que les raccourcis, et garde l'état d'avant.
5. Situation terminée : « Je remets le son ? ». Ce que Nico a retouché entre-temps n'est pas défait.

## Musique

Voir « Lancer sa musique » dans `TALOS_IA.md`. Sans appli connue, « Oui » ouvre la carte `ChoixAppli`.

## Règles

- **Verrouillé, en appel, ou sans autorisation d'affichage** : notification avec Oui et Non ; la carte s'ouvre au déverrouillage (5 min, 1 h pour un retour).
- **Pas deux fois de suite** : 30 min entre deux propositions identiques. La batterie ne compte qu'au passage du seuil. Rien si un réveil est déjà prévu d'ici demain midi.
- **Tout seul** : trois « oui » d'affilée au même contenu, puis Talos demande. Un « non » remet à zéro. Changer le contenu aussi. Une proposition et son retour s'apprennent séparément.
- **Tout seul, jamais d'écran ouvert** : sans Shizuku, le Bluetooth, le Wi-Fi, le mode avion et l'économiseur ne se font pas tout seuls.
- **Valeurs de départ** : soir de 21 h à 3 h, batterie à 20 %, muet. Tout se règle dans Réglages › Propositions.
- « Il écoute » n'ouvre le micro que si l'écoute permanente tourne ; sinon Talos parle seulement.

## Quoi de neuf

Après une mise à jour, `ui/nouveautes/QuoiDeNeuf.kt` montre une fois la liste `NOUVEAUTES` (emoji, titre, détail), avec 7 s de lecture. À réécrire dans chaque PR visible ; ne pas y toucher pour une mise à jour discrète.

## Tests

`PropositionsTest` (règles, phrases, apprentissage), `ParcoursTest` (mode avion de bout en bout, fenêtre flottante), captures 23 à 30.
