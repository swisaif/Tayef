# Tayef (Android TV)

Lecteur Xtream Codes pour Android TV, pensé pour la télécommande et un écran de 50 pouces vu du canapé.
Kotlin, Jetpack Compose for TV, Media3 ExoPlayer, MVVM.

## Lancer le projet

1. Ouvre le dossier dans Android Studio (Ladybug ou plus récent, JDK 17).
2. Sur la TV : Paramètres > Préférences de l’appareil > À propos > clique 7 fois sur « Build » pour activer les options développeur, puis active le débogage USB / réseau.
3. Depuis ton PC : `adb connect <IP_DE_LA_TV>:5555`, puis Run dans Android Studio.
4. Pour un APK à installer : `./gradlew assembleRelease` puis `adb install app/build/outputs/apk/release/app-release.apk` (signé avec la clé debug, donc installable directement).

Au premier lancement, saisis l’adresse du serveur, le nom d’utilisateur et le mot de passe. Ils restent enregistrés sur la TV ; « Compte > Se déconnecter » supprime la source après confirmation (identifiants, catalogue en cache, progression, favoris et contexte de session).

## Ce que fait l’app

| Section | Contenu |
|---|---|
| TV en direct | Catégories (tunisiennes, beIN Sports, événements, autres), chaînes avec logo et numéro, aperçu du programme (en cours, progression, suivant) |
| Films | Catégories et grille d’affiches (ajouts récents d’abord, coche ou barre de visionnage, regroupement local « Reprendre ») ; fiche avec résumé, réalisation, casting, reprise |
| Séries | Même grille ; fiche avec saisons en onglets, liste d’épisodes avec visionnage par épisode et « Reprendre S2 É5 » |
| Recherche | Chaînes, films et séries en même temps, sans tenir compte des accents |
| Favoris | Appui long sur OK n’importe où pour ajouter ou retirer |
| Compte | Statut, date d’expiration, connexions, actualisation, « Tout recharger », vider le cache, seuil « regardé », « Son au démarrage », effacer la progression, quitter, supprimer la source |

Détails d’ergonomie : la catégorie survolée s’ouvre seule, le focus revient sur l’élément ouvert quand on fait Retour, chaque section garde sa position.

## Introduction de démarrage

Une introduction animée d’environ 2 s (logo Tayef, reflet lumineux découpé dans la forme du logo, nom, « Votre écran, votre univers. », « Créé par Saif Souilmi ») accompagnée du son `tayef_startup_v2` (`app/src/main/res/raw/`).

- **Affichée** : à un nouveau démarrage sans état restaurable (premier lancement, après « Quitter », état de 2 h ou plus) et au rechargement complet explicite (Compte › « Tout recharger »).
- **Jamais affichée** : retour depuis Home, restauration après destruction du processus, actualisation automatique, navigation, « Réessayer » ordinaire.
- OK ou Retour passent l’introduction (après 0,5 s). Home l’interrompt : le son s’arrête aussitôt et elle n’est pas rejouée.
- Le son respecte le volume du système et le focus audio, ne coupe ni ne couvre une autre lecture, et se coupe dans Compte › « Son au démarrage ». Animations système désactivées : image fixe.
- Android 12 et plus affichent leur propre écran de démarrage, impossible à supprimer : il est réduit à un aplat bleu nuit de la même couleur. Détails : `ARCHITECTURE_DECISIONS.md` (ADR-13-11).

## Télécommande dans le lecteur

Le lecteur est minimaliste : l'image seule par défaut. Une barre à quatre contrôles (retour, lecture/pause, avance, audio et sous-titres) apparaît à la demande et se masque après 5 s d'inactivité ; toute touche la réaffiche.

