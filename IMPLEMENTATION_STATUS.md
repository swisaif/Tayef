# État d'implémentation

Tranche tenue ici : **introduction de démarrage animée (D20, maître 3.20)**. Les autres zones (phases 3 à 12) n'ont pas été réauditées dans cette tranche : leur état n'est pas affirmé ici. Package : `fr.swisaif.tayef` (renommage fait dans l'IDE avant cette tranche).

## Introduction de démarrage (D20)

| Zone | État observé | Décision | Justification | Preuve |
|---|---|---|---|---|
| Démarrage (`MainActivity`) | `LoadingBox` en dur pendant l'initialisation, aucune introduction | corrigé | initialisation locale en parallèle, hôte `StartupHost`, `onStop` libère le son | `MainActivity.kt`, `StartupScenarioTest` |
| Règle d'affichage | absente | ajouté | règle unique testée pour 8 déclencheurs | `SplashPolicy`, `SplashPolicyTest` (9 tests) |
| Animation | absente | ajouté | reflet 0,2 à 0,9 s en `SrcAtop` hors écran, lueur, aucune boucle, image fixe si animations à 0 | `SplashTimeline`, `SplashScreen.kt`, `SplashTimelineTest` (15) ; rendu non vu sur appareil |
| Son | fichier à la racine du module (`app/tayef_startup_v2.wav`), non utilisé | corrigé | déplacé (pas copié) dans `res/raw` ; `MediaPlayer`, focus atténuable, libération à l'arrêt | `AndroidStartupSound.kt`, `StartupSoundResourceTest` (6) ; audio réel non écouté |
| Séquence et idempotence | absente | ajouté | une lecture par affichage, aucune double navigation, Home sans rejeu | `StartupCoordinator`, `StartupCoordinatorTest` (30) |
| Rechargement complet | « Actualiser » seul | complété | `RefreshReason.FULL_RELOAD`, intro une fois, indicateur sobre, erreur + Réessayer, rien de supprimé | `FullReload`, `FullReloadTest` (8), Compte › « Tout recharger » |
| Réglage « Son au démarrage » | absent | ajouté | `AppSettings.startupSoundEnabled`, défaut activé | `AppSettingsTest` (+4), Compte |
| Écran système Android 12+ | thème `windowBackground` seul | complété | aplat `tayef_bg` + icône vide (`values-v31`) ; non supprimable | `SplashResourcesTest` ; aspect réel non vu |
| FR / AR / RTL | chaînes de l'intro absentes | complété | 7 chaînes FR + AR, aucun texte en dur dans `ui/splash/`, pas d'espacement de lettres en arabe | `SplashResourcesTest` (7), `SplashTimelineTest` ; arabe à faire relire |

## Conservé tel quel

`SessionStateManager`, `SessionPolicy`, `CatalogSync` (une valeur d'énumération ajoutée), navigation, restauration d'état, thème et ressources Tayef, `ic_tayef_logo` (réutilisé sans modification).

## Risques et limites

- Aucun test d'instrumentation : rendu Compose, synchronisation image / son et audio réels non vérifiés (pas d'appareil ni d'émulateur ici).
- Latence de sortie audio de la Xiaomi Box inconnue : le reflet pourrait précéder ou suivre le son de quelques dizaines de ms.
- La signature arabe « من إنشاء سيف سويلمي » (transcription du nom) est une proposition à relire.
- Une absence de 2 h ou plus au retour au premier plan renvoie à l'Accueil avec actualisation forcée, **sans** introduction (règle D20 : pas de splash à un retour d'arrière-plan) ; à ajuster si le propriétaire souhaite l'inverse.
- Lint : l'erreur `UnsafeOptInUsageError` de `PlayerTracks.kt` (code de la tranche « qualité vidéo ») a été corrigée ensuite par `@OptIn(UnstableApi::class)` ; dernier passage (`assembleDebug lintDebug`, code 0) : **0 erreur, 144 avertissements**.

## Prochaine action

Installer sur la Xiaomi Box et dérouler la checklist D20 (`TEST_REPORT.md`).

---

# Phase 13 — lecteur minimaliste, progression, sortie, continuité, actualisation, ordre LIVE (D13 à D19)

Mise à jour : 2026-11-14, ~01:10. Décisions : `ARCHITECTURE_DECISIONS.md` (ADR-13-01 à 13-09, 13-12 à 13-14). Règle : « fait » n'est écrit que s'il y a une commande, un code de sortie ou une observation sur appareil ; le reste est dit « non exécuté » ou « non prouvé ».

## P13.1 Contexte

- Reprise de l'application existante, jamais réécrite : inspection → mesure → réutilisation → correction → complément → vérification. Les écrans hérités (menu latéral, saisie système, textes français en dur) sont conservés ; ils relèvent des phases suivantes.
- **Dépôt partagé** : pendant cette tranche, trois autres sessions Copilot ont modifié le même dossier (renommage du package `com.iptvplayer.tv` → `fr.swisaif.tayef`, introduction animée D20, qualité vidéo du lecteur). Les résultats sont ceux de l'arbre fusionné ; le renommage a déplacé tous les fichiers pendant mes corrections, que j'ai réappliquées sur le nouvel arbre.
- Pas de dépôt Git ici : aucun historique ni diff ; les originaux fortement modifiés ont été sauvegardés hors dépôt pendant la session.

## P13.2 État par zone

| Zone | État observé | Décision | Justification | Preuve |
|---|---|---|---|---|
| Lecteur (D13) | Image seule ; barre à 4 contrôles (−10 s, lecture/pause, +30 s, Audio et sous-titres) à la demande, masquée après 5 s ; panneau « Audio et sous-titres › Autres réglages » (vitesse, format d'image, style des sous-titres, épisodes, favori, infos, minuteur de sommeil, lecture automatique) ; LIVE : liste rapide, saisie d'un numéro, dernière chaîne ; erreurs avec « Essayer l'autre format » ; aucune lecture automatique au retour ni à la restauration | **Corrigé / complété** | Maître 3.8 et 3.13. Niveau E livré ; niveau A : minuteur, repli décodeur (et qualité, autre tranche) livrés ; décalage des sous-titres, infos techniques, fréquence d'images **masqués, jamais simulés** | Observé sur Xiaomi Box (§P13.4) ; `PlayerControlsPolicyTest`, `ArabicTrackPolicyTest`, `PlayerKeyPolicyTest` |
| Progression et « regardé » (D14) | `ProgressRepository` clé `(sourceId, type, contentId)` ; seuil 92 % (80 à 99, réglable dans Compte) ; écritures toutes les 10 s, à la pause, au déplacement, à la fin, à la sortie, à `onStop` ; « Reprendre à … » (focus initial) et « Recommencer depuis le début » ; coche et fine barre sur les miniatures ; statut de série distinct ; durée annoncée par la source en repli | **Ajouté** | Maître 3.14 ; DataStore derrière l'interface (Room absent du catalogue de versions) | Observé sur Xiaomi Box ; `WatchedPolicyTest`, `ProgressTrackerTest`, `ProgressTrackerReviewTest`, `DurationHintTest`, `DataStoreProgressRepositoryTest`, `ProgressPipelineIntegrationTest` |
| Sortie (D15) | Fenêtre « Quitter Tayef ? », focus initial « Annuler », garde de 400 ms (temps monotone), Retour = Annuler, une seule instance, Home jamais intercepté ; Retour sur la connexion : fenêtre (ou Accueil si une source existe) | **Ajouté** | Maître 3.15 | Observé sur Xiaomi Box ; `ExitDialogControllerTest`, `ExitDialogMonotonicTest` |
| Continuité (D16) | `SessionSnapshot` sans secret (section, catégorie, défilement, focus, fiche) ; trois situations distinguées ; fiche validée par `SessionRestorer` ; lecteur jamais rouvert | **Ajouté** | Maître 3.16 | Observé : `am kill` puis relance = section, catégorie, focus et fiche restaurés, aucune lecture ; `SessionStateManagerTest`, `SessionRestorerTest`, `SelectedSnapshotTest` |
| Absence longue (D19) | Règle des 2 h par `SessionPolicy` (horloge injectable) à chaque démarrage à froid et `onStart` ; processus détruit puis rouvert avec décision `Fresh` : retour à l'Accueil | **Ajouté** | Maître 3.19 | `SessionPolicyTest` (1 h 59 min 59 s / 2 h 00 min 00 s / horloge reculée) ; **non exécuté sur appareil** (exige 2 h ou un changement d'heure) |
| Actualisation (D17) | Cache d'abord (mémoire puis disque), actualisation des métadonnées Live, Films, Séries en arrière-plan à chaque démarrage et retour au premier plan, une seule requête en vol, anti-rebond de 60 s, forcée au démarrage à froid / « Actualiser » / absence longue ; échec : cache conservé, information discrète, Réessayer | **Ajouté** | Maître 3.17 | Observé : bandeau d'actualisation au démarrage et après plus de 60 s en arrière-plan, absent avant 60 s ; `CatalogSyncTest`, `XtreamRepository*Test` |
| Ordre LIVE (D18) | `LiveCategoryRanking` : tunisiennes, beIN Sports, événements, autres ; noms et identifiants de la source conservés ; regroupement « Reprendre » marqué « Local » | **Ajouté** | Maître 3.18 | Observé : tunisiennes puis beIN Sports en tête ; `LiveCategoryRankingTest` |
| Dates et tri | `added` / `last_modified` / `parent_id` lus ; tri « ajouts récents », date relative issue de la source | **Corrigé** | Maître 3.3 et 3.17 | Observé (« Il y a 2 jours », ordre décroissant) ; `RecentSortTest`, `RelativeDateTest` |
| Suppression de la source | Confirmation explicite ; efface identifiants, catalogue (mémoire + disque), progression, favoris, instantané, file de lecture | **Corrigé** | Maître 6.4 | `XtreamRepositoryReviewTest` ; **non exécuté sur appareil** (effacerait la source du propriétaire) |
| Focus des listes | `Modifier.focusRestorer()` de Compose provoquait un arrêt de l'application ; remplacé par `safeFocusRestorer` | **Corrigé** (défaut préexistant trouvé sur appareil) | ADR-13-12 | 3 arrêts avant ; même scénario rejoué 4 fois après : aucun arrêt |
| Cache | Instantané mémoire + fichiers JSON par source et section, écriture atomique ; **Room non ajouté** | **Conservé** | Décision documentée ; à migrer (phase « données ») | §P13.5 |
| Build / tests | Wrapper Gradle 8.10.2 régénéré, versions inchangées ; 910 tests unitaires JVM, aucun test d'instrumentation | **Corrigé / ajouté** | ADR-13-09, maître 9 | §P13.3 |
| i18n | Tout le code de cette tranche utilise `strings.xml` (FR + AR) ; ~45 littéraux français hérités restent (Login, Compte, Recherche, Favoris, fiches, grilles) | **Complété en partie** | Phases 3 et 6 | Parité des clés vérifiée par la revue ; **arabe à faire relire** |
| Menu latéral, clavier système, bascule FR/AR, HTTP en clair, mot de passe en clair | Inchangés | **Hors tranche** | D2, D6, D11, sécurité | Non traité |

## P13.3 Commandes exécutées (racine du dépôt, `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT`)

| Commande | Code | Résultat |
|---|---|---|
| `.\gradlew.bat assembleDebug` (avant modifications) | 0 | construit en 48 s |
| `.\gradlew.bat lintDebug` (avant modifications, copie isolée) | 0 | 0 erreur, 176 avertissements |
| `.\gradlew.bat cleanTestDebugUnitTest testDebugUnitTest` | 0 | **910 tests, 0 échec, 0 erreur, 0 ignoré** (56 suites) |
| `.\gradlew.bat assembleDebug lintDebug` (arbre final) | 0 | **0 erreur, 144 avertissements** (97 `UnusedResources`, 39 `GradleDependency`, 3 `AndroidGradlePluginVersion`, 2 `MonochromeLauncherIcon`, 3 divers) |

Un passage de la suite complète a échoué une fois sur 910 (`ProgressPipelineIntegrationTest`, « fichier utilisé par un autre processus » : deux instances DataStore sur le même fichier, propre à Windows) ; la classe a ensuite réussi trois fois de suite, puis la suite complète. À durcir si cela se reproduit.

## P13.4 Vérifications sur Xiaomi Box (observées le 2026-11-14, build `com.iptvplayer.tv` de 00:07, avant le renommage ; `MiTV-AFMU0`, Android 14)

| Contrôle | Résultat |
|---|---|
| Mise à jour de l'application déjà installée (`install -r`), source déjà enregistrée | **Réussi** : l'Accueil s'ouvre sans nouvelle connexion |
| LIVE : ordre des catégories | **Réussi** : tunisiennes puis beIN Sports |
| Retour à la racine | **Réussi** : « Quitter Tayef ? », focus sur « Annuler » ; Retour ferme la fenêtre |
| Touche Home | **Réussi** : le lanceur s'affiche ; relance : même écran |
| Retour au premier plan après 6 s / après 70 s | **Réussi** : aucune actualisation / bandeau d'actualisation |
| Mort du processus puis relance, fiche ouverte | **Réussi** : fiche rouverte, aucune lecture |
| Mort du processus puis relance, section Films | **Réussi** : même catégorie, focus restauré |
| Lecteur : image seule, barre à 4 contrôles, masquage | **Réussi** (barre masquée avant 7 s) |
| Panneau « Audio et sous-titres » | **Réussi** : « Arabe » en tête et sélectionné par défaut quand la source l'annonce |
| Progression : sauts, sortie, fiche | **Réussi** : « Reprendre à 02:39 » (focus initial) et « Recommencer depuis le début » |
| Miniatures | **Réussi** : indicateur « commencé » (description accessible « Commencé, reprise à … ») |
| Défaut : arrêt de l'application en revenant dans une liste | **Corrigé** puis **rejoué 4 fois sans arrêt** (ADR-13-12) |

**Non exécuté sur appareil** : règle des 2 h, échec réseau en mode avion, arabe en RTL réel, repère « ST AR », épisodes et « Épisode suivant », zapping LIVE et saisie d'un numéro, lisibilité à 3 m, comportement sous faible mémoire, **build final `fr.swisaif.tayef`** (installé par une autre session, non testé par moi).

Pendant les essais : volume remis à son état initial (9/15, son rétabli), fichiers temporaires de l'appareil supprimés, progression de test effacée (fichier `progress.preferences_pb` de l'ancienne application ; identifiants non touchés).

