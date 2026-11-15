# Tayef (Android TV)

Lecteur Xtream Codes pour Android TV, pensé pour la télécommande et un écran de 50 pouces vu du canapé.
Kotlin, Jetpack Compose for TV, Media3 ExoPlayer, MVVM.

## Lancer le projet

1. Ouvre le dossier dans Android Studio (Ladybug ou plus récent, JDK 17).
2. Sur la TV : Paramètres > Préférences de l’appareil > À propos > clique 7 fois sur « Build » pour activer les options développeur, puis active le débogage USB / réseau.
3. Depuis ton PC : `adb connect <IP_DE_LA_TV>:5555`, puis Run dans Android Studio.
4. Pour un APK à installer : `./gradlew assembleRelease` puis `adb install app/build/outputs/apk/release/app-release.apk` (signé avec la clé debug, donc installable directement).
   Pour juger la **fluidité** (défilement, démarrage), installer plutôt la version optimisée (R8, non débogable, profil de compilation appliqué) : `./gradlew assembleOptimized` puis `adb install -r app/build/outputs/apk/optimized/app-optimized.apk`. L'APK debug est bien plus lent et ne doit pas servir à mesurer. Cette version n'est pas encore validée sur la box (ticket #51).

Au premier lancement, saisis l’adresse du serveur, le nom d’utilisateur et le mot de passe. Ils restent enregistrés sur la TV ; l’écran de connexion n’apparaît ensuite plus. « Réglages > Se déconnecter » supprime la source après confirmation (identifiants, catalogue en cache, progression, favoris et contexte de session).

### Source de test locale (build debug seulement)

Pour ne pas retaper la source à chaque essai : crée `%USERPROFILE%\.iptv-dev\dev-source.json` (hors dépôt, jamais versionné) sur le modèle de `dev-source.example.json`, installe le build debug, puis lance :

```
.\scripts\push-dev-source.ps1 -Device <IP_TV>:5555        # envoie le fichier dans le stockage privé de l'app
.\scripts\push-dev-source.ps1 -Reset                        # efface d'abord les données : rejoue le premier lancement
```

Le formulaire de connexion s’ouvre pré-rempli avec le focus sur « Se connecter » : il suffit d’appuyer sur OK. Rien n’est connecté ni enregistré automatiquement, et la variante release ne contient aucun code de lecture de ce fichier. Pour vérifier que l’écran de connexion n’apparaît qu’une fois : `-Reset`, ouvrir, OK, quitter, rouvrir (l’Accueil s’ouvre directement). `pm clear` et la désinstallation effacent aussi le fichier poussé, d’où `-Reset` qui le repousse.

## Ce que fait l’app

| Section | Contenu |
|---|---|
| Accueil | Signature, trois tuiles LIVE · SÉRIES · FILMS, rangées « Continuer la lecture » et « Favoris » (affichées seulement si elles ne sont pas vides) ; barre supérieure avec Recherche et Réglages. **Aucun menu latéral.** |
| Catégories | Grandes cartes sur 3 colonnes (ordre LIVE : tunisiennes, beIN Sports, événements, autres), regroupements locaux repérés « Local », sous-catégories dérivées sans invention |
| Résultats | Films et séries : grille d’affiches de 247 × 371 chargée **par pages** (ajouts récents d’abord, tri A → Z ou ordre de la source, coche ou barre de visionnage) ; LIVE : liste de chaînes avec aperçu du programme (en cours, progression, suivant) |
| Fiches | Film : résumé, réalisation, casting, reprise ; série : saisons en onglets, épisodes avec visionnage et « Reprendre S2 É5 » ; **l'action Favoris est présente dès l'ouverture**, même hors connexion |
| Recherche | Chaînes, films et séries en même temps, instantanée et progressive (exact, préfixe, début de mot, sous-chaîne), sans tenir compte des accents ni de la casse, entièrement sur l’appareil ; **les 6 dernières recherches validées** sont proposées champ vide (OK relance, ✕ supprime, « Effacer l’historique ») |
| Réglages | Statut, date d’expiration, connexions, actualisation, « Tout recharger », vider le cache, seuil « regardé », « Son au démarrage », effacer la progression, quitter, supprimer la source |

Détails d’ergonomie : Retour remonte d’un niveau, le focus revient sur l’élément ouvert, chaque niveau garde sa position, appui long sur OK ajoute ou retire un favori. Les écrans refaits suivent les maquettes du pack v3 sur un canevas 1920 × 1080 (voir `docs/design/tayef-pack-v3.0.0-analysis/UI_SPEC_V3.md`).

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

**Continuer la lecture (séries)** : une seule carte par série, « S1 É3 · Reprendre à 12:30 » ; quand l’épisode est terminé, « S1 É4 · Épisode suivant » si l’épisode suivant est identifié dans la liste de la source (jamais marqué comme regardé) ; la progression de chaque épisode reste intacte.

**Accueil Android TV (Watch Next)** : les films et épisodes commencés (et l’épisode suivant) sont publiés dans « Continuer à regarder » de l’accueil du système, aux moments utiles (pause, sortie du lecteur, arrière-plan), par une carte dont le lien `tayef://resume/<jeton opaque>` ne contient aucun identifiant. Choisir la carte reprend à la dernière position, application ouverte ou non. Ni les favoris ni les chaînes LIVE ne sont publiés ; l’affichage et la position des cartes dépendent du lanceur (non essayé sur la Xiaomi Box à ce jour).

## Sortie, reprise de session et actualisation

- **Retour** à la racine ouvre « Quitter Tayef ? » (Annuler par défaut) ; la touche Home n'est jamais interceptée.
- L'application reprend là où elle a été laissée (section, catégorie, défilement, focus, fiche) sans jamais relancer de lecture. Après **2 h ou plus** d'absence, elle repart de l'Accueil.
- Room d'abord : le catalogue local s'affiche toujours ; il n'est retéléchargé en arrière-plan que s'il a plus de 2 h (vérifié au démarrage, au retour et toutes les 15 min, jamais pendant une lecture), ou sur « Réessayer » / rechargement complet. Métadonnées seulement, une seule requête en vol ; les fiches de films et séries sont chargées à l'ouverture. Films et séries sont triés par ajouts récents ; les catégories LIVE suivent l'ordre tunisiennes, beIN Sports, événements, autres.
- Détails et seuils : `ARCHITECTURE_DECISIONS.md`.

## Structure

```
data/      AppContainer (DI manuelle), XtreamApi (OkHttp + kotlinx.serialization, listes décodées en flux par lots),
           XtreamRepository (écriture par lots, lecture par pages, recherche par niveaux, EPG, URLs), CatalogStore,
           data/db (Room : TayefDatabase, CatalogDao, RoomCatalogStore), SessionStore (DataStore),
           ProgressStore, AppSettings, SnapshotStore, AndroidStartupSound (son de démarrage), DevSource
domain/    règles pures testables en JVM : progress (WatchedPolicy, ProgressTracker, reprise), player (barre, pistes,
           erreurs), session (instantané, SessionPolicy, sortie), catalog (tri récent, ordre LIVE, normalisation,
           CategoryTree), refresh (CatalogSync, RefreshPolicy), splash (SplashPolicy, SplashTimeline, StartupCoordinator, FullReload)
ui/
  navigation/  routes typées (Navigation Compose 2.8) : Accueil, Catégories, Résultats, Recherche, Réglages, fiches, lecteur
  design/      composants des maquettes v3 (barre supérieure, tuile, carte de contenu, puce, bouton, états) et cadre des écrans
  splash/      introduction animée, hôte de démarrage (rechargement complet, erreur, Réessayer)
  home/ browse/ live/ catalog/   Accueil, niveaux de catégories, résultats (films, séries, chaînes) et leurs ViewModels
  detail/ search/ account/ login/ player/   écran + ViewModel
  common/      composants TV réutilisables (cartes, champ texte, fenêtres au design Tayef, indicateurs de visionnage)
  theme/       palette v3, canevas de conception (1 dp = 1 px de la maquette), types de texte
scripts/   push-dev-source.ps1 (source de test debug), design/ (analyse des maquettes : OCR et sondes de pixels)
```

## Vérifier

```
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest     # Room testé sur SQLite réel via Robolectric, sans appareil
.\gradlew.bat lintDebug
```

Si Gradle échoue en `PKIX path building failed` (certificat d'entreprise), lancer avec `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` (voir `ARCHITECTURE_DECISIONS.md`, ADR-13-09). État et preuves : `IMPLEMENTATION_STATUS.md`, `TEST_REPORT.md`. Ne jamais lancer `connectedAndroidTest` sur la TV : il désinstalle l'application et efface la source enregistrée.

## Pistes pour la suite

- Maquettes v3 du lecteur (`05` chaînes, `06` qualité) et refonte des écrans sans maquette (Recherche, Réglages, fiches, connexion), clavier TV intégré, bascule FR | العربية.
- Progression et favoris dans Room, identifiants chiffrés (Keystore).
- Guide TV complet via `xmltv.php` au lieu de `get_short_epg`.
- Hilt et découpage multi-module si le projet grossit.
- Contrôle parental par code PIN sur certaines catégories.

## Performances

Baseline Profile et mesures du démarrage et du défilement : voir [`docs/BASELINE_PROFILE.md`](docs/BASELINE_PROFILE.md).
