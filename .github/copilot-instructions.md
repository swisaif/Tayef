# Instructions pour GitHub Copilot

> Résumé opérationnel. La source de vérité est [COPILOT_MASTER_ANDROID_TV.md](./COPILOT_MASTER_ANDROID_TV.md) (même dossier) : le lire en entier avant toute tâche substantielle. Il contient les décisions figées du propriétaire D1 à D20 (nom, navigation, clavier, source de test, ressources graphiques, lecteur minimaliste, progression et reprise, sortie, continuité de session, actualisation des catalogues, ordre Live, absence longue, introduction de démarrage).
> Ordre de priorité en cas de divergence : sécurité et droit > fichier maître > comportement testé de l'existant > décisions d'architecture documentées > conventions du projet > préférences personnelles.
> Démarrage : prompt minimal `.github/prompts/demarrer.prompt.md` avec l'agent `orchestrator` ; évolution du lecteur et de la continuité de session (D13 à D19) : `.github/prompts/evolution.prompt.md`.

## Mission et méthode

Reprendre et terminer l'application existante, jamais la recommencer.

- Démarche : inspecter → comprendre → mesurer → réutiliser → corriger → compléter → vérifier.
- Ne remplacer un élément existant que s'il est incorrect, dangereux, incompatible ou s'il bloque un critère fonctionnel explicite.
- Vérifier le chemin d'exécution réel : un fichier, une interface ou un TODO ne prouve pas qu'une fonction existe.
- Faire des changements petits, cohérents et compilables ; mettre à jour les consommateurs et les tests dans la même tranche.
- Ne jamais lancer de commande destructive (reset forcé, suppression en masse) sans demande explicite ; préserver les changements locaux.
- Ne jamais écrire « terminé », « sécurisé », « conforme », « testé » ou « prêt » sans preuve (commande, code de sortie, test).
- Avancer seul sur les choix réversibles. Ne demander une décision que pour : confirmation juridique du nom Tayef / طيف, HTTP en production, analytics/publicité/paiement, conservation de l'historique à la suppression de la source, signature et compte Store.

## Projet

Lecteur multimédia indépendant **Tayef** (en arabe **طيف**, signature « Votre écran, votre univers. ») pour Android TV (Xiaomi Box, téléviseur 50 pouces, télécommande), compatible Xtream Codes.
L'application ne fournit, n'héberge, ne vend ni ne recommande aucun contenu : l'utilisateur ajoute une source qu'il est autorisé à utiliser.
Package `fr.swisaif.tayef` (renommé depuis `com.iptvplayer.tv`), module unique `app`. Identité non validée juridiquement : une app sans rapport existe sous « Tayf - طيف » (dons) ; logo « T » provisoire (maître 3.12).

## Stack

- Actuelle : Kotlin 2.0, Jetpack Compose for TV (`androidx.tv:tv-material`), Media3 ExoPlayer (HLS), MVVM, Navigation Compose 2.8 (routes typées `@Serializable`), DataStore Preferences, Coil, OkHttp, kotlinx.serialization, coroutines/Flow.
- Cible si absente ou incomplète : Room, Retrofit + OkHttp, Hilt, Android Keystore, tests unitaires et UI, Baseline Profiles après stabilisation.
- Gradle Kotlin DSL avec catalogue `gradle/libs.versions.toml`. JDK 17, `minSdk 24`, `compileSdk`/`targetSdk 35`.
- Ne jamais inventer de numéro de version : le résoudre depuis le catalogue, le BOM et la compatibilité AGP/Kotlin/JDK. Ne mettre à niveau une dépendance que pour corriger une incompatibilité, une faille ou un build cassé.

## Écarts connus entre l'existant et la cible

Constatés le 2026-11-13 ; à revérifier avant d'agir, puis tracer dans `IMPLEMENTATION_STATUS.md`.