## P13.5 Mesures et risques observés

- **Mémoire** : appareil à 2 Go ; les catalogues de la source de test pèsent des dizaines de Mo en JSON (Films le plus lourd). Pendant une actualisation, le tas Java a atteint 242 Mo sur 243 Mo ; PSS ~270 Mo après affichage de Films. Aucun dépassement observé sur trois actualisations complètes, mais la marge est faible.
- **Temps** : première actualisation complète ~90 s ; premier affichage après redémarrage du processus : plusieurs secondes (lecture du cache Films), écran « Chargement… » pendant ce temps.
- **Interface héritée** : le rail latéral réduit recouvre les premiers caractères de la colonne de catégories (« NETFLIX » se lit « FLIX »). Défaut préexistant (marge `ContentStart = 24 dp` pour un rail de 80 dp) ; disparaît avec la navigation sans menu latéral (D2/D3), non corrigé ici.
- Un index en base (Room) est la cible naturelle pour une source de plus de 100 000 films.

## P13.6 Revue indépendante

Agent `independent-reviewer`, lecture seule : aucun défaut bloquant prouvé ; **3 majeurs, 15 mineurs, 6 informations**. Majeurs 1 à 3 et mineurs 4, 5, 7 à 12, 14 à 17 et 23 corrigés ; restent ouverts et documentés : 6 (favoris non indexés par source), 13 (littéraux hérités), 19 à 22 et 24. Détail : ADR-13-14. Les corrections ont été vérifiées par commande (§P13.3) ; la revue n'a pas été refaite après correction.