| Touche | Direct | Film / épisode |
|---|---|---|
| ▲ ▼ ou CH+ CH− | Chaîne suivante / précédente | Affiche la barre |
| ◀ | Liste rapide des chaînes | Saut arrière (−10 s) |
| ▶ | Affiche la barre | Saut avant (+30 s) |
| OK | Affiche ou masque la barre | Lecture / pause |
| 0–9 | Numéro de chaîne (validé après 2 s ou OK) | — |
| Menu (si la télécommande en a une) | Audio et sous-titres | Audio et sous-titres |
| Retour | Ferme le panneau, puis masque la barre, puis quitte | Pareil, avec enregistrement de la position |

« Audio et sous-titres » liste les pistes réellement annoncées (arabe en tête) et mène à « Autres réglages » : vitesse, format d'image, style des sous-titres, épisodes, favori, informations, minuteur de sommeil. L'épisode suivant démarre automatiquement (carte avec compte à rebours annulable). Si un flux HLS (.m3u8) échoue, le lecteur retente en MPEG-TS (.ts) ; « Essayer l'autre format » reste proposé en cas d'erreur.

La position est enregistrée pendant la lecture, à la pause, à la sortie et en arrière-plan. Un contenu commencé propose « Reprendre à … » ou « Recommencer depuis le début » ; les miniatures affichent une coche (regardé) ou une fine barre (commencé).

## Sortie, reprise de session et actualisation

- **Retour** à la racine ouvre « Quitter Tayef ? » (Annuler par défaut) ; la touche Home n'est jamais interceptée.
- L'application reprend là où elle a été laissée (section, catégorie, défilement, focus, fiche) sans jamais relancer de lecture. Après **2 h ou plus** d'absence, elle repart de l'Accueil.
- À chaque ouverture, le cache s'affiche d'abord puis les catalogues sont actualisés en arrière-plan (métadonnées seulement, une seule requête en vol, anti-rebond de 60 s). Films et séries sont triés par ajouts récents ; les catégories LIVE suivent l'ordre tunisiennes, beIN Sports, événements, autres.
- Détails et seuils : `ARCHITECTURE_DECISIONS.md`.

## Structure

```
data/      AppContainer (DI manuelle), XtreamApi (OkHttp + kotlinx.serialization en flux),
           XtreamRepository (instantanés de catalogue mémoire + disque, EPG, recherche, URLs), SessionStore (DataStore),
           ProgressStore, AppSettings, SnapshotStore, CatalogDiskCache, AndroidStartupSound (son de démarrage)
domain/    règles pures testables en JVM : progress (WatchedPolicy, ProgressTracker, reprise), player (barre, pistes,
           erreurs), session (instantané, SessionPolicy, sortie), catalog (tri récent, ordre LIVE, normalisation),
           refresh (CatalogSync, RefreshPolicy), splash (SplashPolicy, SplashTimeline, StartupCoordinator, FullReload)
ui/
  navigation/  routes typées (Navigation Compose 2.8), fenêtre de sortie
  splash/      introduction animée, hôte de démarrage (rechargement complet, erreur, Réessayer)
  home/        menu latéral et sections (à remplacer par l'accueil à trois tuiles, phase 6)
  live/ catalog/ detail/ search/ favorites/ account/   écran + ViewModel
  player/      ExoPlayer, barre, panneaux, pistes
  common/      composants TV réutilisables (cartes, listes, champ texte, fenêtres, indicateurs de visionnage)
  theme/       couleurs et marges de sécurité TV
```

## Vérifier

```
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
.\gradlew.bat lintDebug
```

Si Gradle échoue en `PKIX path building failed` (certificat d'entreprise), lancer avec `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` (voir `ARCHITECTURE_DECISIONS.md`, ADR-13-09). État et preuves : `IMPLEMENTATION_STATUS.md`, `TEST_REPORT.md`.

## Pistes pour la suite

- Accueil à trois tuiles, catégories et sous-catégories en cartes (suppression du menu latéral), clavier TV intégré, bascule FR | العربية (phases 3 à 8).
- Guide TV complet via `xmltv.php` au lieu de `get_short_epg`.
- Room à la place du cache JSON et de DataStore pour la progression si le volume le justifie.
- Hilt et découpage multi-module si le projet grossit.
- Contrôle parental par code PIN sur certaines catégories.