| Zone | Constat | Cible |
|---|---|---|
| Namespace | `fr.swisaif.tayef` (renommé depuis `com.iptvplayer.tv`) | à vérifier : règles R8, script de la source de test (`applicationIdSuffix` éventuel) |
| Credentials | JSON en clair dans DataStore (`SessionStore`) | Android Keystore + AES-GCM, stockage du seul ciphertext + IV |
| Réseau | `usesCleartextTraffic="true"` dans le manifest | HTTPS par défaut ; HTTP = exception de développement explicite et non publiée |
| Cache | mémoire seule (`XtreamRepository`) | Room, dernier cache valide conservé en cas d'échec |
| Injection | `AppContainer` manuel | conserver tant que cohérent ; Hilt seulement via décision documentée |
| i18n | `values/` et `values-ar/` contiennent les chaînes du pack Tayef (FR + AR) mais le code n'utilise encore aucune ressource : textes codés en dur en français | extraire les chaînes en dur, compléter FR + AR, RTL réel |
| Tests | aucun `src/test` ni `src/androidTest` | tests unitaires et UI avec fakes |
| Build | `gradlew`, `gradlew.bat` et `gradle-wrapper.jar` absents | wrapper reproductible (baseline Gradle documentée) |
| Navigation | menu latéral `ModalNavigationDrawer` dans `HomeScreen.kt`, listes de catégories latérales (`CategoryList`) | écrans plein cadre à grandes cartes : Accueil → Catégories → Sous-catégories → Résultats, fil d'Ariane (`docs/design/board/tayef-design-board.png`) |
| Saisie | `TvTextField` basé sur le clavier système | `TvKeyboard` intégré, ligne de chiffres sur toutes les dispositions |
| Lecteur | bandeau minimal, recadrage `FIT` seul, aucune sélection de pistes | lecteur minimaliste : barre à quatre contrôles, masquage automatique, options dans « Audio et sous-titres › Autres réglages » (maître 3.8 et 3.13) |
| Progression | aucune position de lecture ni statut « regardé » (`SessionStore` ne stocke que les favoris) | `ProgressRepository` clé `(sourceId, type, contentId)`, reprise, indicateurs sur les miniatures (maître 3.14) |
| Sortie | `BackHandler` dans le lecteur seulement ; Retour à la racine quitte l'app sans confirmation | fenêtre « Quitter Tayef ? », Home jamais détourné (maître 3.15) |
| Continuité | `rememberSaveable` partiel (section, positions de listes), aucun instantané persistant | `SessionSnapshot`, trois situations distinguées, règle des 2 h (maître 3.16 et 3.19) |
| Dates et tri | `VodStream` et `SeriesStream` ne lisent ni `added` ni `last_modified` ; `Category` ne lit pas `parent_id` | champs ajoutés, tri « ajouts récents », hiérarchie dérivée (maître 3.3 et 3.17) |
| Ordre LIVE | catégories dans l'ordre reçu | classement tunisiennes, beIN Sports, événements, autres (maître 3.18) |
| Identité graphique | pack Tayef v2.0.0 intégré dans `app/src/main/res` (thème, couleurs, icônes, lanceur, bannière, placeholders) et palette `AppColors` alignée ; logo « T » tracé depuis la planche | remplacer le logo par le fichier source du propriétaire ; refaire les écrans selon la planche (maître 3.3 et 3.12) |

## Règles non négociables (sécurité et droit)

