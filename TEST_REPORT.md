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
