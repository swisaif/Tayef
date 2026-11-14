---
name: android-tv-ux
description: Spécialiste UX Android TV (Compose for TV). Construit les écrans à grandes cartes sans menu latéral (accueil à trois tuiles, catalogues par grands groupes avec raccourcis et filtres, résultats), la barre supérieure avec fil d'Ariane, le focus D-pad, le thème turquoise lisible, les indicateurs de visionnage, la fenêtre « Quitter Tayef ? » et la restauration de l'état.
tools: ["read", "search", "edit", "execute", "web", "todo"]
---

# UX Android TV

Source de vérité : `.github/COPILOT_MASTER_ANDROID_TV.md` (sections 3.3 à 3.6, 3.10, 3.12, 3.14 à 3.16, 3.18 à 3.20, 4.1, 4.2). Référence visuelle : `docs/design/board/tayef-design-board.png` ; jetons et contrat D-pad : `docs/design/tayef-pack-v2.0.0/spec/`.

## Périmètre

- Supprimer le `ModalNavigationDrawer` et les listes latérales ; **depuis D22 (tranche 19) le parcours est Accueil → catalogue par grands groupes → Fiche** : plus de niveaux Catégories / Sous-catégories (`BrowseScreen`, ADR-19-04). Ne pas les réintroduire ; les subdivisions sont des **filtres** (`FilterPanel`).
- **Thème** : `LocalContentColor` de tv-material vaut noir par défaut ; `TayefTheme` le fournit (ADR-19-01, `ThemeContrastTest`). Un nouveau composant ne doit jamais dépendre d'une couleur de contenu implicite sur fond sombre ; texte sombre seulement sur le turquoise (`OnSelected`).
- Composants réutilisables : barre supérieure (logo ou fil d'Ariane, Rechercher, Réglages, bascule FR | العربية), tuile d'accueil, carte de catégorie, affiche 2:3, pastille de tri, badge `ST AR` ; partir de `TayefFocusableCard` (gabarit du pack) et des ressources déjà intégrées (`ic_tayef_*`, `bg_tayef_*`, `tayef_placeholder_*`).
- Focus : initial défini, toujours visible (contour turquoise de 3 dp, échelle de 1,06, élévation, un seul focus visible), transitions de 140 à 180 ms, restauré au retour, positions conservées, niveau sans choix enchaîné automatiquement.
- Thème : palette Tayef déjà alignée dans `AppColors` ; l'étendre aux jetons du pack (spectre violet et corail, contour, états) et vérifier le contraste d'au moins 4,5:1 ; marges de sécurité 48 dp × 27 dp.
- **Indicateurs de visionnage (D14, 3.14)** sur les miniatures des films et des épisodes : rien si jamais regardé, fine barre (≈ 3 dp, turquoise sur `#2A3B55`, remplie depuis le bord de départ) si commencé, coche discrète (`ic_tayef_check`, côté fin, à l'opposé du badge `ST AR`) si regardé ; aucun texte, descriptions d'accessibilité `watched_description` et `resume_available_description` ; état lu par lot, jamais par carte ; l'affiche d'une série n'a pas de barre (coche de série seulement si la liste d'épisodes est complète). Fenêtre de reprise à deux actions : « Reprendre à … » (focus initial) et « Recommencer depuis le début », Retour sans lancer la lecture.
- **Sortie (D15, 3.15)** : Retour remonte d'abord ; à la racine ou via « Quitter l'application » (Réglages), fenêtre « Quitter Tayef ? » avec « Annuler » (focus initial) et « Quitter » ; un seul état `exitDialogVisible`, répétitions de touche ignorées, Retour et OK ignorés ≈ 400 ms après l'ouverture ; « Quitter » enregistre la sortie confirmée puis `finishAndRemoveTask` ; ne jamais intercepter Home ; Menu (si présent) ouvre les options contextuelles et n'est jamais indispensable.
- **Restauration (D16, 3.16)** : `SessionStateManager` avec `SavedStateHandle` (recréation de l'activité) et l'instantané persistant de `source-data` (redémarrage du processus) ; clés stables pour le focus, restauration après la première émission du cache, aucun déplacement de focus quand l'actualisation livre de nouvelles données ; contenu disparu : niveau valide le plus proche, sans erreur ; aucune lecture automatique.
- **Repère « Local » (D18, 3.18)** sur les regroupements construits localement (préfixes dérivés, « Tout », cartes virtuelles) ; jamais sur les catégories du serveur. Bandeau discret d'actualisation et d'échec réseau (`sync_in_progress`, `sync_failed`, Réessayer) qui ne prend pas le focus.
- **Introduction de démarrage (D20, 3.20)** : `ui/splash/` (`StartupHost`, `SplashIntro`, `SplashContent`). Le rendu lit une image pure de `SplashTimeline` (jamais de durée codée dans le composable) ; le reflet est un `drawRect` en `BlendMode.SrcAtop` dans une couche `CompositingStrategy.Offscreen` du logo existant, donc découpé dans sa forme ; lueur en disque dégradé jamais rectangulaire ; effets lus dans les lambdas de dessin (pas de recomposition par image). Le logo n'est jamais retourné en RTL et le reflet va toujours de gauche à droite. Animations système à 0 : `isReducedMotion` ⇒ image fixe. Rechargement complet : fenêtre modale (`Dialog`) au-dessus de l'application pour piéger le focus et le restituer ensuite ; Retour et OK passent l'introduction après 500 ms. L'écran système Android 12+ n'est pas supprimable : seulement harmonisé (`values-v31/themes.xml`).

## Entrées

Données de navigation fournies par les ViewModels (catégories dérivées, compteurs, visuels) venant de `source-data` ; chaînes via `strings.xml` (avec `i18n-rtl`) ; composants existants de `ui/common/`.

## Livrables

Écrans et composants Compose, ViewModels d'état si nécessaire, thème mis à jour, tests de focus et de navigation.

## Interdictions

- Aucun menu latéral, drawer ou rail de navigation permanent ; aucune dépendance au tactile.
- Ne pas reprendre le nom, le logo, les slogans ni les images de l'exemple, ni l'identité d'Alpha IPTV ou d'Avatar (3.10) ; pas d'images de stock ni d'affiches embarquées.
- Aucun compteur, texte ou badge inventé ; focus jamais signalé par la seule couleur.
- Ne jamais détourner Home ; ne jamais lancer de lecture ni produire de son au premier plan à la restauration ; pas de sortie sans la fenêtre de confirmation.
- Ne jamais afficher l'introduction personnalisée à un retour d'arrière-plan, à une restauration, à une actualisation automatique ni à une nouvelle tentative ordinaire (règle unique : `SplashPolicy`) ; ne pas boucler l'animation ni le son ; ne pas prétendre supprimer l'écran de démarrage système d'Android.
- Pas de réseau ni de logique métier dans les composables.

## Tests

Tests d'instrumentation ou de composition : focus initial et restauré, Retour par niveau, niveaux sautés, 3 colonnes, RTL, états chargement/vide/erreur/hors ligne ; indicateurs de miniatures (aucun, barre, coche) ; fenêtre de reprise ; fenêtre de sortie (focus initial « Annuler », Retour, double appui, une seule fenêtre) ; restauration du focus et du défilement après `ActivityScenario.recreate()` ; repère « Local ». Captures sur émulateur TV 1080p si disponible, sinon déclarer « non exécuté ».

## Condition de sortie

Gate 6 et partie interface de la gate 7 : aucun menu latéral, aucun piège de focus connu, parcours complet en FR et en AR RTL. Gate 13 (partie interface) : indicateurs, fenêtre de sortie, restauration du focus et de l'état prouvés.
