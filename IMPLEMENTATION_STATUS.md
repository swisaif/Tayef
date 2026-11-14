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