## P13.7 Risques et blocages

1. **Plusieurs sessions modifient le même dossier** : conflits de fichiers possibles ; aucun historique Git pour récupérer une perte.
2. **Application de l'appareil** : `fr.swisaif.tayef` (nouvelle) et `com.iptvplayer.tv` (ancienne, avec les données de la source) coexistent ; l'ancienne est à désinstaller une fois la nouvelle validée (aucune migration de données entre packages).
3. **Mémoire** et **temps de démarrage** sur boîtier 2 Go (§P13.5).
4. **Sécurité héritée** : mot de passe en clair dans DataStore, `usesCleartextTraffic="true"` : phases sécurité.
5. **Confidentialité de la session** : lors d'un diagnostic, ma sortie a affiché une fois le nom d'utilisateur de la source (écran Compte) ; il figure dans le journal local de la session Copilot, pas dans le dépôt. Aucun mot de passe ni adresse de serveur n'a été affiché ; les captures et extraits d'écran des essais ont été supprimés.
6. Décisions produit non tranchées : conservation de l'historique à la suppression de la source ; validation juridique du nom Tayef.

## P13.8 Prochaine étape exacte

1. Réinstaller le build `fr.swisaif.tayef` fusionné sur la Xiaomi Box, se connecter, puis dérouler la checklist de `TEST_REPORT.md` (section « Phase 13 »), en commençant par la règle des 2 h et l'échec réseau en mode avion.
2. Mesurer le tas et le temps de premier affichage avec la source de test ; décider de la migration Room (phase « données »).
3. Faire relire les chaînes arabes, puis extraire les littéraux français hérités (phase i18n).

---

# Tranche 15 — fenêtre de préparation du démarrage, 4 s au plus (D20, ajustement)

Mise à jour : 2026-11-14. Décision : `ARCHITECTURE_DECISIONS.md` ADR-15-01. Preuves : `TEST_REPORT.md` (section « Tranche 15 »). Règle : « fait » seulement avec une commande ou un test cité ; le rendu et la durée sur la Xiaomi Box sont **non exécutés**.

| Zone | État observé avant | Décision | Justification | Preuve |
|---|---|---|---|---|
| Durée du splash | introduction de 2 s puis application, que les données soient prêtes ou non | ajouté | fenêtre de préparation `SplashTimeline.PREPARATION_WINDOW_MS` = 4 000 ms depuis le début de l'introduction ; sortie dès les données utiles prêtes (jamais 4 s « pour rien ») | `SplashTimelineTest`, `SplashScreen.kt`, `StartupHost.kt` |
| Chargement | `sync.request` lancé après la décision, sans suivi ni priorité de section | complété | `StartupPreparation.start` : demande immédiate (temps virtuel 0, aucun délai), section de l'écran à afficher d'abord (`StartupPriority` : section restaurée, sinon dernière section, sinon LIVE), suivi hors thread principal | `StartupPreparationTest`, `CatalogSyncTest` (priorité), `MainActivity.kt` |
| Données utiles | non définies | ajouté | `XtreamRepository.hasUsableData` : cache complet ou catégories + premiers éléments de la section prioritaire ; jamais tout le catalogue ; deux lectures locales bornées | `XtreamRepositoryStoreTest` (4 nouveaux tests) |
| Logo après l'animation | fondu de sortie à 1,75–2 s puis application | corrigé | fondu propre à l'intro supprimé : logo fixe (`SplashTimeline.settled`) tant que le chargement continue, indicateur discret en bas ; fondu vers l'application par l'hôte (`HANDOFF_MS`) | `SplashTimelineTest`, `SplashScreen.kt`, `StartupHost.kt` ; rendu non vu sur appareil |
| 4 s sans donnée | — | ajouté | écran de chargement sobre (`WaitingForData`) avec « Ouvrir quand même » ; la synchronisation continue, une seule en vol | `StartupPreparationTest` |
| Aucune donnée, échec | — | ajouté | erreur (`DataUnavailable`, message réseau ou refus de la source) + « Réessayer » (une demande forcée, nouvelle fenêtre, ni intro ni son) + « Ouvrir quand même » ; source et cache jamais supprimés | `StartupPreparationTest` |
| Son et traversée | une seule fois (D20) | conservé | `tayef_startup_v2.wav` inchangé ; aucune seconde lecture ni traversée (Préparation, Réessayer, recréation) | `StartupPreparationTest`, `StartupCoordinatorTest` |
| Restauration, retour d'arrière-plan, actualisation automatique | aucun splash | conservé | `SplashPolicy` inchangée ; aucun suivi de préparation dans ces cas | `StartupPreparationTest` (restauration, retour, actualisation) |
| FR / AR | 7 chaînes de l'intro | complété | 5 chaînes FR + AR ajoutées ; aucun texte en dur | `SplashResourcesTest` ; arabe à faire relire |
| Code non bloquant | — | contrôlé | aucun `Thread.sleep` ni `runBlocking` dans `domain/splash`, `ui/splash`, `MainActivity` ; l'attente de fin de fenêtre est un `delay` suspendu | `StartupPreparationTest` (analyse du code source) |

## Limites et risques (cette tranche)

