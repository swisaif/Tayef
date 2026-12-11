# Tayef web — passation pour une nouvelle session

À lire en entier au début d'une session qui reprend Tayef (box ou web). Rédigé le 28/11/2026. L'état des PR et des
tickets peut avoir changé : le vérifier avec `gh` avant d'agir.

## 1. Le projet et le propriétaire

- **Tayef** : lecteur Xtream Codes pour Android TV (Xiaomi TV Box S 3ᵉ gén.), Kotlin, Compose for TV. FR + AR.
  Dépôt `swisaif/Tayef`. L'app ne fournit aucun contenu : chaque utilisateur ajoute son propre abonnement.
- Le propriétaire écrit en **français**, souvent vite et sans accents : répondre en français, simplement, sans jargon.
  **La performance est sa priorité.** Il teste lui-même sur la box et envoie des photos d'écran.
- Mots du propriétaire : « prend » / « prend les autres tickets » = prendre des tickets ; « merge » = fusionner.
- **Depuis le 03/12/2026 (#222)** : une session Claude **fusionne elle-même ses PR vérifiées** et **prend aussitôt le
  ticket suivant** faisable sans le propriétaire. Conditions et exceptions : `CLAUDE.md`, section Git.

## 2. Règles à respecter (en plus de `CLAUDE.md` et `.github/copilot-instructions.md`)

- Jamais de travail sur `main`. Une tâche = un ticket = une branche `claude/…` = une PR. Ticket parent web : **#151**.
- Statut des tickets toujours à jour (étiquettes `statut : à faire / en cours / en revue / terminé`) et tableau de bord
  **#16** (légende ⚪ à faire · 🟡 en cours · 🔵 en revue · ✅ terminé ; **relire le corps avant chaque modification**).
- **Aucun identifiant réel** (adresse du serveur IPTV, utilisateur, mot de passe, adresse ou clés du VPS, e-mail du
  propriétaire) dans le code, les tests, les tickets, les PR, les commits ou les journaux. Ne jamais les demander dans la
  conversation. Fixtures : `https://example.invalid`, `fixture_user`, `fixture_password_not_real`.
- Ne jamais ouvrir `local.properties` ni `dev-source*.json`, ni les copier (même dans une copie de travail). Ne jamais
  pousser le dossier `reverse/`. Ne pas supprimer de branche distante.
- Aucun nom de modèle dans les commits, PR ou fichiers. Terminer commits et PR par les lignes d'attribution que donne la
  session.
- Ne rien affirmer (« testé », « vérifié ») sans commande et code de sortie ; ne jamais prétendre un test sur la box.
- PR : sections **Modifié · Vérifié (commande → code) · Non vérifié (dont Xiaomi Box) · Suite**.

## 3. Outils et pièges connus (session cloud)

- Construire : `bash ./gradlew …` (le script n'est pas exécutable), avec `ANDROID_HOME=/opt/android-sdk`.
  **Serveur** : compilation séparée, `bash ./gradlew -p server test` (base PostgreSQL de test démarrée par les tests,
  sans Docker, aussi en root). Un changement de `shared` se vérifie avec les deux commandes.
  Vérification complète : `bash ./gradlew testDebugUnitTest lintDebug assembleDebug` (+ `assembleRelease` si le build
  change). Compter les tests dans `app/build/test-results/testDebugUnitTest/*.xml`.
- **Tests instables** (#149) : des tests de ViewModel (`BrowseViewModelTest`, `DetailFavoritesTest`) dépassent parfois
  10 s dans la suite complète, jamais seuls. Une seule relance ; le dire dans la PR, ne pas l'ignorer.
- GitHub : **GraphQL bloqué** dans les sessions cloud → `gh api repos/swisaif/Tayef/…` (REST) pour tout : tickets,
  étiquettes (`DELETE …/labels/<nom encodé>` puis `POST …/labels`), commentaires, PR. Passer une PR en « prête » :
  `POST repos/swisaif/Tayef/pulls/N/ccr/ready_for_review`. Fusion (conditions de `CLAUDE.md`) :
  `PUT …/pulls/N/merge` avec `merge_method=merge` et le `sha` de la tête vérifiée.
- Le tableau de bord #16 et les corps de tickets se modifient avec `gh api -X PATCH … -F body=@fichier` après relecture.

## 4. État au 28/11/2026

### PR (toutes fusionnées le 28/11/2026)

| PR | Ticket | Contenu | Reste |
|---|---|---|---|
| #148 | #87 (reste ouvert) | Programme revu : barre du programme, ±10 s / +30 s, reprise | **Essai sur la box** (photo « Infos du flux » pendant un programme revu) |
| #150 | #88 (reste ouvert) | Réglages → « Test du guide » | **Photo du test sur la box** ; la grille #88 se décide sur ces chiffres |
| #153 | #152 | Module `shared` | **Essai de la version release sur la box** |
| #156 | #155 | Squelette du serveur (compilation séparée) | — |
| #158 | #157 | Comptes : demande, validation par l'administrateur (API), Argon2id, sessions, limite d'essais (ADR-151-02) | Limite par IP (#162) avant l'ouverture au public ; pagination de la liste des comptes faite (#161, PR #187) |
| #173 | #160 | Abonnement Xtream chiffré par compte (AES-256-GCM, `TAYEF_CREDENTIALS_KEY`, ADR-151-03) | Vérification chez le fournisseur et SSRF (#163) |
| #154 | #151 | Ce document | — |

### Ce que #153 a appris (à garder en tête pour `shared` et le futur serveur)

- `shared` compile avec le JDK, mais tourne sur la box (Android 7, API 24). Lint **ne vérifie pas** les niveaux d'API
  d'un module JVM. Garde-fous : `-Xjdk-release=17`, `SharedModuleApiTest` (refuse `java.time`, `java.nio.file`,
  `java.util.Base64`…), règle `.github/instructions/shared.instructions.md`.
- Compose : hors de `app`, les classes de `shared` perdent leur stabilité (plus de recompositions). `app/compose-stability.conf`
  liste les classes stables ; `SharedComposeStabilityTest` refuse un nom inconnu ou une classe à champ modifiable.
- Vérifications faites : liste des tests identique à `main` (+ nouveaux tests), fonctions du JDK appelées identiques à
  `main` (386 classes), rapport du compilateur Compose comparé à `main`.

## 5. Tayef web : décisions (détail dans le ticket #151)

- **But** : regarder Films, Séries, Direct depuis un navigateur (PC, téléphone), partout, avec un **compte Tayef** ;
  la reprise d'un épisode commencé sur le web se retrouve sur la box (même abonnement IPTV des deux côtés).
- **Kotlin partout, même dépôt**, modules : `app` (box), `shared` (règles et modèles), `server` (Ktor), `web` (interface).
- **Serveur en compilation séparée** (ADR-151-01, #155) : Kotlin 2.3.21 et Ktor 3.6.2 dans `server/gradle/libs.versions.toml`,
  car la version de Ktor compatible avec le Kotlin de la box (3.0.3) a des failles connues derrière un proxy. La box reste
  en Kotlin 2.0.21. Règle : `.github/instructions/server.instructions.md` (journal sans paramètres ni message d'erreur,
  jamais de secret dans un chemin, requêtes paramétrées, migrations figées, tests contre PostgreSQL réel).
- **Comptes** : inscription sur demande, **chaque compte validé par l'administrateur** dans un tableau de bord (valider,
  refuser, suspendre, couper les sessions, limiter les lectures simultanées par compte, voir lectures et débit). Site
  **non indexé**. Mot de passe Tayef en **Argon2id** ; identifiants Xtream **chiffrés** (clé hors base et hors Git) ;
  **un abonnement par personne**, fourni par elle, jamais partagé.
- **Connexion** : e-mail + mot de passe, et en option « Se connecter avec Google » (OpenID Connect, portées `openid email
  profile`). Sur le web : **cookie de session protégé** (pas de jeton dans le stockage du navigateur), sessions
  révocables, limite d'essais. Sur la box : **connexion par code** affiché à l'écran.
- **Vidéo** : le serveur IPTV du propriétaire est en **http** ; une page https ne peut pas lire une vidéo http →
  **relais vidéo par le serveur** par défaut (lecture directe seulement si le serveur IPTV répond aussi en https).
- **Base** : **PostgreSQL dès le départ** (décidé par le propriétaire le 28/11), un seul point d'accès à
  la base, migrations numérotées, recherche isolée. Données : comptes, abonnements chiffrés, reprise (**même format que
  la box**), favoris, historique ; le catalogue est une copie rafraîchie ; aucune vidéo stockée.
- **Hébergement** : VPS OVHcloud VPS-2 (4 vCPU, 8 Go, 75 Go) au Royaume-Uni (Erith), Ubuntu 24.04, au mois ; serveur installé le 11/12/2026 (`docs/web/DEPLOIEMENT.md`, HTTPS par Caddy). Le fournisseur IPTV y **refuse la lecture vidéo** : lecture directe sur l'appareil, par une page de lecture http à part (VLC en secours) (ADR-151-12, #238).
  OVHcloud VPS-1 puis VPS-2 à Gravelines étaient en rupture le 28/11 (le configurateur proposait le Canada : refusé,
  la vidéo traverserait l'Atlantique). Repli possible : Hetzner (Allemagne). Hostinger seulement après une mesure
  réussie (prix intéressant contre 24 mois payés d'avance). Docker Compose, **Caddy** (HTTPS automatique), un seul domaine avec
  `/api` et `/stream`. Pare-feu (80, 443, SSH), SSH par clé seulement, mises à jour de sécurité automatiques, sauvegarde
  chiffrée de la base. Le propriétaire lance lui-même les scripts sur le VPS ; ne jamais demander l'adresse ni les clés.
- **Pages publiques** : conditions d'utilisation (chacun fournit son abonnement, Tayef ne fournit aucun contenu) et
  confidentialité (données gardées, suppression du compte).
- **En attente du propriétaire** : **nom de domaine** (nécessaire au HTTPS et à Google), choix et livraison du VPS.
  Le propriétaire a demandé de commencer le développement sans attendre le serveur.

## 6. Prochaines étapes

**La liste à jour est dans le ticket #151, section « Étapes »** (ordre conseillé, dépendances) et dans le tableau de bord
#16 (lot 7). Tickets du lot 7 : #160 à #184, chacun avec but, fichiers, critères d'acceptation et règles.

- **Serveur** (sans VPS) : #163 abonnement vérifié chez le fournisseur + SSRF + identifiant de source → #170 reprise et
  favoris, #164 → #165 catalogue, #166 recherche, #168 images, #167 navigation, #169 relais vidéo ; #161 pagination →
  #162 limite par IP ; #171 connexion de la box par code.
- **Box** : #172 « Compte Tayef » fait (ADR-171-01) ; l'écran n'apparaît que dans une compilation avec `-PtayefServerBaseUrl=https://…` (domaine #182).
- **Déploiement et mesure** : #174 (Docker Compose, Caddy, sauvegarde) ; #175 étape 1 = script de mesure à lancer **le jour
  où le VPS arrive** (le fournisseur accepte-t-il l'adresse du VPS ? une réponse « non » change le relais).
- **Web** : #176 à #181, **après la mesure** (#175) : choix de la technologie (ADR), puis connexion, tableau de bord
  administrateur, catalogue, lecteur, pages publiques.
- **En attente du propriétaire** : nom de domaine et VPS ; #182 Google (domaine) ; #183 question sur l'envoi d'e-mails.
- **Essais sur la box toujours dus** : #87 (photo « Infos du flux » pendant un programme revu), #88 (photo du « Test du
  guide »), version release après le module `shared`.

Nouvelles bibliothèques (Ktor, pilote PostgreSQL, Argon2…) : toujours dans `gradle/libs.versions.toml`, avec une
version **vérifiée** (page officielle), jamais inventée.

## 7. Organisation des sessions proposée

- **Session de développement** (modèle rapide) : prend un ticket à la fois, suit ce document et les règles. Elle n'a
  **pas** l'outil advisor (constaté le 28/11) : les décisions importantes et la relecture passent par une session du
  modèle le plus fort.
- **Avis d'architecture et relecture** (modèle le plus fort) : décisions de #151, relecture des PR ; chaque
  session fusionne elle-même les siennes une fois vérifiées (#222).
- Une seule session écrit sur une branche donnée à la fois.
- **Plusieurs agents en parallèle** (sessions Claude, GitHub Copilot) : le propriétaire confie à Copilot les tickets
  étiquetés `prêt pour Copilot`. Avant de prendre un ticket, vérifier son étiquette `statut : en cours` et les PR
  ouvertes (`gh api "repos/swisaif/Tayef/pulls?state=open"`), puis le marquer « en cours » **immédiatement**. Deux
  tickets qui touchent les mêmes fichiers (ex. `AuthRoutes.kt`, une migration) ne se font pas en même temps ; numéro de
  migration : le prochain libre sur `main` au moment de la PR.
