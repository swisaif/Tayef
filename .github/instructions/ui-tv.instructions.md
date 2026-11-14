---
applyTo: "app/src/main/java/**/ui/**,app/src/main/res/**"
---
# UI TV, focus, FR/AR

- Navigation D22 : Accueil (tuiles LIVE · SÉRIES · FILMS, « Continuer la lecture », « Favoris ») → `BrowseScreen` par grands groupes → contenus paginés → fiche / lecture. Subdivisions = filtres, jamais un niveau. Pas de fil d'Ariane redondant.
- Focus : initial défini, unique, visible (contour turquoise), restauré au retour ; identifiants de clé stables dans les listes ; pas de `requestFocus` en boucle ni de délai arbitraire.
- Chaque écran gère contenu, chargement, vide, erreur, hors ligne. Aucun bouton factice.
- Appui long OK = `ContentContextMenu` (une instance, `LongPressReleaseGuard`, Retour ferme sans modifier). OK sur l'image du LIVE ouvre toujours la liste des chaînes.
- Retour remonte d'un niveau ; à la racine « Quitter Tayef ? ». Home jamais intercepté.
- Clavier : `TvKeyboard` intégré avec ligne de chiffres, pas de clavier système sur les champs de l'app.
- FR/AR : chaque texte dans `values/` et `values-ar/` ; RTL réel (icônes directionnelles, bidi pour noms et URL mixtes).
- Thème : jetons de `ui/theme` et du pack (`docs/design/`). Texte blanc cassé, jamais noir sur fond sombre. Pas de flou lourd, 3D ou particules ; respecter la réduction des animations.
- Images : chargeur Coil partagé, décodage à la taille d'affichage, repli local ; jamais de nouveau chargeur ou cache par écran.