- **Ne remplace pas** les corrections de plantages, de synchronisations multiples et de mémoire : aucune requête ni synchronisation ajoutée, sections toujours l'une après l'autre.
- **L'erreur « Réessayer » arrive à la fin de la passe de synchronisation** (les trois sections), pas dès l'échec de la section prioritaire : `CatalogSync` rattache une demande forcée à une passe forcée en cours (test existant), un Réessayer plus précoce n'aurait aucun effet. Avec un réseau muet (connexion 15 s, lecture 90 s par requête), l'écran de chargement sobre peut durer ; « Ouvrir quand même » reste disponible.
- **Une source dont la section prioritaire est vide et dont une autre section échoue** affiche l'erreur (échec de la passe) alors que l'application pourrait s'ouvrir : cas rare, « Ouvrir quand même » le couvre.
- **Retour** pendant la préparation, le chargement sobre ou l'erreur ouvre l'application (où vit la confirmation « Quitter Tayef ? ») au lieu de quitter ; sur l'écran d'erreur d'initialisation locale (hérité), Retour garde son comportement d'origine.
- **Non mesuré** : durées réelles sur la Xiaomi Box, aspect du logo fixe et de l'indicateur à 3 m, arabe / RTL à l'écran, latence réelle de la base Room au premier affichage. **Non exécuté** : tout test d'instrumentation.
- **Dépôt partagé** : pendant cette tranche, une autre session a modifié le lecteur (`PlayerScreen`, `PlayerChrome`, `PlayerKeyPolicy`…) : la compilation a échoué un moment hors de mon périmètre, puis est revenue ; les rapports de test de Gradle sont écrasés par les exécutions concurrentes (les chiffres cités sont ceux d'une exécution copiée aussitôt).

## Prochaine action

Installer sur la Xiaomi Box et dérouler la checklist « Tranche 15 » de `TEST_REPORT.md` (cache disponible, premier lancement sans cache, réseau lent, mode avion, restauration après `am kill`).

---

# Tranche 17 — miniatures des cartes de catégories

Mise à jour : 2026-11-14. Décision : `ARCHITECTURE_DECISIONS.md` ADR-17-01. Preuves : `TEST_REPORT.md` (section « Tranche 17 »). Règle : « fait » seulement avec une commande ou un test cité ; le rendu sur la Xiaomi Box est **non exécuté**.

| Zone | État observé avant | Décision | Justification | Preuve |
|---|---|---|---|---|
| Cartes de catégories / sous-catégories / regroupements | icône dossier seule (`CategoryCard`) | complété | miniature = image de l'élément illustré **le mieux noté**, puis **le plus récent** (chaînes LIVE sans note : le plus récent) ; regroupement : meilleur de ses sous-catégories ; aucune image : icône conservée | `CategoryCoverTest`, `CategoriesViewModelCoversTest` |
| Règle de choix | — | ajouté | `domain/catalog/CategoryCover` (note tolérante « 7,5 », « 8/10 », non noté = 0 ; date absente en dernier ; ordre de la source) | `CategoryCoverTest` |
| Lecture | — | ajouté | `CatalogStore.categoryCovers`, `CatalogDao.bestCover` : une requête indexée par catégorie, un seul candidat remonte, schéma Room **inchangé** | `RoomCatalogStoreTest` (2 nouveaux dont comparaison SQL / domaine), `XtreamRepositoryStoreTest` (2 nouveaux) |
| Affichage | — | ajouté | cartes publiées d'abord, miniatures ensuite (aucun retard, aucun clignotement) ; un échec de lecture n'enlève aucune carte ; zone 120 × 180 réservée (pas de décalage), icône tant que l'image n'est pas là | `CategoriesViewModelCoversTest` ; rendu non vu sur appareil |
| Texte, focus, dimensions | — | conservé | aucune chaîne nouvelle, focus / taille / ordre / repère « Local » inchangés ; image décorative | revue du code |

## Limites et risques (cette tranche)

- **Interprétation** de « dernier élément mieux noté » : note d'abord, ajout récent ensuite (ADR-17-01) ; à confirmer par le propriétaire si l'ordre inverse était voulu (une ligne dans `CategoryCover.ORDER` et dans `CatalogDao.bestCover`).
- **Non mesuré** : coût de lecture des miniatures sur le catalogue réel (une requête par catégorie affichée ; plusieurs centaines pour LIVE), rendu et lisibilité à 3 m, logos sombres sur fond sombre, mémoire d'images sur le boîtier de 2 Go. **Non exécuté** : tout test d'instrumentation.
- **Dépôt partagé** : d'autres sessions compilent dans le même dossier ; deux de mes premiers builds ont échoué (cache KSP et classes Kotlin supprimés par un build concurrent), puis la vérification a été refaite sur une **copie isolée** du projet.

## Prochaine action

Installer sur la Xiaomi Box et vérifier : miniatures des cartes Films / Séries / LIVE (racine et sous-niveaux), icône conservée quand aucune image, absence de lenteur à l'ouverture d'une section de plusieurs centaines de catégories.


---

# Tranche 16 — télécommande et focus : Direct, Films et Séries, Recherche (2026-11-14)

Décision et causes : `ARCHITECTURE_DECISIONS.md` ADR-16-01. Preuves : `TEST_REPORT.md` (section « Tranche 16 »). Checklist appareil : `REMOTE_VALIDATION_CHECKLIST.md` (**aucune ligne exécutée sur la Xiaomi Box** : appareil non accessible). Règle : « fait » seulement avec un test ou une commande cités.

| Zone | État observé avant (cause réelle) | Décision | Preuve |
|---|---|---|---|
| Direct : OK | la barre du direct portait lecture/pause, qui reprenait le focus à la fermeture de la liste et consommait OK | bannière sans aucun élément focalisable ; OK et ◀ ouvrent toujours la liste ; ▶ bannière puis « Audio et sous-titres » ; liste fermée = image seule | `PlayerKeyPolicyTest`, `PlayerKeyRouterTest`, `PlayerInputUiTest` (`live_*`) |
| Direct : un appui = une action | relâchement et répétitions atteignaient la chaîne focalisée, ou rouvraient la liste | `PlayerKeyRouter` en tête de chaîne : appui traité absorbe répétitions et relâchement ; répétition d'un appui non traité sans effet | `PlayerKeyRouterTest`, `PlayerInputUiTest` (`live_a_held_ok_*`, `live_ok_selects_*`) |
| Direct : Retour, lecture | Retour fermait la liste puis réaffichait la bannière (3 appuis pour sortir) ; plus de bouton pour reprendre après l'arrière-plan | Retour ferme la liste seule ; choisir la chaîne en cours reprend la lecture | `PlayerInputUiTest` (`live_back_*`), `PlayerSurfacesTest` |
| Film et série : accès aux paramètres | focus toujours sur lecture/pause après un panneau ; OK sur barre masquée basculait la lecture ; focus perdu sur l'image barre visible sans récupération | OK affiche les contrôles (focus lecture/pause) ; OK active le bouton focalisé ; retour au bouton d'origine ; récupération du focus par la première touche ; réglages : retour sur la ligne d'origine ; barre composée seulement visible | `PlayerInputUiTest` (`movie_*`), `PlayerSurfacesTest` |
| Événements | gestionnaires concurrents (`onPreviewKeyEvent`, `onKeyEvent`, boutons), demandes de focus silencieuses et répétées | priorité modale → panneau → contrôles → image (`PlayerSurface`) ; une demande de focus par changement de surface (`requestFocusWhenReady`, 4 images au plus) ; Home, volume, muet jamais consommés ; une action par appui (sauf ⏪ ⏩) | `PlayerSurfacesTest`, `PlayerKeyRouterTest` |
| Recherche : retour | le champ reprenait le focus (et son clavier) à chaque entrée sur l'écran ; état relancé après 5 s d'absence (résultats vidés, carte focalisée supprimée) | état conservé par le ViewModel ; résultat focalisé, défilement vertical et par rangée restaurés ; champ focalisé seulement à la première entrée ou si le résultat a disparu ; clavier masqué avant l'ouverture | `SearchRestoreTest`, `SearchFocusUiTest` |
| Recherche : champ de saisie | **le champ d'une seule ligne gardait le focus** : ▲ ▼ ne le quittaient pas (relevé par un test d'interface avant correction) ; vaut aussi pour les champs de connexion | `TvTextField` : ▲ ▼ déplacent le focus hors du champ | `SearchFocusUiTest › the_d_pad_leaves_the_search_field…` ; les champs de `LoginScreen` n'ont pas de test d'interface |
| Recherche : OK, mises à jour | OK répété empilait deux fiches ou deux lecteurs ; la progression reprenait le focus sur la fiche d'un film | navigation ignorée pendant la transition et sans doublon au sommet de la pile ; résultats précédents gardés pendant une nouvelle requête ; la fiche ne reprend le focus que s'il n'est nulle part | `SearchFocusUiTest` ; `AppNavHost` et `MovieDetailScreen` : **sans test automatisé** (garde de navigation et fiche : vérifiés à la lecture du code, à valider sur l'appareil) |

