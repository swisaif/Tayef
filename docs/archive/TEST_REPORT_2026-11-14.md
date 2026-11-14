# Rapport de tests

Tranche : introduction de démarrage animée (D20). Environnement : Windows, JDK 17, Gradle 8.10.2 (wrapper du dépôt), `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` (ADR-13-09), `--offline`. Aucun appareil ni émulateur.

## Commandes exécutées

| Commande | Code | Résultat |
|---|---:|---|
| `.\gradlew.bat testDebugUnitTest --offline` (baseline, avant la tranche) | 0 | verte |
| `.\gradlew.bat testDebugUnitTest --offline` (après) | 0 | 910 tests, 0 échec, 0 ignoré (dont 92 de `domain/splash` et 4 de `AppSettingsTest`) |
| `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease --offline` | 0 | `BUILD SUCCESSFUL` ; lint : 1 erreur, 144 avertissements |
| Mutation : garde « une seule lecture » de `StartupCoordinator.startPlayback` retirée | 1 | 2 tests échouent (`the sound plays once per display, never twice`, `a brand new launch in the same process…`) ; garde rétablie, suite complète reverte (code 0) |

- Lint : l'unique erreur est préexistante et hors tranche (`ui/player/PlayerTracks.kt`, `UnsafeOptInUsageError` Media3). Aucune alerte sur les fichiers de la tranche (`ui/splash`, `domain/splash`, `AndroidStartupSound`, `values-v31`, `MainActivity`, `AccountScreen`).
- APK release : la ressource son est présente, stockée sans compression (`res/3S.wav`, 355 244 octets), donc lisible par `openRawResourceFd`.

## Couverture de la demande

