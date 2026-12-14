# Tayef — instructions communes (Copilot et Claude)

Lecteur Xtream Codes pour Android TV (Xiaomi Box, écran 50", télécommande). FR + AR (RTL). Package `fr.swisaif.tayef`, modules `app` (la box) et `shared` (règles et modèles en Kotlin pur, partagés avec le serveur de Tayef web, #151) ; serveur `server` (Ktor, PostgreSQL) en compilation séparée.
L'app ne fournit aucun contenu : l'utilisateur ajoute sa propre source.

## Méthode (rapide et économe)

- Une tâche = un ticket GitHub = une branche `claude/…` ou `copilot/…` = une pull request. Jamais de travail direct sur `main`.
- Version web (`server/`, `deploy/`, `docs/web/`) : seulement sur la branche `version-web`, en pause ; une PR web vise `version-web`, jamais `main` (voir `CLAUDE.md`).
- **Statut du ticket, toujours à jour** (tableau de bord #16) :
  - prendre une tâche → **immédiatement** `gh issue edit N --add-label "statut : en cours" --remove-label "statut : à faire"`, puis pousser la branche et ouvrir une **PR brouillon** « Closes #N » ;
  - PR prête → `gh issue edit N --add-label "statut : en revue" --remove-label "statut : en cours"` et passer la PR en « Ready for review » ;
  - la fusion de la PR ferme le ticket (fait). Sans `gh`, demander au propriétaire de changer l'étiquette.
  - fusion : une session Claude fusionne **ses propres** PR une fois vérifiées (conditions dans `CLAUDE.md`, #222) ; une PR
    Copilot attend toujours le propriétaire.
- Lire **seulement** le ticket, les fichiers touchés et la règle de domaine utile (`.github/instructions/`, chargée automatiquement selon les fichiers). Ne pas lire `docs/archive/` sauf demande explicite.
- `ARCHITECTURE_DECISIONS.md` est gros : y chercher un ADR précis (`grep -n "ADR-19-06"`), ne jamais le lire en entier.
- Réutiliser l'existant ; changements petits, ciblés, compilables ; tests mis à jour dans le même commit ; ne pas reformater le reste.
- Pas d'agents parallèles par défaut. Seulement si les lots touchent des fichiers disjoints.
- Ne rien affirmer (« testé », « corrigé », « prêt ») sans commande et code de sortie. Jamais de test sur Xiaomi Box prétendu sans appareil.

## Stack

Kotlin 2.0, Compose for TV (`androidx.tv:tv-material`), Media3 ExoPlayer, MVVM, Navigation Compose (routes `@Serializable` dans `AppNavHost.kt`), Room (`tayef.db`, FTS4), Paging 3, DataStore, Coil, OkHttp, kotlinx.serialization, coroutines/Flow. Injection manuelle `AppContainer`. JDK 17, minSdk 24, target 35. Dépendances via `gradle/libs.versions.toml` uniquement ; ne jamais inventer de version.

## Architecture

- `data/` : API Xtream, repositories, Room (`db/`), Paging (`paging/`), stores DataStore, `watchnext/`.
- `domain/` : règles pures testables en JVM (`catalog`, `refresh`, `progress`, `player`, `session`, `splash`, `history`, `favorites`, `library`, `search`, `watchnext`, `input`), dans le module `shared` (sauf `domain/player/PlayerErrors.kt`, lié à Media3).
- `shared/` (module Kotlin JVM, #152) : `domain/**`, `data/Models.kt`, `data/CatalogStore.kt`, `data/JsonListReader.kt`, `data/Attempt.kt`, mêmes paquets que dans `app`. Aucune dépendance Android ; ce code tourne aussi sur la box : seulement des fonctions du JDK présentes sur Android 7 (API 24, donc ni `java.time`, ni `java.nio.file`, ni `java.util.Base64`), en partie vérifié par `SharedModuleApiTest`. Stabilité pour Compose de ses classes : `app/compose-stability.conf` (vérifié par `SharedComposeStabilityTest`). Ses tests restent pour l'instant dans `app/src/test`.
- `server/` (#155, ADR-151-01) : serveur de Tayef web, **compilation séparée** (`bash ./gradlew -p server test`), Kotlin et Ktor récents dans `server/gradle/libs.versions.toml`, sans toucher la box ; `shared` y est compilé aussi. Règle : `.github/instructions/server.instructions.md`.
- `ui/<écran>/` : écran Compose + `ViewModel` (`UiState` immuable en `StateFlow`). `ui/common`, `ui/design`, `ui/theme` : composants et thème partagés.
- Aucun réseau, Room, secret ni calcul lourd dans les composables. Pas d'I/O sur le thread principal. DTO ≠ entités Room ≠ modèles domaine.

## Règles non négociables

- Aucun vrai identifiant Xtream (URL, utilisateur, mot de passe, token) dans le code, tests, docs, logs ou Git. Fixtures : `https://example.invalid`, `fixture_user`, `fixture_password_not_real`. Ne jamais ouvrir `dev-source*.json` ni `local.properties`.
- Jamais de contournement TLS, DRM ou contrôle d'accès. Logs masqués. Pas d'analytics, pub ni paiement.
- Ne jamais inventer de donnée (note, date, EPG, sous-titre, popularité, événement).
- Textes d'UI dans `strings.xml` FR (`values/`) **et** AR (`values-ar/`), jamais en dur.
- TV : tout se pilote à la télécommande ; focus initial défini, visible, restauré ; aucun piège de focus. Pas de menu latéral, Home jamais intercepté, sortie via « Quitter Tayef ? » (Annuler par défaut).
- Identité : bleu nuit, blanc cassé, turquoise, violet discret ; jamais de texte noir sur fond sombre. Noms interdits : Tayf, SWIVA, Veillo, Nuvora, Nayora, Lumeya, Zayro.

## Build et vérification

`./gradlew testDebugUnitTest` (Windows : `.\gradlew.bat`), puis `lintDebug assembleDebug` si l'UI ou les ressources changent. Serveur : `./gradlew -p server test` (aussi quand `shared` change). Lancer d'abord les tests ciblés (`--tests "fr.swisaif.tayef.domain.catalog.*"`). Sur le poste Windows du propriétaire : `JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStoreType=Windows-ROOT`.

## Fin de tâche (court)

Dans la PR : **Modifié** · **Vérifié** (commande → code) · **Non vérifié** (dont Xiaomi Box) · **Suite**. Mettre à jour `IMPLEMENTATION_STATUS.md` (quelques lignes) seulement si l'état d'une zone change.

## Références (à ouvrir seulement si besoin)

Décisions D1–D23 : `docs/DECISIONS.md` · ADR : `ARCHITECTURE_DECISIONS.md` · Design : `docs/design/` (spec v3 : `docs/design/tayef-pack-v3.0.0-analysis/UI_SPEC_V3.md`) · Checklist télécommande : `REMOTE_VALIDATION_CHECKLIST.md` · Historique : `docs/archive/`.