## Écarts à valider avec le propriétaire (maître 3.8 et 3.13)

- **Direct** : le bouton « Audio et sous-titres » de la barre du direct est retiré (il retenait OK) ; le geste devient ▶ puis ▶ (bannière, puis panneau) ou la touche Menu. Un rappel des deux gestes est affiché dans la bannière (`player_live_hint`, FR + AR, **arabe à faire relire**).
- **Film et série** : OK sur contrôles masqués affiche les contrôles au lieu de basculer lecture/pause (les touches média Lecture/Pause restent directes).
- **Reporté** : `TvKeyboard` (clavier de l'application) : la saisie de recherche reste celle du système ; aucun changement de la liste des chaînes du lecteur (la file reste la catégorie en cours).

## Limites et risques (cette tranche)

- **Non exécuté** : tout test d'instrumentation ; la touche Home, le volume, le timing réel de la télécommande Xiaomi, le rendu RTL et le clavier système réel ne sont vérifiés que par lecture du code. Les tests d'interface JVM (Robolectric) rejouent des événements de touche synthétiques : ils ne prouvent pas le comportement du firmware de la Xiaomi Box.
- **`launchSingleTop` + garde `RESUMED`** : un OK dans les ~150 ms qui suivent un retour est ignoré (volontaire) ; à surveiller sur l'appareil si une action légitime semblait perdue.
- **Dépôt partagé** : des builds Gradle concurrents d'une autre session ont déjà corrompu un `compileDebugKotlin` (fichier de classes supprimé pendant ma compilation) ; les exécutions citées sont celles qui sont allées au bout.

## Prochaine action (tranche 16)

Dérouler `REMOTE_VALIDATION_CHECKLIST.md` sur la Xiaomi Box (FR puis AR), en commençant par « Direct » (§1) et « Recherche » (§3), puis noter chaque ligne ✅ ou ❌.

---

# Tranche 18 — favoris et historique par menu d'appui long (D21, 2026-11-14)

Décision : `ARCHITECTURE_DECISIONS.md` ADR-18-01. Spécification : maître 3.21. Preuves : `TEST_REPORT.md` (section « Tranche 18 »). Checklist appareil : `REMOTE_VALIDATION_CHECKLIST.md` §5 (**aucune ligne exécutée sur la Xiaomi Box**). Règle : « fait » seulement avec un test ou une commande cités.

| Zone | État observé avant | Décision | Preuve |
|---|---|---|---|
| Appui long sur une carte ou une ligne | basculait aussitôt le favori, sans menu ni garde | **Corrigé** : menu compact (`ContentContextMenu`, fenêtre `DesignDialog`), appui court inchangé, un seul menu par maintien | `ContentCardLongPressUiTest` (7), `ContextMenuUiTest` (15), `SearchFavoritesUiTest` (9), `PlayerInputUiTest` (Live) |
| Relâchement de l'appui d'ouverture | risque : un composant TV clique au relâchement | **Ajouté** : `LongPressReleaseGuard` (répétitions et relâchement absorbés par le menu) | `LongPressReleaseGuardTest` (6), `ContextMenuUiTest` |
| Historique | **aucune liste dédiée** : « Continuer la lecture » et « Reprendre » calculés à trois endroits | **Complété** : `WatchHistory` (source unique) + marques de retrait `HistoryRepository` ; retrait sans toucher progression, statut « regardé », favoris, autres épisodes ; réapparition seulement après une nouvelle lecture ; annulation 7 s ; état vide ; focus voisin | `WatchHistoryTest` (12), `DataStoreHistoryRepositoryTest` (10), `HistoryListViewModelTest` (11, dont plusieurs pages) |
| Favoris | clé `TYPE:id` sans source, liste globale, bascule non idempotente, état relu par chaque écran | **Corrigé** : `FavoriteKey(sourceId, type, id)`, écritures idempotentes, adoption des favoris hérités, état partagé `AppContainer.favoriteKeys` | `DataStoreFavoritesRepositoryTest` (12), `LibraryActionsTest` (6) |
| Icône de favori | étoile (cartes héritées), cœur vide (cartes v3) | **Corrigé** : `FavoriteBadge` (cœur plein) dans le coin « fin », sans toucher coche, barre ni `ST AR` ; ajoutée aux lignes de chaînes, à la liste du lecteur et à l'historique | `FavoritesLocaleUiTest` (FR / AR RTL), `FocusTargetUiTest` |
| Fiches film et série | bouton à étoile, libellés codés en dur | **Corrigé** : cœur vide / plein, libellés en ressources FR + AR, état réel lu dans la liste partagée ; aucune fiche de chaîne créée | `FavoritesLocaleUiTest` ; fiches : pas de test d'interface d'écran complet |
| Lecteur LIVE | OK sur l'image ouvre la liste | **Conservé** (routeur non modifié) ; menu sur une chaîne de la liste, lecture continue derrière | `PlayerInputUiTest` (`live_ok_*`, `live_a_held_ok_on_a_channel_opens_its_menu…`) |
| Focus | restauration par écran, voisin seulement sur actualisation | **Complété** : `FocusTarget`, voisin après retrait (Accueil, résultats), origine après fermeture, liste vide | `FocusTargetUiTest` (7), `HistoryListViewModelTest` ; Accueil (`PendingFocus`) : sans test d'écran complet |
| Données | — | favoris et marques en DataStore, hors catalogue : une actualisation Room ne les touche pas ; suppression de la source et « Effacer la progression » les effacent | `DataStoreHistoryRepositoryTest`, revue du code `AppContainer.deleteSource` |
| FR / AR / RTL | libellés français en dur dans la recherche, les fiches et l'icône | **Complété** : 6 chaînes FR + AR (`menu_history_remove`, `action_favorite_remove`, `history_removed_message`, `history_empty`, `favorite_description`, `context_menu_description`), `live_list_hint` mise à jour ; arabe **à faire relire** | `FavoritesMenuResourcesTest` (6), `FavoritesLocaleUiTest` |

## Limites et risques (cette tranche)

- **Non exécuté sur appareil** : appui long réel de la télécommande Xiaomi, relâchement reçu par la carte quand la fenêtre du menu prend le focus (hypothèse Android documentée dans ADR-18-01 : si elle est fausse, le premier appui court suivant pourrait être avalé), rendu et lisibilité à 3 m, RTL. Les tests JVM rejouent des événements synthétiques.
- **Interprétation** : « historique » = « Continuer la lecture » et « Reprendre » (contenus commencés). Une liste d'historique complète (contenus terminés compris) n'existe pas ; à confirmer.
- **Annuler le retrait** : l'information de 7 s ne prend pas le focus (il reste sur le voisin) ; elle s'atteint avec ▼ (ou prend le focus si la liste est vide). À valider sur l'appareil.
- **Pagination** : Room n'est lu que par pages manuelles (pas de Paging 3 dans ce dépôt) ; testé avec plusieurs pages chargées.
- **Écran Favoris hérité** (`FavoritesScreen`) : toujours non routé ; seulement adapté à la nouvelle API (appui long = retrait direct, sans menu). À supprimer ou à relier avec la phase « données ».
- **Dépôt partagé** : un autre dossier de travail (`tayef-verify`) et d'autres sessions Gradle tournent sur la machine ; les builds de cette tranche ont été lancés depuis le dossier du dépôt.
- **État de l'arbre à la fin de ma session (à traiter en premier)** : une autre session fait évoluer l'Accueil et la navigation par-dessus ma tranche (`HomeViewModel` : `EpisodeLabel`, épisode à reprendre ou suivant ; `ui/browse/BrowseScreen.kt`) et a **retiré `domain/history/WatchHistory.kt`** (probablement pour le remplacer par une version étendue de `HistoryEntry`) : le code principal ne compile plus tant que ce fichier n'est pas restauré ; deux ressources utilisées par ses écrans (`meta_separator`, `detail_partial_info`) manquent encore. Mon dernier build complet réussi (compilation, `assembleDebug`, `lintDebug`, test de favoris) date d'**avant** ces changements ; `WatchHistoryTest` décrit l'API que j'ai livrée (`WatchHistory.entries`, `isVisible`, `HistoryEntry.{key,record,lastWatchedAt}`) et doit rester vert avec la version étendue.
- Les agents `codebase-analyst` et `independent-reviewer` n'avaient **aucun outil** dans cette session : aucune revue indépendante n'a pu être menée ; relecture faite par moi, à refaire par `independent-reviewer` quand ses outils seront disponibles (phase 11).

## Prochaine action

Installer sur la Xiaomi Box et dérouler `REMOTE_VALIDATION_CHECKLIST.md` §5 (FR puis AR), puis faire relire les chaînes arabes.

---

# Tranche 19 — performances, navigation par grands groupes, recherche locale indexée (D22, 2026-11-14)

Décisions : `ARCHITECTURE_DECISIONS.md` ADR-19-01 à 19-08. Preuves : `TEST_REPORT.md` (section « Tranche 19 »). Checklist appareil : `REMOTE_VALIDATION_CHECKLIST.md` §6 (**aucune ligne exécutée sur la Xiaomi Box** : appareil non accessible). Règle : « fait » seulement avec un test ou une commande cités ; aucune mesure d'appareil n'est inventée.

## Causes : confirmées ou hypothèses

| Symptôme | Constat | Statut | Preuve |
|---|---|---|---|
| Texte noir sur fond bleu sombre | `LocalContentColor` de tv-material 1.0.0 = `Color.Black` par défaut ; `MaterialTheme` ne le fournit pas ; tout `Text` / `Icon` hors `Surface` sans couleur explicite était noir | **Cause confirmée** (désassemblage + exécution) | `ThemeContrastTest` (7), dont une garde qui relit la valeur par défaut noire |
| Recherche lente | 4 requêtes SQL par saisie et par type, dont `LIKE '%texte%'` (parcours de la section) pour « début de mot » et « sous-chaîne » | **Confirmée par lecture du code** (`CatalogDao.searchLike`, supprimé) ; durée « avant » **non mesurée** (le chemin a été remplacé dans la même tranche) | `RoomCatalogStoreTest`, mesure « après » ci-dessous |
| Chargement : mémoire | tas Java à 242 Mo / 243 Mo pendant une actualisation, **mesuré avant la migration vers Room** (P13.5, appareil de 2 Go) ; depuis : analyse en flux par lots de 500 et écriture Room (déjà en place avant cette tranche) | **Mesure ancienne ; correction existante ; non remesurée** après | `XtreamApi.streamList`, `RoomCatalogStore` ; **à remesurer sur la Xiaomi Box** |
| Crashs au chargement | arrêts de l'application : `Modifier.focusRestorer()` (3 arrêts relevés sur appareil, corrigé : ADR-13-12). **Aucune trace** d'ANR, d'OOM ou d'exception de chargement n'existe dans les dossiers de test, de rapports ni de documentation | **Aucune autre cause confirmée** : toute autre cause serait une hypothèse, non présentée comme telle | `IMPLEMENTATION_STATUS.md` P13.4, ADR-13-12 |
| Liste de zapping du Direct | `liveStreams(Int.MAX_VALUE)` : toute une catégorie (« Toutes les chaînes » aurait chargé tout le Direct) | **Corrigé** : éléments déjà chargés de la liste (≤ 400) | `BrowseScreen`, ADR-19-06 |
| Images | cache mémoire de Coil à 25 %, bitmaps 32 bits | **Réduit** : 12 %, RGB565 | `TayefApp` ; effet **non mesuré** |

Distinctions demandées : **crash avec exception** (`focusRestorer`, corrigé), **ANR** (aucune trace), **manque de mémoire** (mesure ancienne près de la limite), **mort du processus par Android** (restauration observée sur appareil avant cette tranche), **lenteur réseau** (première actualisation complète ≈ 90 s, relevée avant cette tranche).

## État par zone

| Zone | État observé avant | Décision | Preuve |
|---|---|---|---|
| Thème et lisibilité | texte noir hors `Surface` ; couleurs d'état dispersées | **Corrigé** : `LocalContentColor` fourni, rôles `FocusRing` / `SelectedContainer` / `OnSelected` / `Disabled`, contrastes testés | `ThemeContrastTest` |
| Base Room | v1 : index de catégorie seul, `REPLACE`, pas de plein texte | **Complété** : v2 (index d'ordre, variantes, FTS4), `@Upsert`, migration 1 → 2 non destructive | `TayefMigrationTest` (3), `RoomCatalogStoreTest` (20), `CatalogSqlTest` (7) |
| Recherche | niveaux exact / préfixe / mot / sous-chaîne (`LIKE`) | **Remplacée** : FTS4 + pertinence SQL + approximatif borné (300 candidats) + périmètre groupe ou catalogue + indication « catalogue incomplet » | `XtreamRepositoryStoreTest`, `FuzzyMatcherTest` (5), `SearchFocusUiTest`, `SearchRestoreTest` |
| Pagination | pages manuelles `LIMIT / OFFSET` dans trois ViewModels | **Remplacée** pour les catalogues : Paging 3 (`CatalogPagingSource`, 40 / 80 / 10, emplacements) ; `ResultsScreen` (Reprendre) garde la pagination manuelle | `CatalogPagingSourceTest` (9) |
| Synchronisation | une opération en vol, échec global | **Complétée** : échec par section, « Réessayer » ciblé, rattachement à l'opération en cours | `CatalogSyncSectionTest` (5), `CatalogSyncTest` (38) |
| Navigation Films / Séries | Catégories → Sous-catégories → Résultats | **Remplacée** par `BrowseScreen` : Séries · Aflem 3arabi · Autres catégories, filtres Langue ≠ Plateforme | `CatalogLayoutBuilderTest` (13), `BrowseSelectionTest` (12), `BrowseViewModelTest`, `BrowseComponentsUiTest` |
| Navigation Direct | liste de catégories ordonnée (D18) puis chaînes | **Remplacée** : 7 groupes, filtres Pays / Compétition / Langue / Thème, variantes regroupées, Favoris, Récentes | idem + `ChannelVariantsTest` (5), `RecentChannelsStoreTest` (4) |
| Recherche et filtres accessibles | recherche seulement dans la barre supérieure | **Ajouté** : barre Rechercher · Filtres · Favoris · Récentes / Reprendre sur chaque catalogue, périmètre affiché, filtres actifs visibles, Réinitialiser | `BrowseComponentsUiTest` |
| Splash et restauration | conformes (tranche 15) | **Conservés** ; la restauration enregistre groupe et filtres (`local:browse:…`) | `StartupPreparationTest`, `BrowseViewModelTest` |
| Lecteur : listes et menus | corrigés en tranche 16 | **Conservés** ; zapping borné | `PlayerInputUiTest` |
| Build | `release` seule | **Ajouté** : variante `optimized` (R8) ; `release` inchangée | ADR-19-07 ; **non validée sur appareil** |

## Règles de classement (exemples sur catégories fictives)

- **Films** : « AR | Action », « أفلام عربية », « ARABIC MOVIES 4K », « Comédie AR » → *Aflem 3arabi* ; « Foreign Movies Arabic Subtitles », « Films anglais sous-titrés arabe », « Films tunisiens », « Arabesque », « Film ar sable » → *Autres catégories* (sous-titres et pays seuls écartés, jeton entier, code seulement en bord de nom). *Autres catégories* garde aussi les contenus sans catégorie ou d'une catégorie inconnue.
- **Séries** : « NETFLIX | EN » → langue Anglais / International **et** plateforme Netflix (dimensions distinctes) ; « Apple TV+ | EN » → Anglais **et** Apple TV+ ; « FR | Séries », « NETFLIX FR » → Français ; « Séries Turques TR » → Turc ; « Divers » → reste dans « Toutes ». Aucune plateforme n'est déduite d'un titre.
- **Direct** : « TUNISIE | Nationales », « Tunisia Sport » → Tunisie / Maghreb (tunisiennes d'abord) ; « ALGÉRIE », « MAROC | Chaînes » → Maghreb (filtre Pays) ; « BEIN SPORTS FR / AR » → beIN Sports (filtre Langue car ≥ 2 langues) ; « Coupe du Monde 2026 », « Ligue des Champions », « SPORT | Divers » → Sport et événements (filtre Compétition) ; « NEWS | Actualités » → Actualités ; « Cinéma FR » → Cinéma ; « Documentaires », « Kids | Jeunesse » → Documentaires et jeunesse (filtre Thème) ; « Radio » → seulement « Toutes les chaînes ».
- **Variantes** : « TF1 », « TF1 HD », « TF1 FHD » (même catégorie) → une entrée « 3 versions » ; « beIN Sports 1 » ≠ « beIN Sports 2 » ; « TF1 » ≠ « TF1 Séries Films » ; même nom dans deux catégories : jamais regroupé ; « HD » seul : aucune famille.

## Mesures

| Mesure | Résultat | Réserve |
|---|---|---|
| Recherche locale plein texte, 12 000 titres, 60 résultats | **21 ms** (JVM Robolectric, SQLite du poste, `RoomCatalogStoreTest`) | **pas la Xiaomi Box** ; un seul essai ; avant : non mesuré |
| Requêtes réseau pour changer de groupe, de filtre, de sous-ensemble | **0** (test) | `BrowseViewModelTest` |
| Actualisations en vol | **1** au plus, dont les demandes concurrentes s'attachent (test) | `CatalogSyncTest`, `CatalogSyncSectionTest` |
| Délai avant première interaction, durée réseau / analyse / écriture, mémoire maximale, fluidité du défilement | **non mesuré** | appareil indisponible ; relevés prévus : `REMOTE_VALIDATION_CHECKLIST.md` §6 |

## Limites de l'API Xtream constatées

Pas de pagination serveur (une réponse complète par section) ; pas de recherche distante ; la liste ne fournit ni année de sortie, ni genre, ni langue, ni plateforme, ni qualité fiable : tout cela vient **du nom de la catégorie** (règles centralisées) ; la date d'ajout (`added`) n'est pas l'année de sortie ; la hiérarchie `parent_id` n'est plus utilisée à l'écran (les groupes sont dérivés des noms).

## Limites et blocages

- **Non exécuté sur appareil** : tout le rendu (grille, liste, panneau de filtres, 3 m, RTL), le focus réel, la touche Home, les mesures, la variante `optimized` (R8 : un défaut de règles se verrait seulement à l'exécution), la migration sur une base réelle.
- **Pas encore fait** : recherche et filtres **dans la liste de chaînes du lecteur** (consigne § 10 « Recherche et filtres accessibles depuis la liste ») : la liste rapide du lecteur reste la liste affichée, sans champ de recherche ; Baseline Profiles ; clavier `TvKeyboard` (la saisie reste le clavier système) ; police embarquée (aucune police sous licence vérifiée dans le dépôt) ; extraction des ~45 littéraux français hérités.
- **Code hérité conservé** : `CategoriesViewModel` (+ test des miniatures) et `CatalogViewModel` ne sont plus liés à la navigation des catalogues ; `CategoriesViewModel.RESUME_ID` et le décompte de « Reprendre » sont encore utilisés par `HistoryListViewModelTest` (autre session) ; à supprimer avec ses tests quand cette dépendance disparaît.
- **Arabe** : toutes les nouvelles chaînes FR ont leur version AR, **à faire relire** (« Aflem 3arabi / أفلام عربية » est le libellé demandé en français).
- **Dépôt partagé** : une autre session a modifié le même dossier pendant la tranche (favoris et historique, puis « à suivre » / historique de recherche) ; mes vérifications ont été faites sur une copie isolée (`tayef-verify`). **Au moment de la rédaction, l'arbre de l'autre session ne compilait pas** (`WatchHistory` / `HistoryEntry` supprimés pendant sa refonte, chaînes manquantes) : les erreurs relevées ne sont dans aucun de mes fichiers (diagnostics de l'IDE : aucune erreur dans les fichiers de cette tranche). `BrowseScreen`, `CategoriesViewModel` et `CatalogViewModel` utilisent `WatchHistory.entries(…)` : **à ré-aligner si sa signature change**. J'ai recréé une fois `WatchHistory.kt` (ancienne version) pour retrouver un arbre compilable ; l'autre session l'a de nouveau supprimé pour sa refonte : rien de moi n'y reste.
- Les agents spécialisés n'avaient **aucun outil** dans cette session (orchestrateur, analyste) : aucune revue indépendante n'a été menée ; relecture faite par moi, à refaire par `independent-reviewer`.

## Prochaine action

Installer la variante `debug` puis `optimized` sur la Xiaomi Box, dérouler `REMOTE_VALIDATION_CHECKLIST.md` §6 (FR puis AR) et reporter les mesures dans `TEST_REPORT.md`.

---

# Tranche 20 — favoris des fiches, recherches récentes, séries en cours, Watch Next (D23, 2026-11-14)

Décisions et causes : `ARCHITECTURE_DECISIONS.md` ADR-20-01 à 20-04. Preuves : `TEST_REPORT.md` (section « Tranche 20 »). Checklist appareil : `REMOTE_VALIDATION_CHECKLIST.md` §7 (**aucune ligne exécutée** : ni Xiaomi Box ni lanceur Android TV accessibles). Règle : « fait » seulement avec un test ou une commande cités.

## Causes : confirmées ou non

| Symptôme | Constat dans le code | Statut | Preuve |
|---|---|---|---|
| Favoris absents d'une fiche ouverte depuis la recherche | la fiche film restait sur `LoadingBox` (sans Favoris) jusqu'à la réponse ou l'échec du réseau, la fiche série sur `LoadingBox` puis `ErrorBox` seul ; `toggleFavorite()` sans effet tant que la fiche n'était pas chargée. L'identité `FavoriteKey(source, type, id)` et la liste partagée étaient correctes | **Cause confirmée** (lecture du code, test d'interface et de ViewModel hors connexion). Différence d'identifiant / type, valeur par défaut qui écrase, état non observé : **écartés** (test : même clé depuis recherche, catalogue, historique, favoris) | `DetailFavoritesTest` (9), `MovieDetailFavoritesUiTest` (5) |
| Épisode commencé absent de l'Accueil | (a) épisode terminé → plus aucune carte tant que le suivant n'a pas 30 s ; (b) filtre « commencé » avant le regroupement ; (c) anciens enregistrements sans titre abandonnés sans nouvel essai ; (d) écriture sans affiche ou durée qui efface les métadonnées ; (e) règle différente entre fiche série et Accueil | **Causes confirmées** (tests ci-dessous) | `WatchHistorySeriesTest` (16), `HomeViewModelTest` (8), `EpisodeProgressPipelineTest` (7), `SeriesProgressRecencyTest` (6) |
| « Sauvegarde seulement à la fermeture du lecteur » | le lecteur écrit toutes les 10 s, à la pause, au seek, à la fin, au changement d'épisode, sur erreur, à `ON_STOP` et à la sortie | **Non confirmée** (déjà conforme) | `ProgressTrackerTest` (existant), `EpisodeProgressPipelineTest` |
| Confusion id de série / id d'épisode | clé `EPISODE:<id d'épisode>`, `seriesId` séparé, cohérent de bout en bout | **Non confirmée** | `EpisodeProgressPipelineTest` |
| Accueil non actualisé au retour | `HomeViewModel` observe un `StateFlow` alimenté par le DataStore | **Non confirmée** | `HomeViewModelTest › the row follows the local progress…` |
| Synchronisation du catalogue écrasant la progression | DataStore séparé, aucun accès depuis `CatalogSync` / `XtreamRepository.refresh*` | **Non confirmée** | `HomeViewModelTest › a catalog synchronization changes neither…` |

## État par zone

| Zone | État observé avant | Décision | Preuve |
|---|---|---|---|
| Fiches film et série | écran de chargement ou d'erreur sans Favoris | **Corrigé** : fiche composée dès l'ouverture depuis la route, Favoris toujours là, « Lire » seule peut attendre, zone des épisodes avec chargement / erreur + « Réessayer » à côté ; bascule d'après la liste partagée ; `MovieDetailContent` testable | `DetailFavoritesTest`, `MovieDetailFavoritesUiTest` ; focus et rendu sur appareil : non exécutés |
| Historique des recherches | n'existait pas | **Ajouté** : `SearchHistory` (6, normalisé FR / AR), `DataStoreSearchHistoryRepository` par source, validation explicite ou ouverture d'un résultat, écran `RecentSearches`, effacée avec la source | `SearchHistoryTest` (9), `DataStoreSearchHistoryRepositoryTest` (9), `SearchHistoryViewModelTest` (9), `SearchRecentUiTest` (11) |
| Progression des épisodes | l'épisode suivant n'était nulle part enregistré ; écriture partielle destructrice | **Complété** : `ProgressRecord.next` (liste d'épisodes de la source), `keepingKnownMetadata`, `episodePlaylist` | `EpisodeProgressPipelineTest`, `DataStoreProgressRepositoryTest` (existant) |
| Historique de lecture (Accueil, « Reprendre », Watch Next) | épisode commencé le plus récent seulement | **Corrigé** : dernière interaction, épisode suivant identifié, une carte par série, retrait d'historique inchangé | `WatchHistorySeriesTest`, `WatchHistoryTest` (existant, vert) |
| Carte de l'Accueil | titre et « Reprendre à … » | **Complété** : saison, épisode et progression, ou « Épisode suivant » (FR + AR) ; résolution des anciennes entrées après chaque actualisation du catalogue | `HomeViewModelTest` ; rendu : non vu sur appareil |
| Watch Next | aucune intégration | **Ajouté** : `androidx.tvprovider:tvprovider:1.0.0`, `WRITE_EPG_DATA`, planification, réconciliation regroupée, correspondance locale, lien opaque `tayef://resume/<jeton>`, résolveur, file de reprise, `MainActivity` `singleTask` + `onNewIntent` | `WatchNextSyncTest` (24), `WatchNextSecurityTest` (12), `ResumeResolverTest` (9), `WatchNextAndroidTest` (8), `DataStoreWatchNextStoreTest` (5), `ResumeNavigationTest` (5) ; **aucun lanceur réel** |
| Lecteur | écritures de progression déjà correctes | **Conservé** ; ajoute seulement la demande de publication Watch Next (pause, changement d'épisode, fin, erreur, `ON_STOP`, sortie) | revue du code ; effet réel : non exécuté |
| Suppression de la source | progression, historique, favoris, chaînes récentes, instantané | **Complété** : historique des recherches et cartes Watch Next effacés | `DataStoreSearchHistoryRepositoryTest`, `WatchNextSyncTest › deleting the source…` ; `AppContainer.deleteSource` : revue du code |
| Tableau de l'arbre (tranche 18) | `WatchHistory.kt` supprimé par une autre session, ressources `meta_separator` et `detail_partial_info` manquantes | **Résolu** : `WatchHistory` étendu restauré (`HistoryEntry` : `upNext`, `lastWatchedAt`), ressources FR + AR ajoutées ; `WatchHistoryTest` existant reste vert | compilation et tests de cette tranche |

## Limites et risques (cette tranche)

- **Non exécuté** : tout sur appareil — apparition, position et retrait des cartes dans l'accueil de la Xiaomi Box / de Google TV, octroi de `WRITE_EPG_DATA` à l'installation, démarrage à froid et à chaud par une vraie carte, clavier système de la recherche, focus et RTL. Les tests utilisent un fournisseur factice en mémoire et inspectent la carte construite ; aucune affirmation n'est faite sur le lanceur.
- **Retrait par l'utilisateur depuis le lanceur** : géré par la disparition de la ligne ; la colonne « affichable » n'est pas lue (valeur par défaut non garantie pour Watch Next). À confirmer sur l'appareil.
- **Anciennes séries** : un épisode terminé avant cette tranche n'a pas d'épisode suivant enregistré : la série n'apparaît qu'après un nouvel épisode commencé.
- **Seuil « commencé » de 30 s conservé** : un épisode quitté avant 30 s n'est pas « en cours » (ni sur l'Accueil ni dans Watch Next).
- **Documentation officielle de Watch Next non consultée en ligne** (pas d'accès web) : usage limité aux champs stables de `androidx.tvprovider` 1.0.0, lus sur l'artefact téléchargé.
- **Arabe** : 7 nouvelles chaînes FR + AR (`meta_separator`, `detail_partial_info`, `search_recent_title`, `search_recent_delete`, `search_recent_clear`, `resume_needs_source`, `resume_other_source`), **à faire relire**.
- **Tests préexistants en échec, hors de cette tranche** : `BrowseViewModelTest` (5 à 6 selon l'exécution) et `BrowseComponentsUiTest` (6) — le ViewModel du catalogue (`ui/browse`, non suivi par git, travail d'une autre session) calcule ses groupes dans `withContext(Dispatchers.Default)` ; ces tests lisent l'état aussitôt après la construction (course : le nombre d'échecs varie d'une exécution à l'autre, 11 puis 12). Non modifiés ici (voir `TEST_REPORT.md`).
- **Dépôt partagé** : `WatchHistory.kt` a été remplacé par l'ancienne version pendant mon travail (autre session ou outil) ; mes modifications ont été réappliquées et le contenu vérifié avant la compilation finale. Une session de terminal tierce bloquait le terminal principal : les commandes ont été lancées en arrière-plan.

## Prochaine action

Installer la variante `debug` sur la Xiaomi Box, dérouler `REMOTE_VALIDATION_CHECKLIST.md` §7 (FR puis AR), en notant surtout : apparition et position de la carte Watch Next, octroi de la permission, comportement au retrait depuis le lanceur, reprise à froid et à chaud ; puis faire relire les 7 chaînes arabes.