| Exigence | Test(s) |
|---|---|
| Premier lancement | `StartupScenarioTest` (sans source), `SplashPolicyTest` |
| Nouveau démarrage sans état | `StartupScenarioTest`, `StartupCoordinatorTest` |
| Retour depuis l'arrière-plan (< 2 h et ≥ 2 h) | `StartupScenarioTest`, `SplashPolicyTest` |
| Restauration après destruction du processus (+ bornes 1 h 59 min 59 s / 2 h) | `StartupScenarioTest` (horloge factice, `SessionStateManager` réel) |
| Restauration prioritaire sur l'actualisation | `StartupScenarioTest` |
| Rechargement complet (succès, lent, hors ligne, Réessayer, anti-rebond ignoré) | `FullReloadTest`, `StartupCoordinatorTest` |
| Actualisation automatique sans introduction, échec réseau | `StartupScenarioTest`, `FullReloadTest` |
| Absence de réseau au démarrage | `StartupScenarioTest` |
| Son désactivé, ressource absente, autre audio, focus refusé | `StartupCoordinatorTest`, `StartupSoundPolicyTest`, `AppSettingsTest` |
| Home pendant l'introduction | `StartupCoordinatorTest`, `StartupScenarioTest`, `FullReloadTest` |
| Une seule lecture, aucune double navigation | `StartupCoordinatorTest` |
| Fichier `tayef_startup_v2.wav` unique dans `res/raw`, 1,85 s, énergie maximale pendant le reflet | `StartupSoundResourceTest` |
| Reflet 0,2 s à 0,9 s, gauche à droite, aucune boucle, animations désactivées | `SplashTimelineTest` |
| Français, arabe, RTL (textes, aucun texte en dur, pas d'espacement de lettres en arabe, manifeste RTL, thème système) | `SplashResourcesTest`, `SplashTimelineTest` |

## Tests non exécutés

- **Tests d'instrumentation / UI** (focus, rendu Compose, `ActivityScenario.recreate()`, capture RTL) : non écrits, car aucune dépendance `androidTest` dans le catalogue et aucun appareil pour les exécuter ; un test non exécuté ne prouve rien.
- Rendu du reflet « découpé dans la forme du logo » : garanti par construction (`SrcAtop` dans une couche hors écran, vérifié par lecture du code et `SplashResourcesTest`), non vu à l'écran.
- Audio réel (volume, focus, latence), mort du processus réelle (`adb shell am kill`) : non exécutés.

## Checklist manuelle Xiaomi Box (D20) — à cocher sur l'appareil

- [ ] Premier lancement et lancement après « Quitter » : introduction d'environ 2 s, une seule fois.
- [ ] Retour depuis Home, actualisation automatique, navigation : aucune introduction, aucun son.
- [ ] Après `adb shell am kill` avec un état récent : reprise directe, sans introduction ; après 2 h ou plus : introduction puis Accueil.
- [ ] Reflet visuellement calé sur la montée du son (décalage audio éventuel de la box à noter) ; aucun rectangle lumineux autour du logo.
- [ ] Home pendant l'introduction : son coupé net, introduction non rejouée au retour.
- [ ] Volume du téléviseur respecté ; musique d'une autre application en cours : pas de son ni de coupure.
- [ ] Compte › « Son au démarrage » désactivé : aucun son au lancement suivant.
- [ ] Animations système désactivées : image fixe, sans fondu.
- [ ] Compte › « Tout recharger » avec réseau, puis en mode avion (erreur, Réessayer, « Continuer avec les données locales », source conservée).
- [ ] Écran système Android 12+ : aplat bleu nuit sans second logo ; sinon ajuster `values-v31/themes.xml`.
- [ ] FR et AR RTL : textes, signature « Créé par Saif Souilmi » / « من إنشاء سيف سويلمي » (à relire), lisibilité à 3 m.

---

# Phase 13 — D13 à D19 (lecteur, progression, sortie, continuité, actualisation, ordre LIVE)

Mise à jour : 2026-11-14, ~01:10. Environnement : Windows, JDK 17.0.2, Gradle 8.10.2 (wrapper), AGP 8.7.3, Kotlin 2.0.21, JUnit 4.13.2, coroutines-test 1.9.0, `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` (ADR-13-09). Appareil : Xiaomi Box `MiTV-AFMU0`, Android 14 (essais manuels pilotés par `adb`, source réelle du propriétaire déjà enregistrée dans l'appareil ; aucun identifiant lu, copié ni écrit dans le dépôt).

## Commandes (commande / code / résultat)

| Commande | Code | Résultat |
|---|---:|---|
| `.\gradlew.bat cleanTestDebugUnitTest testDebugUnitTest` (suite écrite par l'agent `qa-release`, premier passage dans la copie isolée) | 1 | 744 exécutés, 740 réussis, **4 rouges** : deux `StackOverflowError` de `LiveCategoryRanking` (cycle de parenté ramifié), course de `CatalogSync.cancelAndReset`, cache horodaté dans le futur qui bloquait une actualisation |
| Même commande après correction des trois défauts (arbre principal, 744 tests) | 1 | 1 rouge : `ProgressTrackerInvariantsTest` (la fin de lecture restait « regardé » même avec une durée connue) → règle restreinte à la durée inconnue |
| Même commande (arbre fusionné, après renommage) | 1 | 910 exécutés, 1 rouge : `ProgressPipelineIntegrationTest` « fichier utilisé par un autre processus » (accès concurrent de deux instances DataStore au même fichier, propre à Windows) |
| `.\gradlew.bat cleanTestDebugUnitTest testDebugUnitTest --tests "*ProgressPipelineIntegrationTest*"` ×3 | 0, 0, 0 | verte à chaque fois |
| `.\gradlew.bat cleanTestDebugUnitTest testDebugUnitTest` | 0 | **910 tests, 56 suites, 0 échec, 0 erreur, 0 ignoré** ; ~18 s |
| `.\gradlew.bat assembleDebug lintDebug` | 0 | `BUILD SUCCESSFUL` ; lint **0 erreur, 144 avertissements** (baseline : 0 erreur, 176 avertissements) |

Répartition (dernier passage) : `data` 195 · `domain` 3 · `domain.catalog` 167 · `domain.player` 131 · `domain.progress` 123 · `domain.refresh` 45 · `domain.session` 154 · `domain.splash` 92.

## Ce que les tests prouvent

- **Fakes et fixtures fictives uniquement** : `https://example.invalid`, `fixture_user`, `fixture_password_not_real` ; serveur Xtream simulé par un intercepteur OkHttp qui ne délègue jamais au réseau ; horloges `FakeClock` et `SplitClock` (heure murale et temps écoulé indépendants) ; DataStore sur dossier temporaire.
- **Les tests échouent quand le comportement est cassé** : l'agent `qa-release` a injecté 18 mutants temporaires (bornes de `SessionPolicy`, garde de 400 ms, masquage à 5 s, anti-rebond de 60 s, pavé numérique à 2 s, seuil « regardé », écriture de 10 s, pliage ة→ه, relance forcée de `CatalogSync`, `maxBy`→`minBy`, etc.) : 18 détectés, tous retirés.
- **Revue indépendante** : chaque correction a un test (`ProgressTrackerReviewTest`, `ExitDialogMonotonicTest`, `ClockTest`, `DurationHintTest`, `SelectedSnapshotTest`, `XtreamRepositoryReviewTest` : suppression de la source pendant une actualisation, dernière actualisation lue sur disque, fiches invalidées, refus d'authentification sur corps inattendu).
- **Limites** : pas de test de la course entre la lecture du cache disque et une actualisation terminée entre-temps (exige un cache disque substituable) ; `SessionStore`, `PlaybackQueue`, `login`, `refreshUserInfo`, `liveItem`/`movieItem`/`episodeItem` (API Android `Uri`/`Base64`) non couverts ; aucun test Compose.

## Essais sur Xiaomi Box (2026-11-14, build `com.iptvplayer.tv` de 00:07)

Observés et réussis : voir `IMPLEMENTATION_STATUS.md` §P13.4 (ordre LIVE, fenêtre de sortie, Home, actualisation à plus de 60 s, restauration après `am kill`, lecteur minimaliste, panneau Audio et sous-titres avec « Arabe » en tête, reprise « Reprendre à 02:39 », indicateurs de miniatures). **Défaut trouvé et corrigé** : trois arrêts `IllegalStateException: Release should only be called once` (Compose `focusRestorer`) en revenant dans la liste des chaînes ; scénario rejoué 4 fois sans arrêt avec `safeFocusRestorer`.

## Tests non exécutés

- Tests d'instrumentation et UI (onboarding, focus, LTR/RTL, états vide/erreur/hors ligne, panneaux du lecteur) : non écrits, aucune dépendance `androidTest`.
- **Règle des 2 h sur appareil** et son enchaînement avec le renommage du package : non exécutés.
- Échec réseau en mode avion, arabe en RTL réel, épisode suivant, zapping LIVE, lisibilité à 3 m, sous faible mémoire : non exécutés.
- Build final `fr.swisaif.tayef` sur l'appareil : non testé.

## Checklist manuelle Xiaomi Box (D13 à D19) — à cocher sur l'appareil

- [x] Barre à 4 contrôles à la demande, masquée après 5 s, image seule le reste du temps (observé le 2026-11-14).
- [x] Panneau « Audio et sous-titres » : arabe en tête et activé par défaut (observé).
- [x] Film commencé : « Reprendre à … » (focus initial) et « Recommencer depuis le début » (observé).
- [x] Indicateur « commencé » sur la miniature (observé).
- [x] Retour à la racine : « Quitter Tayef ? », « Annuler » en focus initial ; Home jamais détourné (observé).
- [x] Mort du processus (`adb shell am kill`) : section, catégorie, focus et fiche restaurés, aucune lecture (observé).
- [x] Bandeau « Actualisation du catalogue… » au démarrage et après plus de 60 s en arrière-plan, pas avant (observé).
- [x] Catégories LIVE : tunisiennes puis beIN Sports (observé).
- [ ] Absence de 2 h ou plus : retour à l'Accueil, actualisation forcée, progression et favoris conservés.
- [ ] Mode avion pendant l'actualisation : données locales conservées, information discrète, « Réessayer », pas de retour à la connexion.
- [ ] Film terminé : coche sur la miniature ; série : coche de série seulement si la liste d'épisodes est complète.
- [ ] Épisode suivant (carte, annulation, lecture automatique), changement d'épisode : progression de l'épisode quitté écrite.
- [ ] LIVE : zapping ▲▼ et CH+/CH−, saisie d'un numéro, dernière chaîne, liste rapide.
- [ ] Seuil « regardé » 80 à 99 % dans Compte ; « Effacer la progression » ; « Se déconnecter » (efface tout, avec confirmation).
- [ ] FR et AR en RTL : lecteur, fenêtre de sortie, reprise, barre de progression, repère « Local », lisibilité à 3 m.
- [ ] Mémoire : tas et temps du premier affichage sur la source de test après un redémarrage du processus.

---

# Tranche 15 — fenêtre de préparation du démarrage (4 s au plus)

Mise à jour : 2026-11-14. Environnement : Windows, JDK 17, Gradle 8.10.2 (wrapper), `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` (ADR-13-09). Aucun appareil ni émulateur. Décision : ADR-15-01.

## Commandes (commande / code / résultat)

| Commande | Code | Résultat |
|---|---:|---|
| `.\gradlew.bat compileDebugKotlin` (après mes modifications) | 0 | `BUILD SUCCESSFUL` |
| `.\gradlew.bat compileDebugKotlin` pendant une modification concurrente du lecteur par une autre session | 1 | erreurs **uniquement** dans `ui/player/PlayerScreen.kt` (`RemoteAction.TOGGLE_PLAY`, `isLive`, `playPauseFocus`, `fadeOut`), hors de ma tranche ; revenue à 0 quand l'autre session a terminé |
| `.\gradlew.bat testDebugUnitTest --tests "…domain.splash.*" --tests "…domain.refresh.*" --tests "…XtreamRepositoryStoreTest"` (1er passage) | 1 | compilation des tests refusée : un nom de test contenait `:` (`SplashTimelineTest`) ; corrigé |
| Même commande (2e passage) | 1 | 220 exécutés, **2 rouges** : `SplashResourcesTest` (deux clés arabes `settings_startup_sound` et `settings_full_reload` perdues par mon édition de `values-ar/strings.xml`) ; clés rétablies |
| `.\gradlew.bat testDebugUnitTest --rerun-tasks` (suite complète, rapports copiés aussitôt) | 0 | **987 tests, 0 échec, 0 erreur, 0 ignoré** (baseline de la phase 13 : 910) |
| `.\gradlew.bat assembleDebug lintDebug` | 0 | `BUILD SUCCESSFUL` ; lint : **1 erreur** (`SuspiciousIndentation`, `ui/player/PlayerScreen.kt:779`, code de l'autre session, hors tranche) et 185 avertissements (baseline phase 13 : 144, l'écart vient des tranches concurrentes) ; **aucune alerte** sur `domain/splash`, `ui/splash`, `MainActivity`, `CatalogSync`, `XtreamRepository`, et aucune chaîne `startup_*` / `splash_*` inutilisée |

Détail du dernier passage complet : `StartupPreparationTest` **37** (nouveau) · `SplashTimelineTest` 17 · `StartupCoordinatorTest` 30 · `StartupScenarioTest` 13 · `FullReloadTest` 8 · `SplashPolicyTest` 9 · `SplashResourcesTest` 7 · `StartupSoundResourceTest` 6 · `StartupSoundPolicyTest` 4 · `CatalogSyncTest` 38 · `XtreamRepositoryStoreTest` 39.

- **Rapports concurrents** : les dossiers de résultats de Gradle sont écrasés par toute autre exécution de tests dans le même dossier (une autre session a lancé `domain.player.*` pendant ma tranche) ; les chiffres ci-dessus viennent d'une copie faite dans la même commande, aussitôt après l'exécution.
- **Dernier ajustement revalidé** : après ces passages, j'ai élargi le fondu de `StartupHost.transitionSpec` (3 lignes : fondu aussi de « chargement sobre » vers l'introduction après Réessayer). Une première relance a échoué sur `mergeDebugResources` (`Unable to delete directory … merged_res_blame_folder` : un build d'une autre session utilisait le même dossier `build/`, code 1, sans lien avec le code). Relance suivante : `.\gradlew.bat assembleDebug testDebugUnitTest --tests "fr.swisaif.tayef.domain.splash.*" --tests "fr.swisaif.tayef.domain.refresh.*" --tests "fr.swisaif.tayef.data.XtreamRepositoryStoreTest"` → code 0, `BUILD SUCCESSFUL` (9 min 45 s, builds concurrents), **222 tests, 0 échec, 0 erreur** (rapports copiés aussitôt). La suite complète (987) n'a pas été rejouée après ce seul ajustement d'interface, qui ne touche aucun test hors `domain/splash`.
- **Mutation** : aucun mutant injecté dans cette tranche (l'arbre est partagé avec d'autres sessions, un mutant aurait pu être compilé par elles). Non exécuté.

## Couverture de la demande

| Exigence | Test(s) (`StartupPreparationTest` sauf mention) |
|---|---|
| Fenêtre de 4 s au plus, comptée depuis le début de l'introduction | `the window is counted from the start of the intro and never exceeds four seconds`, `SplashTimelineTest › the preparation window is four seconds at most…` |
| Chargement lancé immédiatement, sans délai préalable | `with a cache the app opens right after the intro…` (première requête à 0 ms), `CatalogSyncTest › the priority starts the first section without any delay…`, `the request is made before the intro decision, with no delay in between` (analyse de `MainActivity`) |
| Section de l'écran affiché d'abord, pas tout le catalogue | `the section shown first is loaded first and its cache is enough to open the app`, `only the cache of the section shown first counts`, `the section shown first is the restored one, else the last used one, else live`, `CatalogSyncTest` (priorité : 5 tests), `XtreamRepositoryStoreTest › usable data …` (4 tests) |
| **Cache disponible** : sortie après l'intro (≈ 2 s), sans attendre 4 s ; synchronisation poursuivie, ni annulée ni répétée | `with a cache the app opens right after the intro and never waits for the four seconds`, `the background sync is neither cancelled nor repeated…`, `the follow up stops as soon as its result is given…`, `the intro is never cut short, even when the data are ready at once` |
| **Premier lancement** sans source / avec source sans cache | `a first launch without any source has nothing to wait for and requests nothing`, `a first launch with a source and no cache opens after the intro when the first data arrived during it`, `a first launch keeps the fixed logo with a discreet indicator until the first data arrive` |
| **Réseau lent** : à 4 s écran de chargement sobre, synchronisation qui continue (une seule), ouverture dès les premières données | `a slow network without cache gives a sober loading screen at four seconds while the sync goes on` (3 999 ms / 4 000 ms), `a slow network with first data after three seconds opens the app without waiting for the end of the sync`, `the phases follow one another once each, with no double navigation` |
| **Absence de réseau** : avec cache, sans cache (erreur + Réessayer), source jamais supprimée | `no network without cache shows an error with a retry after the intro and keeps everything`, `no network with a cache opens the app on the cache…`, `a failure ending the sync while the logo is fixed shows the error at once…`, `a failure after the sober loading screen turns it into the error with a retry`, `a refused connection without cache has its own failure kind`, `SplashTimelineTest`, `StartupScenarioTest › no network at startup with the local cache…` |
| Réessayer : ni introduction ni son, nouvelle fenêtre, une seule demande forcée | `retry shows the fixed logo again with a new window, without a second intro or sound, then the app`, `a retry that is still slow goes through the window again…`, `retry does nothing outside of the error` |
| **Restauration d'état** et retour d'arrière-plan : aucun splash, aucun son, aucune attente | `restoring the state opens the app at once, with no intro, no sound and no wait, loading its section first`, `returning from the background shows no splash, plays no sound and starts no preparation`, `a long absence on a live process resets to Home and refreshes but shows no splash and no wait`, `recreating the activity during the preparation keeps the phase and the fixed logo`, `StartupScenarioTest` (restauration, 2 h) |
| Actualisation automatique sans splash | `an automatic refresh, even failing, never shows the splash or the loading screen` |
| Son et traversée une seule fois, logo fixe après l'animation | `a first launch keeps the fixed logo…` (son joué et libéré une fois, `startPlayback()` renvoie `null` ensuite), `Home during the preparation changes nothing and coming back never replays…`, `SplashTimelineTest › the final frame is the settled one…`, `the intro has no fade-out of its own…` ; `StartupSoundResourceTest` (fichier `tayef_startup_v2.wav` unique, inchangé) |
| Source vide : pas d'erreur | `a source answering with an empty catalog opens the app on its empty states, not on an error` |
| Ouvrir quand même, Retour, Home, idempotence, résultats périmés | `opening anyway shows the app…`, `Back or OK while the logo is fixed…`, `Back during the error…`, `Home during the intro goes on to the preparation…`, `results of a previous launch are ignored`, `data results and window signals are idempotent…` |
| Jamais de thread principal bloqué ni de délai | `startup code never blocks a thread nor sleeps before the requests` (aucun `Thread.sleep`, `runBlocking`, `.join()` dans `domain/splash`, `ui/splash`, `MainActivity`) ; la mesure réelle du thread principal sur appareil est **non exécutée** |
| FR / AR | `SplashResourcesTest` (5 nouvelles clés dans les deux langues, aucun texte en dur dans `ui/splash`) |

## Tests non exécutés

- **Tests d'instrumentation / UI** : non écrits (aucune dépendance `androidTest`, pas d'appareil). Donc **non prouvés** : rendu du logo fixe et de l'indicateur, crossfade, focus des boutons de l'écran de chargement et de l'erreur, Retour, durée réelle de la fenêtre sur la Xiaomi Box, aspect RTL.
- Latence réelle de la base Room (premier affichage) et du réseau réel : non mesurée.
- Aucun mutant injecté (voir plus haut).

## Checklist manuelle Xiaomi Box (tranche 15) — à cocher sur l'appareil

- [ ] **Cache disponible** : lancement après « Quitter » : animation ≈ 2 s, puis Accueil sans attente supplémentaire ; bandeau d'actualisation discret.
- [ ] **Premier lancement avec source, sans cache** (`pm clear` puis source de test) : logo fixe + indicateur discret après l'animation ; Accueil dès les premières données ; jamais plus de 4 s avant l'écran de chargement sobre.
- [ ] **Réseau lent** (limiter le débit) : à 4 s écran « Préparation de votre catalogue… » avec « Ouvrir quand même » ; l'application s'ouvre seule dès les premières données ; une seule synchronisation (bandeau unique).
- [ ] **Mode avion sans cache** : erreur « Chargement impossible » + « Réessayer » (focus initial) + « Ouvrir quand même » ; Réessayer sans reflet ni son ; source toujours présente.
- [ ] **Mode avion avec cache** : Accueil après ≈ 2 s sur le cache, information discrète d'échec, aucun écran d'erreur.
- [ ] **Restauration** (`adb shell am kill` avec un état récent) et **retour depuis Home** : aucun splash, aucun son, contexte restauré.
- [ ] Reflet et son joués **une seule fois** ; son non ralenti, non bouclé ; Home pendant la préparation : rien ne se rejoue au retour.
- [ ] Logo fixe stable (aucun clignotement) puis fondu doux vers l'application ; animations système désactivées : image fixe.
- [ ] Mesurer le thread principal (aucune image sautée visible) pendant la préparation ; mémoire du tas pendant la première synchronisation.

---

# Tranche 16 — télécommande et focus (2026-11-14)

Environnement : Windows, Gradle 8.10.2 (wrapper), `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT`. **Aucun appareil ni émulateur** : tout ce qui suit est exécuté sur la JVM. Checklist appareil : `REMOTE_VALIDATION_CHECKLIST.md` (**non exécutée**).

## Ce que les tests rejouent

- **Logique pure** (`src/test/.../domain/player`) : `PlayerKeyPolicyTest` (table des touches), `PlayerKeyRouterTest` (22 tests : un appui = une action, relâchement et répétitions absorbés, répétition d'un appui non traité sans effet, relâchement perdu, remise à zéro, priorité modale → panneau → contrôles → image), `PlayerSurfacesTest` (12 tests : surface active, cible du focus, retour au contrôle d'origine, liste du direct qui ne réaffiche pas la bannière, aucun masquage pendant un panneau).
- **Interface Compose sur la JVM** (Robolectric 4.14.1 + `ui-test-junit4`, écran 960 × 540 dp xhdpi) : `PlayerInputUiTest` (`PlayerInputFrenchUiTest` et `PlayerInputArabicRtlUiTest`, mêmes 24 scénarios en `fr` puis en `ar` avec `ldrtl`) et `SearchFocusUiTest` (11 scénarios). Ils utilisent l'état réel (`PlayerChromeState`), les entrées de touches réelles (`playerRootInput`, `PlayerFocusEffect`), les composants réels (barre, bannière, panneaux, `SearchContent`) ; seuls ExoPlayer, le réseau et la fiche sont simulés. Chaque appui est rejoué comme sur une télécommande : appui, composition, relâchement ; les appuis prolongés envoient de vrais événements avec `repeatCount` croissant.

## Couverture de la demande

| Exigence | Test(s) |
|---|---|
| Live : OK ouvre la liste, même après affichage des contrôles | `live_ok_opens_the_list_even_after_the_banner_was_shown`, `live_ok_opens_the_channel_list_with_the_focus_on_the_current_channel`, `live_the_banner_never_keeps_the_focus_or_consumes_ok` |
| Live : pas de bouton lecture/pause/stop | `live_has_no_play_pause_or_stop_button`, `PlayerKeyPolicyTest › no key is ever passed through in live…` |
| Live : OK sélectionne une chaîne sans rouvrir la liste | `live_ok_selects_the_focused_channel_closes_the_list_and_does_not_reopen_it`, `live_a_held_ok_on_a_channel_selects_once_and_never_reopens_the_list`, `PlayerKeyRouterTest › live - OK pressed in the open list is left to the list…` |
| Live : un même appui n'ouvre pas puis ne sélectionne pas | `live_a_held_ok_opens_the_list_once_and_selects_nothing`, `PlayerKeyRouterTest › …the release of the press that opened the list is swallowed…` |
| Live : Retour ferme seulement la liste | `live_back_closes_only_the_list_and_keeps_the_player` (`isFinishing` faux, image seule, focus sur l'image) |
| Live : ▲ ▼ parcourent la liste ; zappent liste fermée | `live_up_and_down_browse_the_channels_in_the_open_list`, `live_up_and_down_zap_when_the_list_is_closed` |
| Fenêtre modale prioritaire | `live_a_modal_window_keeps_the_keys`, `movie_a_modal_window_keeps_the_keys`, `PlayerKeyRouterTest › modal and panel surfaces own every key` |
| Film : OK affiche les contrôles, focus sur une action utilisable, sans l'activer | `movie_ok_reveals_the_hidden_controls_with_the_focus_on_play_pause_without_activating_it` |
| Film : OK active le bouton focalisé ; flèches atteignent les quatre boutons | `movie_ok_on_visible_controls_activates_the_focused_button`, `movie_all_four_controls_are_reachable_with_the_arrows` |
| Film : ouvrir/fermer plusieurs fois Audio et Sous-titres, une seule ouverture, focus rendu au bouton | `movie_audio_and_subtitles_opens_once_and_back_restores_the_focus_on_the_button_every_time` (3 cycles) |
| Film : ouvrir/fermer plusieurs fois Qualité, focus sur la ligne d'origine | `movie_quality_settings_open_and_close_repeatedly_and_focus_returns_to_the_quality_row` (3 cycles) |
| Film : masquer, réafficher, puis ouvrir les paramètres ; rien d'invisible focalisable | `movie_hide_then_show_the_controls_then_open_the_settings` |
| Film : pas de masquage pendant un panneau | `movie_the_hide_delay_is_suspended_while_a_panel_is_open`, `PlayerSurfacesTest › the bar is never hidden while a settings panel is open` |
| Film : focus resté sur l'image barre visible | `movie_focus_left_on_the_image_while_the_bar_is_visible_is_brought_back_on_the_controls` |
| Appui prolongé : une seule action | `movie_a_held_arrow_on_the_hidden_bar_skips_once`, `live_a_held_ok_*`, `PlayerKeyRouterTest › live - a held up arrow zaps once` |
| Retour depuis l'arrière-plan | `live_after_the_app_returns_from_the_background_ok_still_opens_the_list`, `movie_the_bar_survives_the_return_from_the_background_with_the_same_focus` (`onStop`/`onStart` du même état que l'écran) |
| Français et arabe RTL | tous les scénarios du lecteur rejoués en `ar-ldrtl` ; `the_test_environment_is_right_to_left` (garde-fou : l'environnement est bien RTL) ; `the_channel_list_title_is_the_arabic_resource` |
| Recherche : ouvrir un résultat, naviguer, revenir, en ouvrir un autre | `open_navigate_come_back_and_open_another_result`, `opening_a_series_and_a_channel_restores_their_own_focus` |
| Recherche : OK ouvre une seule fois ; nouvel écran focalisé | `ok_opens_the_selected_result_exactly_once_and_the_new_screen_gets_the_focus`, `a_held_ok_opens_the_result_once` |
| Recherche : retour = requête, résultats, focus sur le résultat (pas le champ) | `back_restores_the_query_the_results_and_the_focus_on_the_previous_result_not_on_the_field`, `SearchRestoreTest` (mémoire, restauration, résultat disparu) |
| Recherche : mises à jour sans vol de focus | `a_results_update_while_a_card_has_the_focus_does_not_steal_it`, `a_new_query_in_progress_keeps_the_previous_results_and_the_focus`, `SearchRestoreTest › … progressive update …` |
| Recherche : champ non piégeant, aucun overlay | `the_d_pad_leaves_the_search_field_instead_of_staying_trapped_in_it`, `no_overlay_intercepts_the_keys_after_coming_back` |

## Ce que les tests ont révélé en cours de route

- **Le champ de recherche gardait le focus** : avant la correction de `TvTextField`, ▼ ▼ ▶ laissaient le focus sur le champ (trace relevée par le test) ; la télécommande restait bloquée sur lui. ▲ ▼ quittent désormais le champ (champ d'une seule ligne) ; vaut aussi pour les champs de connexion.
- **Mutation 1** (le relâchement de l'appui traité n'est plus absorbé) : 13 scénarios d'interface et 3 tests de logique échouent (47 exécutés, 16 en échec). Preuve que le relâchement d'un OK qui vient d'ouvrir la liste ou la barre atteint bien l'élément qui vient de prendre le focus et l'active : l'absorption par le routeur est nécessaire, pas décorative. Mutation retirée (recherche du marqueur dans le code : aucun).
- Deux hypothèses de départ **corrigées par les tests** : la recherche de focus de Compose est **géométrique** (▼ depuis le champ large tombe sur la carte la plus proche, pas la première) ; l'injecteur de touches de Compose refuse deux appuis sans relâchement (les répétitions sont envoyées comme événements Android complets).

## Commandes exécutées

| Commande | Code | Résultat |
|---|---:|---|
| `.\gradlew.bat testDebugUnitTest --tests "fr.swisaif.tayef.domain.player.*"` | 0 | `PlayerKeyRouterTest` 22, `PlayerSurfacesTest` 12, `PlayerKeyPolicyTest` 13 : 0 échec |
| `.\gradlew.bat testDebugUnitTest --tests "fr.swisaif.tayef.ui.player.*" --tests "fr.swisaif.tayef.ui.search.*"` (1ʳᵉ exécution) | 1 | 71 tests, 31 échecs : écran de test trop petit (320 dp, boutons à largeur nulle), compteurs d'actions du harnais, répétitions non supportées |
| idem après correction des tests | 1 | 71 tests, 9 échecs, tous dans la recherche : le champ gardait le focus (défaut réel, corrigé) et les cartes se retrouvent par leurs initiales |
| `.\gradlew.bat testDebugUnitTest --tests "fr.swisaif.tayef.ui.search.SearchFocusUiTest"` | 0 | 10 tests, 0 échec (le onzième, « le D-pad quitte le champ », a été ajouté ensuite) |
| Mutation 1 (voir plus haut) | 1 | 16 échecs sur 47 |
| **Complet** : `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --continue` | 0 | `BUILD SUCCESSFUL in 3m 32s` ; **1 079 tests, 0 échec, 0 erreur, 0 ignoré** (tous les rapports XML de la suite, sommés) ; lint : **0 erreur, 185 avertissements**, aucun sur les fichiers modifiés par cette tranche ; `assembleDebug` construit l'APK de debug |

Les 1 079 tests incluent ceux d'autres sessions qui modifient le dépôt en parallèle (le total n'est donc pas « 910 + cette tranche ») ; cette tranche ajoute 106 tests (`PlayerKeyRouterTest` 22, `PlayerSurfacesTest` 12, `PlayerInputFrenchUiTest` 25, `PlayerInputArabicRtlUiTest` 26, `SearchFocusUiTest` 11, `SearchRestoreTest` 10) et réécrit `PlayerKeyPolicyTest` (13). `assembleRelease` n'a **pas** été exécuté dans cette tranche.

## Tests non exécutés / non prouvés

- **Aucun test d'instrumentation, aucun appareil** : le timing d'une vraie télécommande Xiaomi, la touche Home, le volume, le rendu et la lisibilité à 3 m, le clavier système réel de la Xiaomi Box (apparition et masquage), la mesure du fondu de 150 ms qui motive la garde de navigation : **non exécutés**.
- Les événements de touche sont synthétiques (Compose test, Robolectric) : ils prouvent la logique et le placement du focus avec les composants réels, pas le comportement du micrologiciel du boîtier.
- `AppNavHost.canNavigate` / `launchSingleTop` et la fiche d'un film (`MovieDetailScreen`, focus non volé) : **sans test automatisé** (navigation réelle et ViewModels non montés dans ces tests).
- Le comportement ExoPlayer lui-même (reprise de lecture en direct après l'arrière-plan, minuteur de masquage de 5 s) n'est pas monté : le minuteur est couvert par `ControlsReducer` (tests existants), pas dans l'écran.

- [ ] FR et AR RTL : textes de l'écran de chargement et de l'erreur (arabe à faire relire), lisibilité à 3 m.

---

# Tranche 17 — miniatures des cartes de catégories

Mise à jour : 2026-11-14. Environnement : Windows, Gradle 8.10.2 (wrapper), `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` (ADR-13-09). Aucun appareil ni émulateur. Décision : ADR-17-01.

## Commandes (commande / code / résultat)

| Commande | Code | Résultat |
|---|---:|---|
| `.\gradlew.bat assembleDebug` dans le dossier partagé (2 essais) | 1 | **non attribuable à mon code** : `kspDebugKotlin` (`NoSuchFileException … kspCaches\debug\backups\java`) puis `compileDebugKotlin` (`Failed to create MD5 hash … ComposableSingletons$StartupHostKt…class as it does not exist`) : deux autres builds Gradle de l'autre session tournaient en même temps dans le même `app/build` (processus relevés) |
| Copie isolée du projet (sans `build`, `.gradle`, `.kotlin`, `.idea`, `.git`) : `.\gradlew.bat assembleDebug testDebugUnitTest` | 1 (tests) | `assembleDebug` **réussi** (KSP, donc validation de la requête Room `bestCover`, et compilation du code principal et des tests sans erreur) ; `testDebugUnitTest` : **1 078 tests, 31 échecs, 0 erreur, 0 ignoré**, 8 min 45 |
| `.\gradlew.bat lintDebug` | — | **non exécuté** |

Les **31 échecs** sont tous dans des tests d'interface du lecteur et de la recherche d'une autre session, sans rapport avec cette tranche (aucun ne référence `CategoryCard`, `CategoriesViewModel` ni `categoryCovers`) : `PlayerInputArabicRtlUiTest` 11 sur 26, `PlayerInputFrenchUiTest` 11 sur 25, `SearchFocusUiTest` 9 sur 10. Ils restent à traiter par la session qui travaille sur le lecteur et la recherche ; je ne les ai pas modifiés.

Tests de la tranche, **tous verts** (résumé des rapports XML de la copie isolée) : `CategoryCoverTest` **10** (nouveau) · `CategoriesViewModelCoversTest` **6** (nouveau) · `RoomCatalogStoreTest` 15 (dont **2** nouveaux) · `XtreamRepositoryStoreTest` 41 (dont **2** nouveaux) · `CategoryTreeTest` 10 · `XtreamRepositoryCatalogTest` 27.

## Couverture de la demande

| Exigence | Test(s) |
|---|---|
| Meilleure note d'abord, formats « 7.5 » / « 7,5 » / « 8/10 », non noté (vide, 0, texte, négatif) en dernier | `CategoryCoverTest` (ratings are read leniently, not rated…, the best rated item wins…, a rated item beats a not rated one…) |
| À note égale ou sans note (LIVE) : le plus récent ; dates absentes en dernier ; ordre de la source ; indépendant de l'ordre d'entrée | `CategoryCoverTest` (equal rating, without any rating, missing dates, order of the candidates), `CategoriesViewModelCoversTest › live channels…` |
| Seuls les éléments illustrés comptent ; aucun candidat : icône conservée | `CategoryCoverTest › candidates without an image…`, `CategoriesViewModelCoversTest › a category card shows the best rated…` (catégories sans image : `null`) |
| Regroupement (« Local ») : meilleur des sous-catégories ; sous-catégorie : le sien ; catégorie parente : tous ses descendants ; carte « Tous » : ses propres éléments | `CategoryCoverTest › a group takes the best candidate…`, `CategoriesViewModelCoversTest › a group shows…`, `… a parent category covers all its descendants…` |
| SQL = règle du domaine ; isolation par source et par section ; seules les catégories demandées ; images vides ou blanches ignorées | `RoomCatalogStoreTest › category covers pick the best rated…`, `… the SQL choice of a category cover is the one of the domain rule` (400 éléments aléatoires fixes, 7 catégories) |
| Lecture locale, sans réseau ; vide sans catalogue ; isolation par source | `XtreamRepositoryStoreTest › category covers come from the local index…`, `… are isolated per source…` |
| Une lecture de miniatures qui échoue n'enlève aucune carte ; mise à jour avec le catalogue | `CategoriesViewModelCoversTest › a failing cover lookup never removes a card`, `… thumbnails follow the catalog updates` |

## Tests non exécutés

- **Rendu** de la carte (zone 120 × 180, `Crop` / `Fit`, repli sur l'icône, clipping des coins, RTL), chargement Coil, mémoire d'images : aucun test d'interface ni d'instrumentation écrit pour `CategoryCard` ; **non prouvés**, à voir sur la Xiaomi Box.
- Coût de lecture des miniatures sur le catalogue réel (une requête par catégorie affichée) : non mesuré.
- `lintDebug` : non exécuté.

## Checklist manuelle Xiaomi Box (tranche 17) — à cocher sur l'appareil

- [ ] **Films / Séries** : chaque carte de catégorie ou de sous-catégorie affiche une affiche ; c'est celle d'un titre bien noté de la catégorie (comparer avec « Ajouts récents » et la note affichée dans les résultats).
- [ ] **LIVE** : logo d'une chaîne de la catégorie, entier et lisible ; carte sans logo : icône dossier.
- [ ] **Regroupement « Local »** : l'affiche vient d'une sous-catégorie du groupe ; en ouvrant le groupe, chaque sous-catégorie a la sienne.
- [ ] Catégorie parente : carte « Tous » = ses propres éléments, sous-catégories = les leurs.
- [ ] Première actualisation (`pm clear` puis source de test) : les cartes apparaissent d'abord avec l'icône, les affiches arrivent ensuite sans décalage ni clignotement.
- [ ] Focus, défilement, ordre et repère « Local » inchangés ; arabe RTL : miniature côté début (à droite).
- [ ] Ouverture d'une section de plusieurs centaines de catégories : aucune lenteur ni image sautée ; mémoire du tas stable.

---

# Tranche 18 — favoris et historique par menu d'appui long (D21)

Mise à jour : 2026-11-14. Environnement : Windows, Gradle 8.10.2 (wrapper), `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` (ADR-13-09). Aucun appareil ni émulateur. Décision : ADR-18-01.

## Commandes (commande / code / résultat)

| Commande | Code | Résultat |
|---|---:|---|
| `.\gradlew.bat :app:compileDebugKotlin` | 0 | construit en 43 s |
| `.\gradlew.bat :app:testDebugUnitTest --tests …` (7 classes non UI : `DataStoreFavoritesRepositoryTest`, `DataStoreHistoryRepositoryTest`, `WatchHistoryTest`, `LongPressReleaseGuardTest`, `LibraryActionsTest`, `HistoryListViewModelTest`, `FavoritesMenuResourcesTest`) | 0 | verts |
| même commande, 5 classes d'interface (`ContentCardLongPressUiTest`, `ContextMenuUiTest`, `FocusTargetUiTest`, `UndoBannerUiTest`, `SearchFavoritesUiTest`), 1ʳᵉ exécution | 1 | **14 échecs sur 43**, tous réels et corrigés dans les tests : le clic tactile (`performClick`) n'active pas un composant TV (action sémantique `OnClick` à la place) ; `onRoot()` échoue quand la fenêtre du menu est ouverte (deux racines : `onAllNodes(isRoot()).onFirst()`) |
| même commande, 2ᵉ exécution | 1 | 42 / 43 : un seul échec, hypothèse fausse de mon test (un relâchement **seul** n'est pas livré par Compose ; il faut une répétition avant) : test corrigé (`ContextMenuUiTest › an_unguarded_button_…`) |
| `.\gradlew.bat cleanTestDebugUnitTest testDebugUnitTest` (suite complète, 1ʳᵉ exécution) | 1 | **1 256 tests, 3 échecs** : tests **existants** qui encodaient l'ancien comportement « OK maintenu = clic au relâchement » : `SearchFocusUiTest › a_held_ok_opens_the_result_once`, `PlayerInput*UiTest › live_a_held_ok_on_a_channel_selects_once…` (×2 locales). Mis à jour (appui long = menu, rien n'est ouvert ni lancé) |
| suite complète, 2ᵉ exécution | 1 | **1 270 tests, 1 échec** : `DataStoreFavoritesRepositoryTest › adding the same favorite twice writes once…` (comptage des émissions d'un flux DataStore, regroupées sous charge : test fragile) ; remplacé par un DataStore comptant les **écritures effectives** (déterministe) |
| `.\gradlew.bat testDebugUnitTest --tests …DataStoreFavoritesRepositoryTest assembleDebug lintDebug` | 0 | `BUILD SUCCESSFUL in 7m 31s` : test de favoris verts, APK de debug construit ; lint : **1 erreur** (`ui/browse/BrowseScreen.kt:311`, `ProduceStateDoesNotAssignValue` : fichier d'une **autre session**, pas de ma tranche) et **204 avertissements**, dont un sur mon code (`FocusTarget.kt`, `ModifierFactoryExtensionFunction`) corrigé ensuite en fonction d'extension `Modifier.focusTargetFor` |
| tentatives suivantes de suite complète / de compilation (dossier partagé) | 1 | **bloquées par des fichiers d'autres sessions en cours d'édition** : `RoomCatalogStoreTest.kt` (accolade en trop), `BrowseViewModelTest.kt` (deux objets compagnons), puis `domain/history/WatchHistory.kt` **absent** de l'arbre (remplacé par une autre session qui fait évoluer `HomeViewModel` / `HistoryEntry`) et deux ressources (`meta_separator`, `detail_partial_info`) pas encore ajoutées |

Résultat final, dit sans détour : la **dernière suite complète terminée** est la 2ᵉ exécution ci-dessus (**1 270 tests, 1 échec**, celui du comptage d'émissions, corrigé ensuite et revérifié seul). **Aucune suite complète n'a été rejouée après** : (1) le remplacement du test fragile, (2) la garde « une action, une écriture » de `ContentContextMenu`, (3) le passage de `FocusTarget.modifierFor` à `Modifier.focusTargetFor`, (4) les évolutions de l'autre session sur `WatchHistory` / `HomeViewModel`. À rejouer dès que l'arbre partagé compile : `.\gradlew.bat cleanTestDebugUnitTest testDebugUnitTest assembleDebug lintDebug`.

Nouveaux tests de la tranche : `DataStoreFavoritesRepositoryTest` **12** · `DataStoreHistoryRepositoryTest` **10** · `WatchHistoryTest` **12** · `LongPressReleaseGuardTest` **6** · `LibraryActionsTest` **6** · `HistoryListViewModelTest` **11** · `FavoritesMenuResourcesTest` **6** · `ContentCardLongPressUiTest` **7** · `ContextMenuUiTest` **15** · `FocusTargetUiTest` **7** · `UndoBannerUiTest` **6** · `SearchFavoritesUiTest` **9** · `FavoritesLocaleFrenchUiTest` **3** · `FavoritesLocaleArabicRtlUiTest` **3** (**113**). Modifiés : `SearchFocusUiTest` (1), `PlayerInputUiTest` (1 remplacé, 1 ajouté), `PlayerInputHarness` (chaînes avec identité de favori).

## Couverture de la demande

| Exigence | Test(s) |
|---|---|
| Appui court inchangé, appui long détecté **une seule fois** par maintien, sans appui court au relâchement, premier appui court suivant pris en compte | `ContentCardLongPressUiTest` (short press, long press once, short after long, two long presses, autres touches OK, carte sans appui long), `SearchFavoritesUiTest › a_short_press_right_after_the_menu_closed…` |
| Un seul menu malgré les répétitions ; rien ouvert ni lancé derrière | `ContextMenuUiTest › the_menu_never_opens_twice…`, `SearchFavoritesUiTest › the_menu_is_opened_only_once…`, `… a_long_press_on_a_movie_opens_the_menu_and_neither_opens…`, `… a_long_press_on_a_channel…` |
| Focus sur une action à l'ouverture ; Retour sans modification ; « Annuler » sans modification | `ContextMenuUiTest` (first action focus, back, cancel) |
| Appui long d'ouverture n'active pas la première action | `LongPressReleaseGuardTest`, `ContextMenuUiTest › the_press_that_opened_the_menu_does_not_activate_its_first_action` et le test témoin `an_unguarded_button_…` |
| Menu d'historique : « Retirer de l'historique », favori selon l'état, « Annuler » | `ContextMenuUiTest › a_history_entry_*`, `a_catalog_card_offers_only_the_favorite_action_and_cancel` |
| Retrait : uniquement l'entrée ; progression, statut « regardé », favoris, autres épisodes conservés | `DataStoreHistoryRepositoryTest › hiding_and_restoring_never_touch_the_progress_records`, `WatchHistoryTest` (série, statut), `HistoryListViewModelTest › removing_from_the_history_never_touches_the_progress_records`, `LibraryActionsTest` |
| Liste actualisée aussitôt, focus voisin suivant puis précédent (pas le début), plusieurs pages chargées | `HistoryListViewModelTest` (focused / dernier / premier / autre entrée, plusieurs pages) |
| Liste vide : état vide clair, la liste reste « Reprendre » | `HistoryListViewModelTest › removing_the_last_remaining_entry…` ; texte `history_empty` : `FavoritesMenuResourcesTest` ; rendu de l'écran : **non testé** |
| Annulation brève | `UndoBannerUiTest` (message, une annulation, délai, focus), `HistoryListViewModelTest › undoing_the_removal…` |
| Réapparition seulement après une nouvelle lecture, jamais par synchronisation | `WatchHistoryTest` (strictement postérieure, série), `HistoryListViewModelTest › an_entry_reappears_when_its_content_is_watched_again…` (actualisation du catalogue entre les deux) |
| Carte « Reprendre » à jour | `HistoryListViewModelTest › the_movies_category_card_count_follows_the_history` |
| Favoris : identité source + type + id, pas de doublon, pas d'écriture répétée, isolation des sources, série ≠ épisodes | `DataStoreFavoritesRepositoryTest`, `LibraryActionsTest` |
| Favoris hérités (sans source) adoptés ; persistance après redémarrage ; JSON corrompu | `DataStoreFavoritesRepositoryTest` (`reopen`, legacy, corrupted) ; marques : `DataStoreHistoryRepositoryTest` (restart) |
| Favoris depuis les listes (recherche : chaîne, film, série ; liste des chaînes du lecteur) | `SearchFavoritesUiTest`, `PlayerInputUiTest › live_a_held_ok_on_a_channel_opens_its_menu…` ; catalogue (résultats), Accueil, chaînes LIVE : **câblage vérifié à la lecture et à la compilation, sans test d'écran complet** |
| Fiches : libellé et cœur selon l'état réel | `FavoritesLocaleUiTest › the_detail_button_shows_…` (libellé) ; l'icône (cœur vide / plein) : ressource vérifiée (`FavoritesMenuResourcesTest`), **rendu non testé** |
| Icône de favori sans masquer les indicateurs, coin « fin » (RTL) | `FavoritesLocaleUiTest › the_favorite_icon_sits_in_the_end_corner…` (FR à droite, AR à gauche), `FocusTargetUiTest › toggling_the_favorite_state…` |
| OK du lecteur LIVE inchangé | `PlayerInputUiTest` (`live_ok_*`, `live_a_held_ok_opens_the_list_once…`, `…without_a_favorite_keeps_the_single_selection`) |
| FR / AR | `FavoritesMenuResourcesTest` (6), `FavoritesLocaleUiTest` (FR et AR RTL), `PlayerInput*UiTest` (français et arabe) |
| Focus pendant les mises à jour de liste | `FocusTargetUiTest` (liste mise à jour sans demande : focus conservé ; voisin ; origine) |

## Ce que les tests ont révélé en cours de route

- Les composants TV (`Surface`) **ne répondent pas au clic tactile** : les tests activent leurs actions par l'action sémantique de clic.
- Compose **ne livre un relâchement qu'après avoir vu l'appui ou une répétition** : la garde du menu n'a donc à absorber que « répétitions puis relâchement ».
- Des tests existants (recherche, liste des chaînes du lecteur) décrivaient « OK maintenu = clic au relâchement » ; avec le menu d'appui long, c'est devenu « OK maintenu = menu » : tests mis à jour, comportement **sans menu** conservé pour une chaîne sans identité de favori.

## Tests non exécutés / non prouvés

- **Appareil** : appui long réel de la télécommande Xiaomi, relâchement reçu par la carte à l'ouverture de la fenêtre (hypothèse Android, ADR-18-01), rendu à 3 m, arabe RTL à l'écran : checklist `REMOTE_VALIDATION_CHECKLIST.md` §5.
- Écrans complets **sans test d'interface** : Accueil (`PendingFocus`, rangées), résultats Films / Séries (grille, bannière d'annulation), chaînes LIVE, fiches film et série, `AppNavHost`. Leur logique de focus est couverte par `HistoryListViewModelTest` et `FocusTargetUiTest` ; le câblage est vérifié par la compilation.
- Revue indépendante : **non réalisée** (l'agent n'avait aucun outil dans la session).

## Checklist manuelle Xiaomi Box (tranche 18)

Voir `REMOTE_VALIDATION_CHECKLIST.md` §5 (19 contrôles, FR puis AR).

---

# Tranche 19 — performances, navigation par grands groupes, recherche locale indexée (D22)

Mise à jour : 2026-11-14. Décisions : ADR-19-01 à 19-08. Environnement : Windows, Gradle 8.10.2 (wrapper), `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` (ADR-13-09). **Aucun appareil ni émulateur.** Les vérifications ont été exécutées dans **une copie isolée** du dépôt (`C:\Users\pslf948\tayef-verify`, recopiée avant chaque exécution) parce qu'une autre session modifiait le même dossier en parallèle (favoris, historique, « à suivre », historique de recherche) : des compilations concurrentes sur le même dossier se corrompent mutuellement et l'arbre de l'autre session n'était pas toujours compilable.

## Commandes (commande / code / résultat)

| Commande (copie isolée) | Code | Résultat |
|---|---|---|
| `.\gradlew.bat testDebugUnitTest --tests "fr.swisaif.tayef.ui.theme.*"` (dépôt, avant toute autre modification) | 0 | 7 tests `ThemeContrastTest`, 0 échec |
| `testDebugUnitTest` sur données + domaine seuls (couche UI retirée de la copie), 291 tests | 0 | 0 échec : `data.db.*`, `RoomCatalogStoreTest` (19 alors), `XtreamRepositoryStoreTest`, `domain.catalog.*` |
| `compileDebugKotlin` du dépôt complet avec la nouvelle navigation | 0 | compile (BUILD SUCCESSFUL, 1 min 32 s) |
| **`testDebugUnitTest` complet (UI incluse)** | **0** | **92 suites, 1 270 tests, 0 échec, 0 erreur, 0 ignoré** (2 min 28 s), arbre du dépôt à ~05:18 plus mes ajouts à ce moment |
| Exécutions ultérieures (`BrowseViewModelTest`, `BrowseComponentsUiTest`, test de priorité, `insertIgnoring`, mémo des jetons, correctif `produceState`) | voir ci-dessous | **non conclues au moment de la rédaction** : l'arbre de l'autre session ne compilait plus (`WatchNextPlanner`, chaînes manquantes) ; état et reprise dans « Tests non exécutés » |

## Ajouts de cette tranche (tests)

| Suite | Tests | Ce qu'elle prouve |
|---|---|---|
| `ThemeContrastTest` | 7 | texte par défaut clair dans le thème ; **garde de la cause** (sans thème, la valeur de la bibliothèque est noire) ; contrastes WCAG des paires du thème ; texte sombre seulement sur le turquoise |
| `TayefMigrationTest` | 3 | migration 1 → 2 : schéma = `2.json`, aucune ligne perdue, état de synchronisation conservé, index plein texte rempli, déclencheurs (insertion, mise à jour, suppression), base migrée ouverte par Room puis nouvelle synchronisation |
| `RoomCatalogStoreTest` | 20 (dont priorité) | plein texte (mots, préfixes, accents, casse), texte hostile (guillemets, opérateurs, `NEAR`, `'; DROP TABLE`, octet nul), catégories / identifiants / texte / ordre combinés, **les éléments sans catégorie restent dans « tout sauf »**, index suivant mises à jour, suppressions et nouvelle génération, actualisation interrompue conservant l'ancien contenu, variantes, 12 000 titres |
| `CatalogSqlTest` | 7 | tout est paramètre lié (le texte saisi n'est jamais dans le SQL), ordre des paramètres, au-delà de 800 identifiants : littéraux échappés, mots limités à lettres et chiffres en minuscules, candidats bornés |
| `CatalogPagingSourceTest` | 9 | premier chargement avec emplacements et **un seul `COUNT`**, aucune page en double ni trou, même ordre que la lecture complète, saut de restauration sans charger l'amont, clé hors limites, recherche sans emplacements, erreur rendue, valeurs 40 / 80 / 10 |
| `ChannelVariantsTest` | 5 | qualificatifs retirés, chaînes proches jamais regroupées, arabe, noms réduits à rien, « 4K » = libellé |
| `FuzzyMatcherTest` | 5 | distance bornée, tolérance proportionnelle, mots courts jamais corrigés, arabe |
| `CatalogLayoutBuilderTest` | 13 | groupes Films / Séries / Direct, aucun contenu perdu, sous-titres et pays seuls écartés, langue ≠ plateforme, groupes vides masqués, groupe unique sans doublon avec « Toutes », table des compétitions = table D18 |
| `BrowseSelectionTest` | 12 | transitions de sélection, filtres par groupe, raccourcis dans l'ordre, tuile → raccourci présélectionné, requête (priorité tunisienne, variantes, favoris vide = aucun résultat) |
| `CatalogSyncSectionTest` | 5 | échec par section publié aussitôt, « Réessayer » d'une seule section, rattachement à l'opération en cours, effacement à la réussite et à la remise à zéro |
| `RecentChannelsStoreTest` | 4 | plus récent d'abord, sans doublon, borné à 30, par source, persistance, `clearAll` |
| `BrowseViewModelTest` | 11 | tuile FILMS → Aflem 3arabi (à défaut Autres), tuile SÉRIES, **aucune requête réseau pour changer de groupe, de filtre ou de sous-ensemble**, filtres combinés et réinitialisation, favoris du groupe seulement, Direct (variantes, « Toutes », Récentes), erreur par section, chemin de session restaurable |
| `BrowseComponentsUiTest` | 6 | raccourcis dans l'ordre et cliquables, barre (Rechercher et Filtres toujours là, périmètre affiché, Réinitialiser seulement si actif), panneau de filtres (premier filtre focalisé, une valeur par dimension, « Terminé »), liste de catégories recherchable |
| `XtreamRepositoryStoreTest` | 42 | recherche : exact > préfixe > mots, faute de frappe sur candidats bornés, aucun réseau |

## Mesures (JVM, pas la Xiaomi Box)

- Recherche locale plein texte sur 12 000 titres, 60 résultats : **21 ms** (`MEASURE …` dans `RoomCatalogStoreTest`, un essai, Robolectric / SQLite du poste). **Avant : non mesuré** (le parcours `LIKE '%…%'` a été supprimé dans la même tranche ; il lisait la section à chaque saisie par construction).
- Aucune requête réseau pour un changement de groupe, de filtre ou de sous-ensemble : **0** (test).
- Délai avant première interaction, durées réseau / analyse / écriture, mémoire maximale, fluidité du défilement : **non mesurés** (appareil indisponible). Relevés prévus : `REMOTE_VALIDATION_CHECKLIST.md` §6.

## Ce que les tests ont révélé en cours de route

- **`@Upsert` de Room** lève puis rattrape une exception de contrainte par ligne déjà présente : écarté pour « insertion ignorée puis mise à jour » (ADR-19-02).
- **`REPLACE` + index plein texte** : la ligne remplacée n'est pas retirée de l'index sans `recursive_triggers` ; d'où la mise à jour explicite.
- `MigrationTestHelper` sous Robolectric lit les **assets de la variante debug** (pas ceux de `test`) : les schémas exportés y sont déclarés.
- Un opérateur FTS (`OR`, `NEAR`) n'existe qu'en majuscules : les mots de la requête sont mis en minuscules en plus du filtrage de caractères.
- Les dates d'ajout trop petites (secondes < 2000) sont rejetées comme invalides : fixtures en secondes Unix plausibles.
- La liste de variantes et le regroupement doivent rester **dans la même catégorie** : un même nom dans deux catégories n'est jamais regroupé.

## Tests non exécutés / non prouvés

- **Appareil** : tout le rendu (grille, liste, panneau de filtres, lisibilité à 3 m, RTL), le focus et la restauration réels, la touche Home, les mesures, la migration sur une base réelle, la variante `optimized` (R8) : checklist `REMOTE_VALIDATION_CHECKLIST.md` §6.
- **Dernière exécution complète après tous les ajouts** : non conclue (arbre de l'autre session non compilable au moment de la rédaction). Les éléments ajoutés depuis la dernière exécution complète verte (1 270 tests) sont : `BrowseViewModelTest`, `BrowseComponentsUiTest`, test de priorité, `insertIgnoring`, mémo des jetons, `produceState`, chaînes arabes/français, variante `optimized`. **Reprise** : copier le dépôt, puis `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleOptimized`.
- Écrans complets **sans test d'interface** : `BrowseScreen` (grille et liste avec Paging), `AppNavHost`, `SearchScreen` avec périmètre (le contenu `SearchContent` garde ses tests).
- `lintDebug` après cette tranche : **non relancé par moi** ; la passe lint d'une autre session (05:46) n'a relevé qu'une erreur dans mes fichiers (`ProduceStateDoesNotAssignValue` dans `BrowseScreen`), **corrigée** depuis.
- Revue indépendante : **non réalisée** (les agents n'avaient aucun outil dans la session).

## Checklist manuelle Xiaomi Box (tranche 19)

Voir `REMOTE_VALIDATION_CHECKLIST.md` §6 (17 contrôles, FR puis AR).

---

# Tranche 20 — favoris des fiches, recherches récentes, séries en cours, Watch Next (D23)

Mise à jour : 2026-11-14. Décisions : ADR-20-01 à 20-04. Environnement : Windows, Gradle 8.10.2 (wrapper), `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` (ADR-13-09), dépôt de travail directement (pas de copie isolée). **Aucun appareil, aucun émulateur, aucun lanceur Android TV** : rien de ce qui suit n'a été vu sur la Xiaomi Box.

## Commandes (commande / code / résultat)

| Commande | Code | Résultat |
|---|---:|---|
| `.\gradlew.bat :app:compileDebugKotlin` (après ajout de `androidx.tvprovider:tvprovider:1.0.0`) | 0 | `BUILD SUCCESSFUL` (la bibliothèque se résout ; l'API de `WatchNextProgram` / `TvContractCompat` compile) |
| `.\gradlew.bat :app:compileDebugUnitTestKotlin` (1ʳᵉ fois) | 1 | 2 erreurs **dans mes tests** (paramètre `number` au lieu de `episode` dans une fixture) : corrigées |
| `.\gradlew.bat :app:testDebugUnitTest --continue` (suite complète, 1ʳᵉ exécution) | 1 | **1 439 tests, 14 échecs** : 11 hors de cette tranche (voir ci-dessous) et **3 dans mes tests**, tous des erreurs de test : (a) `DataStoreSearchHistoryRepositoryTest › recording the first entry again…` attendait aucune écriture pour une autre casse, alors que la forme lisible la plus récente remplace la précédente ; (b) deux tests de `DetailFavoritesTest` lisaient `isFavorite.value` **sans l'observer** (`stateIn(WhileSubscribed)` n'est actif que pendant l'observation, comme à l'écran) |
| mêmes classes, après correction (`--tests` sur mes 6 classes d'état et d'interface) | 0 | `BUILD SUCCESSFUL` |
| `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --continue` (2ᵉ exécution complète) | 1 | **1 439 tests, 11 échecs** (tous `BrowseViewModelTest` ×5 et `BrowseComponentsUiTest` ×6, **hors de cette tranche**) ; `assembleDebug` réussi ; `lintDebug` : **24 erreurs** `RestrictedApi` dans `TvProviderWatchNextGateway.kt` (faux positif de `tvprovider` 1.0.0, supprimé et justifié dans le fichier) |
| `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --continue` (3ᵉ exécution complète, après correction du lint, de l'isolation du traitement du lien et de la demande unique de permission ; la mise à jour de l'accueil système dans `AccountScreen` a été ajoutée **pendant** cette exécution) | 1 | **1 439 tests, 12 échecs : tous `Browse*` (6 + 6), hors de cette tranche** (un `BrowseViewModelTest` de plus qu'à l'exécution précédente : la course varie) ; **aucun échec dans mes 17 classes de tests** ; `assembleDebug` réussi ; `lintDebug` : **0 erreur, 204 avertissements, aucun dans mes fichiers** (rapport `app/build/reports/lint-results-debug.html`) |
| `.\gradlew.bat :app:assembleDebug :app:lintDebug` (code final, après les toutes dernières modifications) | 0 | `BUILD SUCCESSFUL in 1m 28s` ; lint : **0 erreur, 204 avertissements** |

La suite complète n'est **pas verte** à cause des seuls tests `Browse*` d'une autre session (voir ci-dessous) ; elle n'a pas été rejouée après la toute dernière modification de code (`AccountScreen` : demande de mise à jour de l'accueil système à « Effacer la progression »), sans test dédié, vérifiée par la compilation et `lintDebug`.

Les 11 échecs `Browse*` : le ViewModel `ui/browse/BrowseViewModel.kt` (dossier non suivi par git, travail d'une autre session, **non modifié ici**) calcule ses groupes dans `withContext(Dispatchers.Default)` (ligne 208) alors que ces tests lisent `vm.state.value` **aussitôt après la construction** (`BrowseViewModelTest.kt:143` etc.) : course entre le test et le calcul hors du thread principal. Ils ne touchent aucun fichier de cette tranche ; aucun correctif tenté pour ne pas entrer en conflit avec l'autre session.

## Ajouts de cette tranche (tests)

| Suite | Tests | Ce qu'elle prouve |
|---|---:|---|
| `DetailFavoritesTest` | 9 | l'action Favoris existe dès l'ouverture pour un objet partiel venu de la recherche, **avant toute réponse réseau** ; hors connexion (fiche en échec) on peut ajouter et retirer ; un favori ajouté depuis la carte de recherche apparaît dans la fiche et réciproquement ; le chargement de la fiche n'écrase pas l'état ; une réponse à titre vide ou à autre identifiant ne change pas l'identité ; **même identité depuis catalogue, historique et favoris** ; sans source, rien n'est écrit ; série : action présente avant et après un échec, le favori est **la série**, jamais un épisode |
| `MovieDetailFavoritesUiTest` | 5 | contenu réel de la fiche film : Favoris affiché et utilisable pendant le chargement et après un échec, « Lire » seul désactivé tant que l'extension est inconnue, libellé et état suivent la liste partagée, la fiche qui arrive ensuite garde l'action |
| `SearchHistoryTest` | 9 | 6 au plus, ignorées (vides, blancs, trop courtes, `://`, trop longues), doublons sur la forme normalisée (FR : casse, accents ; AR : harakat, tatweel, alef), forme lisible conservée, réutilisée = en tête, suppression |
| `DataStoreSearchHistoryRepositoryTest` | 9 | vrai DataStore : ordre, plafond de 6, aucune écriture répétée, un historique par source, suppression, effacement, **persistance après redémarrage** (`reopen`), valeur illisible tolérée, effacement avec la source |
| `SearchHistoryViewModelTest` | 9 | **aucune écriture à la frappe** ; validation explicite et ouverture d'un résultat enregistrent la recherche qui l'a produit ; saisies vides ignorées ; 6 au plus ; doublons FR / AR ; suppression et effacement ; redémarrage ; sans historique ni source : rien et aucune erreur |
| `SearchRecentUiTest` | 11 | recherches récentes listées champ vide, masquées dès la saisie, OK relance, ✕ supprime une seule entrée (ni relance ni effacement), D-pad (▼ premier élément, ▶ la croix), « Effacer l'historique » rend le focus au champ, focus voisin après suppression, validation du clavier, ouverture d'un résultat signalée |
| `WatchHistorySeriesTest` | 16 | **épisode commencé présent avec saison / épisode / progression**, épisode seulement ouvert (< 30 s) absent, **plusieurs épisodes = une carte**, séries triées par dernière lecture, **épisode terminé → suivant identifié sans créer d'enregistrement**, pas de suivant inventé, suivant commencé repris, chaîne de suivants déjà regardés, boucle impossible, dernière interaction qui l'emporte, repli sur l'épisode commencé, seuil 92 %, retrait d'historique tenu jusqu'à une nouvelle lecture (synchronisation sans effet), isolation des sources |
| `SeriesProgressRecencyTest` | 6 | la fiche série suit la même règle que l'Accueil ; la fin d'un épisode ne marque pas le suivant comme regardé |
| `EpisodeProgressPipelineTest` | 7 | chaîne **lecteur → écriture → DataStore → historique** : sauvegarde périodique et à la pause (sans fermer le lecteur), changement d'épisode (progression de chacun conservée), fin d'épisode (suivant proposé, jamais marqué), dernier épisode, **écriture sans affiche, titre, durée ni suivant n'efface rien**, persistance après redémarrage |
| `HomeViewModelTest` | 8 | épisode commencé affiché ; **la rangée suit la progression locale sans rouvrir l'écran** (commencé → avancé → terminé → suivant) ; une carte par série, progression de chaque épisode intacte ; affiche absente n'enlève pas la carte ; entrée sans titre résolue **après la synchronisation du catalogue** ; synchronisation sans effet sur progression et cartes ; entrée retirée tenue jusqu'à une nouvelle lecture ; films et séries mêlés |
| `WatchNextSyncTest` | 24 | **insertion** (CONTINUE film : titre, affiche, durée, position, interaction) ; films seulement ouverts ou à durée invalide non publiés ; rien sans progression (ni favoris ni catalogue) ; 10 cartes au plus ; **mise à jour sans doublon** (même ligne), carte inchangée jamais réécrite, correspondance perdue → ligne réutilisée, doublons du fournisseur nettoyés, **demandes regroupées** (rien avant 2 s, une seule écriture) ; **suppression** d'un film terminé, d'un contenu retiré de l'historique de Tayef (et retour après relecture), d'un contenu supprimé du catalogue ; séries : une carte, `NEXT` sans position après la fin d'un épisode, rien après le dernier ; **retrait depuis le lanceur** (jamais republié par synchronisation, revient après une interaction postérieure, ligne non affichable nettoyée) ; source déconnectée, source supprimée, changement de source ; lanceur sans prise en charge ; insertion ou mise à jour refusée puis réessayée |
| `WatchNextSecurityTest` | 12 | jeton opaque, stable, unique par source / type / contenu, forme stricte ; **lien = jeton seul** ; tout autre lien refusé (schéma, hôte, chemin, paramètre, fragment, URL de lecture) ; `ResumeInbox` : le plus récent, pris une seule fois ; affiches : identifiants dans l'adresse, nom d'utilisateur, mot de passe, paramètres sensibles, schémas refusés ; secret court refusé seulement comme élément entier ; **rien de publié ne contient identifiant, serveur ni URL de flux** |
| `ResumeResolverTest` | 9 | reprise à la **dernière position locale** (pas celle publiée), épisode suivant à 0, épisode à sa propre position, **à froid et à chaud** identiques, **source déconnectée → destination conservée**, autre source, contenu supprimé, jeton inconnu ou forgé, correspondance effacée avec la source |
| `WatchNextAndroidTest` | 8 | lecture stricte de l'intention reçue (action et forme exacte seulement) ; carte film `CONTINUE` (type, position, durée, interaction, affiche 2:3), épisode (saison, épisode), `NEXT` sans position, affiche de repli de l'application, **intention de lancement explicite sans extra**, aucun identifiant ni URL dans les valeurs publiées |
| `DataStoreWatchNextStoreTest` | 5 | persistance après redémarrage, effacement, valeur illisible, **aucun identifiant ni URL stocké** |
| `ResumeNavigationTest` | 5 | film : file d'un élément **sans requête réseau** ; épisode : liste de la série, bon indice, **suivant identifié** ; hors connexion : épisode seul depuis la progression locale ; épisode disparu → indisponible ; épisode sans série → indisponible |

Tests existants **inchangés et verts** : `WatchHistoryTest` (12), `SeriesProgressTest` (26), `SearchFavoritesUiTest` (9), `DataStoreProgressRepositoryTest`, `ProgressTrackerTest`, `HistoryListViewModelTest`, `FavoritesMenuResourcesTest` (parité FR / AR des chaînes).

## Ce que les tests ont révélé en cours de route

- Un flux `stateIn(WhileSubscribed)` de ViewModel ne se met pas à jour sans observateur : les tests d'état observent comme l'écran (sinon ils attendent indéfiniment).
- Enregistrer « matrix » après « Matrix » **remplace** la forme lisible (même recherche, nouvelle forme) : c'est voulu (« forme lisible saisie »), le test initial supposait une absence d'écriture.
- Le lint signale 24 `RestrictedApi` sur l'API publique de `tvprovider` 1.0.0 : faux positif lié aux annotations des classes de base, supprimé localement.
- Pendant le travail, `domain/history/WatchHistory.kt` est revenu à l'ancienne version (autre session ou outil) : les modifications ont été réappliquées, vérifiées par la compilation puis par les tests.

## Tests non exécutés / non prouvés

- **Appareil et lanceur** : aucune insertion dans le vrai fournisseur Watch Next, apparition / position / retrait des cartes, octroi de `WRITE_EPG_DATA`, démarrage à froid et à chaud par une vraie carte, focus et rendu de la recherche (clavier système), RTL à l'écran : checklist `REMOTE_VALIDATION_CHECKLIST.md` §7.
- **Écrans sans test d'interface** : `HomeScreen` (carte « S1 É3 · … »), `SeriesDetailScreen` (la zone des épisodes et le focus de repli ; la logique est testée par ViewModel et `SeriesProgressRecencyTest`), `AppNavHost` (exécution du lien : garde, fermeture d'un lecteur déjà ouvert, attente de transition) et `MainActivity` (`singleTask`, `onNewIntent`, demande de permission) : vérifiés par la compilation et la lecture du code seulement.
- **Documentation officielle de Watch Next** : non consultée en ligne (pas d'accès web) ; l'API a été lue sur la bibliothèque téléchargée.
- **Revue indépendante** : non réalisée (aucun agent spécialisé n'avait d'outil dans cette session ; seul l'agent de recherche a pu lire le code et a servi au diagnostic initial).

## Checklist manuelle Xiaomi Box (tranche 20)

Voir `REMOTE_VALIDATION_CHECKLIST.md` §7 (22 contrôles, FR puis AR).