- Aucun vrai identifiant Xtream (URL, utilisateur, mot de passe, token, playlist, fournisseur) dans le code, `BuildConfig`, Gradle, XML, tests, captures, docs, prompts, `.env` ou historique Git. Ne jamais en demander ni en journaliser.
- Seule exception : la source de test locale du propriétaire, **hors dépôt** (`%USERPROFILE%\.iptv-dev\dev-source.json`). Ne jamais l'ouvrir, l'afficher ni la citer ; elle sert uniquement à pré-remplir le formulaire dans le build debug (§2.2 du maître).
- Fixtures exclusivement fictives : `https://example.invalid`, `fixture_user`, `fixture_password_not_real`.
- Aucun contenu, source, abonnement ou fournisseur intégré ; ne jamais promettre ni recommander de chaînes, films ou séries.
- Ne jamais contourner TLS, la vérification d'hôte, les DRM, le géoblocage ou un contrôle d'accès (pas de trust-all).
- Masquer (redaction) credentials et URLs sensibles dans les logs ; aucun logger `BODY` en release ; aucune URL contenant des credentials exposée à l'UI.
- Permissions : `INTERNET` seulement ; pas d'analytics, publicité, crash reporting ni paiement sans décision explicite.
- Noms exclus : Nuvora, Nayora, Lumeya, Zayro. Noms abandonnés à ne jamais réintroduire dans l'app : SWIVA, Veillo, Tayf. Ne pas copier l'identité d'Alpha IPTV, Avatar ou d'une autre application, ni embarquer les images d'illustration de la planche. Ne pas réutiliser `fr.laposte.smarteo.myapplication`.
- Suppression de la source : effacer credentials, cache associé, préférences sensibles et diagnostics contenant des données de source ; progression, statuts « regardé », favoris et instantané de session associés partent aussi (par défaut, après confirmation explicite).

## Architecture

- `data/` : `AppContainer` (injection manuelle), `XtreamApi`, `XtreamRepository` (cache mémoire, EPG, recherche), `SessionStore` (DataStore), `AndroidStartupSound` (son de démarrage), `Models.kt`, `Util.kt`.
- `domain/` : règles pures testables en JVM (`progress`, `player`, `session`, `catalog`, `refresh`, `splash`).
- `ui/<écran>/` : un écran Compose + son `ViewModel` (`live`, `catalog`, `detail`, `search`, `favorites`, `account`, `player`, `login`, `home`).
- `ui/navigation/` : `AppNavHost` et routes typées. `ui/common/` : composants TV réutilisables. `ui/theme/` : couleurs et marges de sécurité TV.
- Flux cible : `UI Compose → ViewModel → Use case → Repository → (source réseau | Room | stockage sécurisé des credentials)`.
- Pas de logique réseau, Room ou secret dans les composables ; DTO réseau distincts des entités Room et des modèles domaine ; erreurs typées ; état UI immuable ; source unique de vérité.
- Rester monomodule tant que le projet est propre ; ne pas fusionner ni découper sans bénéfice prouvé.

## Conventions de code

- Kotlin idiomatique ; commentaires KDoc en français, identifiants en anglais. Textes d'interface dans `strings.xml`, jamais codés en dur.
- État d'écran : `data class UiState` dans le `ViewModel`, exposé en `StateFlow` (`MutableStateFlow` privé + `asStateFlow()`).
- Les ViewModels reçoivent `XtreamRepository` / `SessionStore` en paramètres de constructeur, depuis `AppContainer`.
- Ajouter une dépendance dans `gradle/libs.versions.toml`, puis la référencer via `libs.*` dans `app/build.gradle.kts`.
- Ajouter une destination = nouvelle classe/objet `@Serializable` dans `AppNavHost.kt`.
- Parsing JSON tolérant (`ignoreUnknownKeys`, `isLenient`, `coerceInputValues`) : les panels renvoient des types incohérents. Erreurs réseau via `attempt` et `toUserMessage` (`data/Util.kt`), avec messages distincts pour auth, DNS, TLS, timeout, serveur et format invalide.
- Pas d'I/O sur le thread principal ; annulation correcte des coroutines ; délais réseau bornés ; retries limités, jamais de boucle infinie ; dédupliquer les refreshs concurrents.

## Android TV : télécommande et focus

