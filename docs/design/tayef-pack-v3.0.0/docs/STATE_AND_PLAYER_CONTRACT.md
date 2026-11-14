# Contrat d’état et de lecteur Tayef

## Splash personnalisé

Afficher seulement si `explicitFullReload == true` ou si aucun état restaurable n’existe lors d’un vrai démarrage. Ne jamais l’afficher pour un retour du background, une recomposition, une actualisation automatique ou une restauration après destruction du processus.

## État à persister

- destination et univers (`LIVE`, `SERIES`, `MOVIES`) ;
- catégorie, sous-catégorie et identifiants stables ;
- index/offset de liste et identifiant de l’élément focusé ;
- média sélectionné, saison et épisode ;
- position de lecture, durée connue, état vu/en cours ;
- piste audio, sous-titres et préférence de qualité si encore compatibles ;
- réglage du son de démarrage.

Restauration progressive : si le nœud exact n’existe plus, restaurer le parent valide le plus proche. Ne pas relancer automatiquement une vidéo avec son.

## Live

Pendant la lecture plein écran, `DPAD_CENTER`/OK ouvre la liste des chaînes de la sous-catégorie en cours. Le focus initial pointe la chaîne active. OK sur une autre chaîne commute et ferme le panneau. Retour ferme seulement le panneau. La lecture reste visible derrière.

## Films et séries

OK affiche les contrôles. L’action Qualité expose `Automatique` et uniquement les variantes réellement annoncées par le manifeste/track selector. Un flux unique affiche « Qualité unique ». Le changement conserve position, pause/lecture et pistes compatibles.

## Progression

- en cours : barre turquoise, position > seuil minimal et contenu non terminé ;
- vu : coche lisible et progression >= seuil métier ;
- reprise : proposer Reprendre et Recommencer ; le bouton Reprendre reçoit le focus initial.

## Sortie

Après l’action Exit ou la séquence de retours définie par l’application, afficher la confirmation. `Annuler` reçoit toujours le focus initial ; Retour équivaut à Annuler.
