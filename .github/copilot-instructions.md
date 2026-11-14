# Instructions pour GitHub Copilot

> Résumé opérationnel. La source de vérité est [COPILOT_MASTER_ANDROID_TV.md](./COPILOT_MASTER_ANDROID_TV.md) (même dossier) : le lire en entier avant toute tâche substantielle. Il contient les décisions figées du propriétaire D1 à D21 (nom, navigation, clavier, source de test, ressources graphiques, lecteur minimaliste, progression et reprise, sortie, continuité de session, actualisation des catalogues, ordre Live, absence longue, introduction de démarrage, favoris et historique par menu d'appui long).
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
| Cache | **Room** (`tayef.db`, version 2, migration 1 → 2 non destructive testée) : catalogue écrit par lots avec génération (le dernier contenu valide n'est jamais détruit), lu par pages ; index plein texte **FTS4** (`item_fts`) ; une seule synchronisation en vol (`CatalogSync`, erreurs **par section**, ADR-19-06) ; mémoire mesurée **avant** Room : tas proche de la limite sur boîtier 2 Go (`IMPLEMENTATION_STATUS.md`), **non remesurée sur appareil** | mesurer le tas et le premier affichage sur la Xiaomi Box ; favoris et progression restent dans DataStore (hors catalogue) |
| Injection | `AppContainer` manuel | conserver tant que cohérent ; Hilt seulement via décision documentée |
| i18n | tout le code des phases 13, D20 et D22 utilise `strings.xml` (FR + AR, arabe à faire relire) ; ~45 littéraux français hérités restent (Login, Compte, fiches, grilles) | extraire les littéraux restants, compléter FR + AR, RTL réel |
| Tests | `src/test` : suite unitaire JVM + Robolectric (fakes, fixtures fictives, `TEST_REPORT.md` : décompte et commande de la dernière exécution) ; schémas Room exportés (`app/schemas`) lus par `MigrationTestHelper` ; aucun `src/androidTest` | tests UI et d'instrumentation sur appareil (focus, LTR/RTL, états, parcours) |
| Build | wrapper Gradle 8.10.2 ; variantes `debug`, `release` et **`optimized`** (R8, pour mesurer les performances finales ; non validée sur appareil, ADR-19-07) ; sur ce poste, `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` est nécessaire (ADR-13-09) ; **plusieurs sessions peuvent modifier le dépôt en parallèle : vérifier sur une copie isolée** (ADR-19-08) | intégration continue ; signature de production |
| Navigation | **grands groupes + filtres** (D22, remplace D3) : `BrowseScreen` (Films / Séries : Séries · Aflem 3arabi · Autres catégories ; Direct : 7 groupes), barre Rechercher · Filtres · Favoris, listes par pages (Paging 3) ; plus de menu latéral ni de niveaux de catégories ; `ResultsScreen` seulement pour « Reprendre » | à valider sur la Xiaomi Box (focus, défilement, restauration) |
| Saisie | `TvTextField` basé sur le clavier système | `TvKeyboard` intégré, ligne de chiffres sur toutes les dispositions |
| Lecteur | lecteur minimaliste livré (D13) : barre à quatre contrôles, masquage à 5 s, panneau « Audio et sous-titres › Autres réglages », arabe en tête, qualité vidéo (autre tranche) ; décalage des sous-titres, infos techniques et fréquence d'images masqués, non simulés ; observé sur Xiaomi Box le 2026-11-14 (liste dans `IMPLEMENTATION_STATUS.md`) | niveau A restant si Media3 le permet ; épisodes, zapping LIVE, RTL à valider sur l'appareil |
| Progression | `ProgressRepository` (DataStore dédié, clé `(sourceId, type, contentId)`), `WatchedPolicy` 92 %, reprise, indicateurs de miniatures (D14) ; l'enregistrement d'un épisode porte l'épisode suivant **identifié par la liste de la source** (`ProgressRecord.next`) et une écriture sans affiche, titre, durée ou suivant n'efface jamais ce qui est connu (`keepingKnownMetadata`) ; observé sur Xiaomi Box | Room derrière la même interface (phase « données ») ; épisodes et statut de série à valider sur l'appareil |
| Favoris et historique | favoris `FavoriteKey(sourceId, type, id)` (`DataStoreFavoritesRepository`, DataStore « session », écritures idempotentes) ; historique dérivé de la progression (`WatchHistory` : épisode à reprendre ou épisode suivant, une carte par série, dernière interaction) avec marques de retrait séparées (`HistoryRepository`) ; menu d'appui long (`ContentContextMenu`) sur Accueil, résultats, chaînes, recherche, liste des chaînes du lecteur ; bouton cœur des fiches (D21), **toujours présent dès l'ouverture d'une fiche** (référence de la route, jamais le réseau) ; tests JVM verts, **rendu, focus et appui long réels non vus sur Xiaomi Box** | Room derrière les mêmes interfaces (phase « données ») ; valider la télécommande sur l'appareil (`REMOTE_VALIDATION_CHECKLIST.md`) |
| Recherches récentes | `SearchHistory` (6 dernières recherches **validées** : touche « Rechercher » ou ouverture d'un résultat, jamais chaque caractère), `DataStoreSearchHistoryRepository` par source, doublons normalisés FR/AR, effacée avec la source ; liste affichée champ vide (`RecentSearches`) ; **non vu sur Xiaomi Box** | valider le clavier système réel et le focus à la télécommande |
| Watch Next | `domain/watchnext` (planification depuis `WatchHistory`, réconciliation regroupée `WatchNextSync`, lien opaque `tayef://resume/<jeton>`, `ResumeResolver`), `data/watchnext` (`androidx.tvprovider`, DataStore de correspondance) ; entrée `MainActivity` en `singleTask` + `onNewIntent` ; **aucun lanceur ni appareil exercé** | valider sur la Xiaomi Box (cartes, retrait, reprise à froid et à chaud) ; Engage non utilisé |
| Sortie | fenêtre « Quitter Tayef ? » (`ExitDialogController`), « Annuler » en focus initial, Home jamais intercepté (D15) ; observé sur Xiaomi Box | à conserver dans la nouvelle navigation sans menu latéral (D2) |
| Continuité | `SessionSnapshot` + `SessionStateManager` (D16, D19) : section, catégorie, défilement, focus, fiche ; règle des 2 h testée en JVM ; restauration après `am kill` observée sur Xiaomi Box ; **règle des 2 h non exécutée sur appareil** | restauration des sous-catégories et résultats avec la nouvelle navigation (phases 6 à 8) |
| Dates et tri | `added`, `last_modified` et `parent_id` lus ; tri « ajouts récents » (`RecentSort`), date relative issue de la source (D17) ; hiérarchie `parent_id` utilisée pour le classement LIVE seulement | hiérarchie de sous-catégories à l'écran avec la nouvelle navigation (maître 3.3 et 3.17) |
| Ordre LIVE | `LiveCategoryRanking` (D18) : tunisiennes, beIN Sports, événements, autres, noms de la source conservés ; ordre observé sur Xiaomi Box | cartes virtuelles « Local » restantes (Favoris, Récents, Nouveautés, Sous-titrés arabe) avec la nouvelle navigation |
| Identité graphique | pack Tayef v2.0.0 intégré dans `app/src/main/res` (thème, couleurs, icônes, lanceur, bannière, placeholders) et palette `AppColors` alignée ; logo « T » tracé depuis la planche | remplacer le logo par le fichier source du propriétaire ; refaire les écrans selon la planche (maître 3.3 et 3.12) |

## Règles non négociables (sécurité et droit)

- Aucun vrai identifiant Xtream (URL, utilisateur, mot de passe, token, playlist, fournisseur) dans le code, `BuildConfig`, Gradle, XML, tests, captures, docs, prompts, `.env` ou historique Git. Ne jamais en demander ni en journaliser.
- Seule exception : la source de test locale du propriétaire, **hors dépôt** (`%USERPROFILE%\.iptv-dev\dev-source.json`). Ne jamais l'ouvrir, l'afficher ni la citer ; elle sert uniquement à pré-remplir le formulaire dans le build debug (§2.2 du maître).
- Fixtures exclusivement fictives : `https://example.invalid`, `fixture_user`, `fixture_password_not_real`.
- Aucun contenu, source, abonnement ou fournisseur intégré ; ne jamais promettre ni recommander de chaînes, films ou séries.
- Ne jamais contourner TLS, la vérification d'hôte, les DRM, le géoblocage ou un contrôle d'accès (pas de trust-all).
- Masquer (redaction) credentials et URLs sensibles dans les logs ; aucun logger `BODY` en release ; aucune URL contenant des credentials exposée à l'UI.
- Permissions : `INTERNET` et `com.android.providers.tv.permission.WRITE_EPG_DATA` (Watch Next : écriture des seules cartes de Tayef, jamais de lecture des autres applications) ; pas d'analytics, publicité, crash reporting ni paiement sans décision explicite.
- Noms exclus : Nuvora, Nayora, Lumeya, Zayro. Noms abandonnés à ne jamais réintroduire dans l'app : SWIVA, Veillo, Tayf. Ne pas copier l'identité d'Alpha IPTV, Avatar ou d'une autre application, ni embarquer les images d'illustration de la planche. Ne pas réutiliser `fr.laposte.smarteo.myapplication`.
- Suppression de la source : effacer credentials, cache associé, préférences sensibles et diagnostics contenant des données de source ; progression, statuts « regardé », marques de retrait de l'historique, favoris et instantané de session associés partent aussi (par défaut, après confirmation explicite).

## Architecture

- `data/` : `AppContainer` (injection manuelle), `XtreamApi`, `XtreamRepository` (cache mémoire, EPG, recherche), `SessionStore` (DataStore), `AndroidStartupSound` (son de démarrage), `Models.kt`, `Util.kt`.
- `domain/` : règles pures testables en JVM (`progress`, `player`, `session`, `catalog`, `refresh`, `splash`, `history`, `favorites`, `library`, `input`).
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
- Appui long sur OK = **menu contextuel** (« Retirer de l'historique » sur une entrée d'historique, « Ajouter aux favoris » ou « Retirer des favoris », « Annuler ») ; appui court inchangé ; en lecture LIVE, OK sur l'image ouvre toujours la liste des chaînes (menu seulement sur une chaîne de la liste). Détail : « Favoris, historique et menu d'appui long (D21) ».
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

## Favoris, historique et menu d'appui long (D21)

Détail et interdits : maître 3.21 ; code : `domain/history`, `domain/favorites`, `domain/library`, `domain/input`, `ui/common` (`ContentContextMenu`, `ContextMenu`, `UndoBanner`, `FocusTarget`, `FavoriteBadge`), `data/FavoritesStore.kt`, `data/HistoryStore.kt`.

- **Historique** = « Continuer la lecture » (Accueil) + regroupement local « Reprendre », dérivés de la progression (`WatchHistory`) : films commencés, série = son épisode commencé le plus récent. « Retirer de l'historique » enregistre seulement un instant de retrait par `(sourceId, type, contentId)` : progression, statut « regardé », favoris, catalogue et autres épisodes intacts. L'entrée reparaît si le contenu est regardé de nouveau (lecture postérieure au retrait), jamais à cause d'une synchronisation. Annulation brève (7 s), liste actualisée aussitôt, focus sur le voisin suivant puis précédent, état vide clair (`history_empty`).
- **Favoris** : `FavoriteKey(sourceId, type, id)`, jamais le titre ; une série est un favori, pas ses épisodes ; écritures idempotentes (aucun doublon, aucune écriture répétée) ; un seul état partagé (`AppContainer.favoriteKeys`) pour Accueil, catalogue, recherche, chaînes, fiches et lecteur ; jamais dans l'état d'un composant. Icône cœur (`FavoriteBadge`) dans le coin « fin » de la miniature, sans toucher coche, barre ni `ST AR`. Fiches film et série : « Ajouter aux favoris » (cœur vide) / « Retirer des favoris » (cœur plein). Aucune fiche de chaîne n'est créée.
- **Télécommande** : `onLongClick` de tv-material (`repeatCount == 1`, une fois par maintien) ; menu dans sa propre fenêtre (focus piégé, rien ne se lance derrière), une seule instance (`ContentMenuState.open`), focus initial sur la première action, `LongPressReleaseGuard` contre l'activation au relâchement de l'appui d'ouverture ; Retour ferme sans modification ; focus restauré sur le contenu d'origine (`FocusTarget`) sauf s'il a quitté la liste. Ne jamais modifier OK en lecture LIVE.
- Actions locales : aucun accès réseau ; écritures par `LibraryActions` dans la portée applicative ; ne rien stocker de plus que type, identifiant, titre, image, extension et source.

## Fiches, recherches récentes, séries en cours et Watch Next (D23)

Détail : `ARCHITECTURE_DECISIONS.md` ADR-20-01 à ADR-20-04 ; code : `ui/detail`, `domain/search`, `data/SearchHistoryStore.kt`, `domain/history/WatchHistory.kt`, `domain/watchnext`, `data/watchnext`, `ui/navigation/ResumeNavigation.kt`.

- **Favoris des fiches** : la navigation transmet une **référence stable** (`MovieRoute` / `SeriesRoute` : identifiant du serveur, titre, affiche, extension). La fiche existe et l'action Favoris aussi **dès l'ouverture**, même hors connexion ou quand la fiche détaillée échoue ; seule « Lire » (extension inconnue) ou la zone des épisodes peut attendre. Identité : source + type + identifiant **de la route**, jamais un champ de la réponse réseau ni le titre ; état = liste partagée `favoriteKeys` ; bascule d'après l'état courant de cette liste.
- **Recherches récentes** : 6 au plus, enregistrées à la validation explicite (touche « Rechercher ») ou à l'ouverture d'un résultat issu de la recherche, jamais à chaque caractère ; saisies vides, de moins de 2 caractères, de plus de 80 ou contenant `://` ignorées ; doublons sur la forme normalisée (`SearchTextNormalizer`), forme saisie conservée, réutilisée = en tête ; un historique par source, effacé avec elle ; affichées champ vide (OK relance, ✕ supprime, « Effacer l'historique »). Aucun service externe, aucun journal.
- **« Continuer la lecture » des séries** : `WatchHistory` décide par la **dernière interaction** : épisode commencé (≥ 30 s, `WatchedPolicy`) → à reprendre ; épisode terminé → l'épisode suivant **seulement s'il est identifié** (`ProgressRecord.next`, écrit par le lecteur depuis la liste de la source), proposé « Épisode suivant » sans jamais le marquer regardé ; sinon l'épisode commencé le plus récent, sinon rien. Une carte par série (saison, épisode, progression), la progression de chaque épisode intacte ; la fiche série applique la même règle (`SeriesProgress.resumeCandidate`). La rangée observe la progression locale (aucune lecture ponctuelle) et résout les anciens enregistrements sans titre après chaque actualisation du catalogue.
- **Watch Next** (accueil système Android TV, **distinct** de la rangée interne et d'Engage, non utilisé) : mêmes entrées que `WatchHistory` (films commencés `CONTINUE`, épisode à reprendre `CONTINUE`, épisode suivant identifié `NEXT`) ; ni favoris, ni chaînes LIVE, ni contenu simplement ouvert ; 10 cartes au plus. `WatchNextSync.request()` aux moments utiles seulement (pause, changement d'épisode, fin, erreur, sortie du lecteur, arrière-plan, retour au premier plan, retrait d'historique, connexion), **regroupé** (2 s) ; une ligne par jeton, mise à jour seulement si les champs ont changé ; contenu terminé, retiré de l'historique, supprimé du catalogue, autre source, source supprimée : carte retirée. Carte retirée depuis le lanceur (ligne absente) : marque de retrait, republiée seulement après une interaction postérieure.
- **Lien de reprise** : `tayef://resume/<jeton opaque de 32 caractères hexadécimaux>` et rien d'autre (jamais d'utilisateur, de mot de passe, d'URL Xtream ni d'URL de lecture) ; à l'entrée, forme exacte exigée (action `VIEW`, schéma, hôte, un seul segment, ni paramètre ni fragment), sinon ignoré ; jeton résolu **dans Tayef** par la correspondance locale (`DataStoreWatchNextStore`) puis la progression locale (`ResumeResolver`) ; affiches vérifiées (`PosterUriPolicy` : http/https, sans identifiants, sans nom d'utilisateur ni mot de passe de la source), sinon image de l'application.
- **Ouverture depuis le lanceur** : `MainActivity` en `singleTask` (`onNewIntent`), `ResumeInbox` (un lien, pris une seule fois), ni splash ni attente d'une synchronisation, lecture directe à la dernière position locale par-dessus l'Accueil ; sans source, reconnexion puis destination conservée ; autre source ou contenu disparu : message clair (`resume_other_source`, `content_unavailable`), l'écran courant reste utilisable. Une erreur Watch Next ne touche jamais la lecture ; sans Android TV, Android 8.0 ou la permission (demandée une seule fois si le système ne l'accorde pas), la publication est simplement inactive.
- Ne jamais affirmer qu'une carte s'affiche, ni sa position, sur un lanceur Xiaomi / Google TV non essayé : l'ordre et l'affichage sont décidés par le lanceur.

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
- Favoris et historique (D21), unitaires et UI JVM : idempotence et isolation par source des favoris, persistance après redémarrage (`DataStoreFixture.reopen`), adoption des favoris hérités ; marques de retrait (idempotence, progression intacte) ; `WatchHistory` (série = une entrée, réapparition strictement postérieure, aucune dépendance à la synchronisation) ; `LibraryActions` ; `LongPressReleaseGuard` ; appui court et appui long sans double action, menu (focus initial, garde de relâchement, Retour, une seule instance), focus voisin après retrait, liste vide, annulation, recherche (chaîne, film, série), chaînes FR / AR. Le comportement du firmware de la télécommande Xiaomi n'est pas prouvé par ces tests (événements synthétiques).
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