- Toute fonction essentielle se pilote à la télécommande (D-pad, OK, Retour, CH+/CH−, touches média) : aucun écran ne dépend du tactile.
- Focus : initial défini, toujours visible, ordre déterministe, restauré au retour d'un écran, position des grilles et listes conservée, aucun piège de focus.
- Cibles larges, contraste et texte lisibles à 3 mètres, textes brefs ; respecter les marges de sécurité TV du thème.
- **Pas de menu latéral.** Référence : `docs/design/board/tayef-design-board.png`. Accueil à trois tuiles **LIVE · SÉRIES · FILMS** → Catégories → Sous-catégories → Résultats → Fiche ou lecture : même parcours pour les trois sections, grandes cartes sur 3 colonnes (affiches 2:3 sur 4 colonnes pour les résultats), fil d'Ariane.
- Barre supérieure : logo Tayef (Accueil), puis fil d'Ariane ; à droite Rechercher, Réglages et bascule **FR | العربية**. Titre d'Accueil : la signature « Votre écran, votre univers. ».
- Hiérarchie des catégories dérivée sans invention : `parent_id`, sinon préfixes de nom, sinon nœud synthétique « Tout » (enchaîné sans écran intermédiaire). Cartes virtuelles (regroupements locaux, repérés « Local ») : Reprendre, Favoris, Sous-titrés arabe, Nouveautés. Écran Résultats : pastille de tri « Ajouts récents ↓ », badge `ST AR`, date relative (« Aujourd'hui », « Hier », « Il y a 2 jours »), tout issu de la source ; tri par défaut : timestamp d'ajout décroissant, valeurs nulles ou invalides en dernier, départage stable.
- **Claviers** : clavier TV intégré (`TvKeyboard`) pour tous les champs, avec la ligne `1 2 3 4 5 6 7 8 9 0` sur toutes les dispositions (FR AZERTY, AR, URL, symboles) ; ni clavier système ni saisie vocale.
- Chaque destination gère contenu, chargement, vide, erreur et hors ligne ; aucun bouton factice.
- Appui long sur OK = ajouter/retirer des favoris.
- Retour remonte d'abord d'un niveau ; à la racine (ou via « Quitter l'application »), fenêtre « Quitter Tayef ? » avec « Annuler » en focus initial (maître 3.15). Le bouton Home n'est jamais intercepté ; la touche Menu, si elle existe, reste distincte de Home et n'est jamais indispensable.
- Manifest : conserver `LEANBACK_LAUNCHER`, `leanback` et `touchscreen` non requis, `supportsRtl`, bannière TV ; bannière et icône actuelles = placeholders à remplacer avant publication.

## Français, arabe et RTL

- Ressources `values/` (FR) et `values-ar/` (AR) complètes ; arabe en RTL réel, icônes directionnelles adaptées, longueurs de texte testées.
- Bascule **FR | العربية** dans la barre supérieure : immédiate et mémorisée. `app_name` = `Tayef` en français, `طيف` en arabe (déjà dans `values/` et `values-ar/`) ; signature FR « Votre écran, votre univers. », proposition arabe « شاشتك، عالمك. » à valider.
- Traiter les noms et URLs mixtes avec un bidi approprié ; vérifier nombres et commandes de lecture.
- Polices et assets uniquement avec licence compatible.

## Données, cache et recherche

- Parcours : première connexion → validation du serveur avant sauvegarde → stockage chiffré → Accueil ; aux ouvertures suivantes : afficher le dernier cache valide, valider la source, rafraîchir, conserver le cache si le réseau échoue, afficher la date d'actualisation, proposer Réessayer et Modifier la source.
- Ne jamais écraser une source valide par une connexion échouée. Aucune écriture de credentials dans le catalogue.
- Room (cible) : index sur identifiants, catégories, types et noms normalisés ; mise à jour transactionnelle ; migration explicite.
- Recherche instantanée LIVE + Films + Séries, locale (rien envoyé à un tiers) : résultats dès le premier caractère, sans nom exact ; nom d'affichage conservé + nom normalisé (casse, Unicode, accents FR, harakat et tatweel arabes) ; classement exact > préfixe > tokens > sous-chaîne > distance d'édition bornée sur un ensemble candidat ; debounce de 150 à 250 ms.
- **Sous-titres arabes en premier** : heuristique centralisée (`ArabicSubtitleHints`) sur les métadonnées de la source ; badge `ST AR` = « annoncé par la source », partition stable avant le tri choisi, réglage activé par défaut ; jamais de sous-titre affirmé sans piste confirmée par le lecteur.
- Ne jamais inventer de texte, note, EPG ou sous-titre absent de la source.

## Progression, sortie, continuité, actualisation et ordre Live (D14 à D19)

Détail, seuils et tests : maître 3.14 à 3.19.

- **Progression** : par film et par épisode, clé `(sourceId, type, contentId)` (jamais le titre seul) ; enregistrée environ toutes les 10 s, à la pause, au changement d'épisode, à la sortie du lecteur et à `onStop`, jamais seulement à la fermeture. Contenu commencé : « Reprendre à … » (focus initial) et « Recommencer depuis le début » ; jamais commencé : lecture directe.
- **Regardé** : seuil centralisé `WatchedPolicy` (défaut 92 %, réglable de 80 à 99 %). Miniatures des films et des épisodes : coche discrète (regardé), fine barre (commencé), rien (jamais regardé). Série : indicateur par épisode, statut global distinct, coche de série seulement si la liste d'épisodes est complète.
- **Continuité** : instantané de session sans secret (section, catégorie, sous-catégorie, défilement, focus, sélection) ; retour d'arrière-plan, destruction du processus et sortie confirmée sont trois cas distincts ; jamais de lecture automatique ni de son au premier plan ; contenu disparu : retour au niveau valide le plus proche.
- **Absence longue (D19)** : 2 h ou plus hors de l'app (heure murale, `SessionPolicy.longAbsence`, évaluée à chaque `ON_START` et au démarrage à froid) : retour à l'Accueil et retéléchargement forcé des catalogues ; moins de 2 h : contexte restauré. Progression, favoris, préférences et source sont conservés dans tous les cas.
- **Actualisation (D17)** : à chaque démarrage et retour au premier plan, cache affiché d'abord puis actualisation des métadonnées Live, Films et Séries en arrière-plan (jamais les vidéos) ; une seule requête en vol, anti-rebond de 60 s, forcée au démarrage à froid, à « Réessayer » et après une absence longue ; échec réseau : données locales conservées, information discrète, Réessayer, jamais de redirection vers la connexion. Films et séries triés par ajouts récents (`added` ; séries : `added`, sinon `last_modified`), jamais par année de sortie ni par date de synchronisation.
- **Ordre LIVE (D18)** : chaînes tunisiennes, beIN Sports, événements sportifs (Coupe du monde, Ligue des champions…), puis les autres ; règles centralisées FR / AR / EN (`LiveCategoryRanking`) ; noms et identifiants du serveur conservés ; rien d'inventé, aucun « en cours » sans donnée fiable ; les regroupements construits localement portent le repère « Local ».

## Introduction de démarrage animée (D20)

Détail, minutage et tests : maître 3.20 ; code : `domain/splash/` (règles pures), `ui/splash/` (écrans), `data/AndroidStartupSound.kt`.

- **Quand** (règle unique `SplashPolicy`) : uniquement pour un nouveau démarrage sans état restaurable (premier lancement, sortie confirmée, état de 2 h ou plus au démarrage à froid) et pour un rechargement complet explicite (Réglages › « Tout recharger »). Jamais à un retour d'arrière-plan, une restauration (même après la mort du processus), une actualisation automatique, une navigation, une recréation d'écran ou un « Réessayer » ordinaire. La restauration prime sur l'actualisation.
- **Contenu** : logo `ic_tayef_logo`, `app_name` (Tayef / طيف), `app_tagline`, « Créé par Saif Souilmi » (`splash_credit`) ; tous les textes en ressources FR et AR, jamais dans les composants. Reflet blanc et turquoise de 0,2 s à 0,9 s, découpé dans la forme du logo (`SrcAtop` dans une couche hors écran), légère lueur, aucune boucle, aucun flash ; image fixe si les animations système sont désactivées.
- **Son** : `R.raw.tayef_startup_v2` (`res/raw`, une seule copie, jamais regénéré), joué une fois par affichage via `MediaPlayer` avec focus audio atténuable, sans couper ni couvrir une autre lecture ; libéré à `onStop` (Home), à la fin et à la perte de focus ; réglage persistant « Son au démarrage » ; fichier illisible : démarrage sans son.
- **Chargement** : initialisation locale et actualisation des catalogues en parallèle, hors thread principal, sans jamais prolonger l'introduction ; rechargement complet : introduction une seule fois, puis indicateur sobre, erreur avec Réessayer (ni introduction ni son rejoués) ; une erreur réseau ne supprime ni la source ni le cache. L'écran système Android 12+ ne peut pas être supprimé : il est harmonisé (fond identique, icône vide), jamais présenté comme supprimé.

## Lecture (Media3) et sous-titres

- Un seul player actif ; libération des ressources au cycle de vie ; buffering visible ; retry ; seek VOD ; reprise ; piste audio ; sous-titres activables/désactivables.
- Si un flux HLS (`.m3u8`) échoue, retenter en MPEG-TS (`.ts`) ; l'épisode suivant démarre automatiquement.
- Sous-titres arabes : lire les pistes réellement annoncées (`ar`, `ara`, libellés arabes) ; la piste arabe est activée au démarrage si elle existe, sauf choix explicite mémorisé ; choix manuel toujours possible.
- **Lecteur minimaliste (D13, maître 3.13)** : image seule par défaut, rien d'affiché en permanence ; barre à quatre contrôles (retour, lecture/pause, avance, audio et sous-titres) affichée à la demande, masquée après inactivité (5 s, constante centralisée), réaffichée par toute touche. Panneau « Audio et sous-titres » (arabe en tête) avec « Autres réglages » : vitesse, format d'image, style des sous-titres, épisodes avec carte « Épisode suivant », favori, infos. LIVE : liste rapide des chaînes, saisie d'un numéro (0–9), dernière chaîne. Niveau E = essentiel ; niveau A = seulement si Media3 le permet proprement, sinon masqué et documenté, jamais simulé. Aucune icône, police ni animation reprise de Netflix ou d'Apple.
- Hors périmètre : Picture-in-Picture, Cast, téléchargement, enregistrement, saisie vocale, passer l'intro.

## Tests

- Tous les tests utilisent des fakes/mocks et des fixtures fictives ; aucune source réelle.
- Unitaires minimaux : normalisation URL, mapping DTO → domaine → Room, champs absents/malformés, erreurs réseau, refresh transactionnel, chiffrement/suppression, redaction, normalisation FR et AR, classement fuzzy, sélection de piste arabe, hiérarchie de catégories dérivée, tri « sous-titrés arabe », dispositions du clavier TV.
- UI ciblés : onboarding à la télécommande, onboarding masqué après succès, démarrage avec cache, focus, LTR/RTL, états loading/vide/erreur/offline, parcours catégorie → sous-catégorie → résultats, ligne de chiffres du clavier, recherche pendant la frappe, panneaux du lecteur, suppression de la source.
- Évolution D13 à D19, unitaires : `WatchedPolicy`, `ProgressRepository` (clé, écritures), choix de reprise, politique de sortie, `SessionSnapshot`, `SessionPolicy` (horloge injectable : 1 h 59 min 59 s, 2 h 00 min 00 s, horloge reculée), politique d'actualisation (une requête en vol, anti-rebond, aucune perte de progression ni de favoris), `LiveCategoryRanking`, comparateur « ajouts récents » ; UI : barre masquée puis réaffichée, reprise, indicateurs de miniatures, fenêtre de sortie, restauration du focus et du défilement, FR / AR / RTL.
- Introduction de démarrage (D20), unitaires : `SplashPolicy` (tous les déclencheurs), `SplashTimeline` (reflet 0,2 s à 0,9 s, aucune boucle, animations désactivées), `StartupCoordinator` (une seule lecture, libération par Home, aucune double navigation, son désactivé ou indisponible), `FullReload` (hors ligne, Réessayer, indicateur sobre), scénarios avec `SessionStateManager` réel, ressource son unique et synchronisée, chaînes FR / AR. `CatalogSync` se teste avec une portée « premier plan » du planificateur (pas `backgroundScope`). Aucun test d'instrumentation (pas d'appareil) : le rendu et l'audio réels restent à valider sur la Xiaomi Box.
- Un test écrit n'est pas un test réussi : noter commande, code de sortie et résumé.

## Build et vérification

- Wrapper Gradle absent du dépôt : le restaurer ou le régénérer avant la baseline (phase 1 du fichier maître), sans modifier les versions du catalogue.
- Baseline, dans l'ordre : `tasks`, `assembleDebug`, `test`, `lint` (Windows : `.\gradlew.bat <tâche>` ; autres : `./gradlew <tâche>`). Distinguer erreurs préexistantes et régressions.
- APK release (signé avec la clé debug, usage personnel) : `assembleRelease`. Lint non bloquant (`abortOnError = false`) : traiter ou justifier les écarts.
- Déploiement : `adb connect <IP_TV>:5555` puis Run depuis Android Studio.
- Relancer les validations pertinentes après chaque tranche verticale. Les mesures sur Xiaomi Box ne sont jamais inventées : les déclarer « non exécutées » tant que l'appareil n'a pas été utilisé.

## Fichiers de pilotage et agents

- À la racine, réutiliser s'ils existent, créer sinon : `IMPLEMENTATION_STATUS.md` (tableau Zone / État observé / Décision / Justification / Preuve, commandes et codes de sortie, risques, blocages), `ARCHITECTURE_DECISIONS.md`, `TEST_REPORT.md`, `SECURITY_REVIEW.md`, `RELEASE_CHECKLIST.md`.
- Agents dans `.github/agents/` (créés le 2026-11-13, frontmatter `name`, `description`, `tools`) : `orchestrator`, `codebase-analyst`, `android-tv-ux`, `tv-keyboard`, `source-data`, `search-catalog`, `playback`, `i18n-rtl`, `security-privacy`, `qa-release`, `independent-reviewer`. Pas de doublons ; si les custom agents sont indisponibles, jouer les rôles successivement sans prétendre avoir lancé de sous-agents. Prompts : `.github/prompts/demarrer.prompt.md` (reprise complète) et `evolution.prompt.md` (D13 à D19). Aucun skill de dépôt n'existe (`.github/skills/` absent) : n'en créer que sur besoin réel.
- Références graphiques : `docs/design/` (index `README.md`) : planche du propriétaire (composition), pack Tayef v2.0.0 intact (jetons `spec/design_tokens.json`, contrat `spec/navigation_contract.yaml`, mission `COPILOT_TAYEF_INTEGRATION.md`), sources de marque provisoires. Ressources déjà intégrées dans `app/src/main/res` : ne pas les recréer (maître 3.12). Les jetons du pack font foi.
- Publication commerciale bloquée tant que manquent : identité Tayef validée juridiquement, logo source fourni, éditeur et contacts, politiques FR/AR, Data Safety, signature de production, assets licenciés, test matériel, revue juridique.

## Rapport de fin de session

Sections : Diagnostic de l'existant, Modifications réalisées, Fonctionnalités implémentées, Documents, agents et skills mis à jour, Fichiers principaux modifiés, Vérifications exécutées (commande / code / résultat), Tests non exécutés, Risques et blocages, Checklist manuelle Xiaomi Box, Prochaine étape exacte. Format détaillé : section 16 du fichier maître.

## À éviter

- Ne jamais committer d'identifiants Xtream, `local.properties` ni `dev-source*.json`.
- Ne pas modifier `build/`, `.gradle/`, `.kotlin/` ni `.idea/` (fichiers générés).
- Ni menu latéral, drawer ou rail de navigation permanent ; ni clavier système sur les champs de l'app.
- Ni information permanente sur l'image du lecteur, ni lecture automatique avec du son à la restauration, ni interception du bouton Home, ni sortie sans la confirmation « Quitter Tayef ? ».
- Pas de découpage multi-module sans bénéfice prouvé. Room, Hilt et Retrofit sont la stack cible : migrer par tranches verticales, sans tout réécrire ni casser l'existant.
- Ne pas régénérer ce qui fonctionne déjà (Gradle, modèles, écrans, ressources, docs).
- Garder les changements ciblés et ne pas reformater les fichiers non concernés.
