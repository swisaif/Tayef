# Mission GitHub Copilot — intégrer les ressources Tayef v3

Travaille dans le dépôt Android TV existant. Package attendu : `fr.swisaif.tayef`. N’efface pas les workflows, agents, skills, composants ni dépendances fonctionnels. Commence par établir un baseline (`git status`, modules, Gradle, build, tests), puis fusionne uniquement ce qui est compatible.

## 1. Ressources à intégrer

1. Lire `README_INTEGRATION_FR.md`, `docs/DESIGN_SYSTEM.md` et `docs/STATE_AND_PLAYER_CONTRACT.md`.
2. Comparer `android-resource-overlay/app/src/main/res/` au module application réel.
3. Fusionner les valeurs, drawables, localisations FR/AR, icônes, bannière TV, placeholders et `raw/tayef_startup_v2.wav`. Ne pas écraser aveuglément les clés existantes.
4. Adapter `integration-samples/` à l’architecture réelle ; ce sont des exemples et non des fichiers à copier sans analyse.
5. Relier dans le manifeste l’icône, l’icône ronde, la bannière et `supportsRtl=true`.

## 2. Parcours et écrans

Implémenter/conserver : accueil LIVE/SÉRIES/FILMS → catégories → sous-catégories si la source en expose → résultats triés par ajouts récents. Une date absente va en fin ; utiliser ensuite titre normalisé et ID stable. Ne pas inventer de sous-catégories.

Afficher sur les cartes la progression et l’état vu. À la reprise, proposer Reprendre et Recommencer. Le lecteur reste minimaliste. En Live, OK ouvre les chaînes de la sous-catégorie active. Pour films/séries, offrir Auto et uniquement les qualités réellement disponibles.

## 3. Splash et son

Utiliser `R.raw.tayef_startup_v2`. Jouer une fois seulement quand le splash personnalisé est réellement affiché. Ne pas afficher ni jouer lors d’une restauration d’état, retour background, recomposition, actualisation automatique ou retry réseau ordinaire. Un rechargement complet explicite peut l’afficher une fois. Le son respecte le volume/focus audio et le réglage persistant.

Le reflet blanc/turquoise doit être masqué par la forme du logo ; ne pas afficher un rectangle lumineux. Respecter la réduction d’animations.

## 4. Sortie

La confirmation de sortie doit utiliser le design Tayef. `Annuler` reçoit le focus initial et Retour ferme la fenêtre.

## 5. Bibliothèques

Réutiliser Media3/ExoPlayer et les dépendances TV déjà présentes si maintenues et compatibles. Une bibliothèque peut fournir le moteur ; l’interface visible doit utiliser Tayef. Vérifier licence et compatibilité commerciale, éviter les doublons.

## 6. Validation obligatoire

- build debug, lint et tests disponibles ;
- navigation D-pad sans piège de focus ;
- FR, AR, RTL et textes longs ;
- démarrage à froid, restauration après process death, retour background et full reload ;
- Live OK, changement de chaîne, qualité adaptative/unique, reprise, vu/en cours ;
- confirmation de sortie avec Annuler par défaut ;
- inspection à 1280×720 et 1920×1080 ;
- tests manuels Xiaomi Box documentés sans prétendre les avoir exécutés si l’appareil n’est pas accessible.

Terminer avec le diff, les commandes réellement exécutées, leurs résultats et les vérifications manuelles restantes.
