# Tayef web — passation pour une nouvelle session

À lire en entier au début d'une session qui reprend Tayef (box ou web). Rédigé le 28/11/2026. L'état des PR et des
tickets peut avoir changé : le vérifier avec `gh` avant d'agir.

## 1. Le projet et le propriétaire

- **Tayef** : lecteur Xtream Codes pour Android TV (Xiaomi TV Box S 3ᵉ gén.), Kotlin, Compose for TV. FR + AR.
  Dépôt `swisaif/Tayef`. L'app ne fournit aucun contenu : chaque utilisateur ajoute son propre abonnement.
- Le propriétaire écrit en **français**, souvent vite et sans accents : répondre en français, simplement, sans jargon.
  **La performance est sa priorité.** Il teste lui-même sur la box et envoie des photos d'écran.
- Mots du propriétaire : « prend » / « prend les autres tickets » = prendre des tickets ; **« merge » = seule autorisation
  de fusionner**, PR par PR. Ne jamais fusionner sans ce mot.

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
  `POST repos/swisaif/Tayef/pulls/N/ccr/ready_for_review`. Fusion (sur « merge » seulement) :
  `PUT …/pulls/N/merge` avec le `sha` de la tête.
- Le tableau de bord #16 et les corps de tickets se modifient avec `gh api -X PATCH … -F body=@fichier` après relecture.

## 4. État au 28/11/2026

### PR ouvertes (ordre de fusion conseillé : #148, puis #150, puis #153)

| PR | Ticket | Contenu | Reste |
|---|---|---|---|
| #148 `claude/rattrapage-lecteur` | #87 | Programme revu : barre du programme, ±10 s / +30 s (dans le flux ou nouvelle adresse à la minute), reprise | Essai sur la box (photo « Infos du flux » pendant un programme revu) |
| #150 `claude/guide-mesure` | #88 | Réglages → « Test du guide » (mesure avant toute grille) | Photo du test sur la box ; la grille #88 se décide sur ces chiffres |
| #153 `claude/module-shared` | #152 | Module `shared` (règles et modèles sortis de `app`, mêmes paquets) | Vérification complète faite le 28/11 (code 0, 1885 tests, lint identique à `main`, release construite) ; reste l'essai de la version release sur la box |

| #156 `claude/serveur-squelette` | #155 | Squelette du serveur (base de la PR : `claude/module-shared`) | **Changer sa base en `main` après la fusion de #153**, avant de la fusionner |
| #154 `claude/web-passation` | #151 | Ce document | Peut être fusionnée à tout moment |

- Après chaque fusion, si #153 passe après #148/#150 : déplacer leurs nouveaux fichiers de règles
  (`domain/player/ReplaySeek.kt`, `domain/catalog/GuideQuality.kt`) dans `shared/src/main/kotlin/…`, et résoudre le
  conflit d'imports de `data/Models.kt`. Vérifier : plus rien sous `app/…/domain/` sauf `PlayerErrors.kt`,
  `bash ./gradlew :shared:compileKotlin` passe seul.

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
- **Hébergement : pas encore choisi.** Visé : un VPS en Europe (France de préférence), au mois pour l'essai, Ubuntu LTS.
  OVHcloud VPS-1 puis VPS-2 à Gravelines étaient en rupture le 28/11 (le configurateur proposait le Canada : refusé,
  la vidéo traverserait l'Atlantique). Repli possible : Hetzner (Allemagne). Hostinger seulement après une mesure
  réussie (prix intéressant contre 24 mois payés d'avance). Docker Compose, **Caddy** (HTTPS automatique), un seul domaine avec
  `/api` et `/stream`. Pare-feu (80, 443, SSH), SSH par clé seulement, mises à jour de sécurité automatiques, sauvegarde
  chiffrée de la base. Le propriétaire lance lui-même les scripts sur le VPS ; ne jamais demander l'adresse ni les clés.
- **Pages publiques** : conditions d'utilisation (chacun fournit son abonnement, Tayef ne fournit aucun contenu) et
  confidentialité (données gardées, suppression du compte).
- **En attente du propriétaire** : **nom de domaine** (nécessaire au HTTPS et à Google), choix et livraison du VPS.
  Le propriétaire a demandé de commencer le développement sans attendre le serveur.

## 6. Prochaines étapes, dans l'ordre

1. ~~#153 : vérification complète~~ : faite le 28/11 dans la session d'origine.
2. Fusions #148 → #150 → #153 **sur « merge » du propriétaire**, avec ses essais sur la box.
3. Ticket : **règles du projet pour `server/` et `web/`** (fichiers `.github/instructions/server…`, `web…`) et ADR.
4. Ticket : **étape de mesure** sur le VPS (script lancé par le propriétaire) : le fournisseur IPTV accepte-t-il ce
   serveur ? le navigateur lit-il, à travers le relais, une chaîne, un film MKV, un épisode, sur PC, Android, iPhone ?
   le serveur IPTV répond-il en https ? débit depuis l'étranger. Interface web (Compose Multiplatform web ou pages
   générées par le serveur) à trancher ici.
5. ~~Serveur : squelette~~ : fait (#155, PR #156). **Prochaine étape : les comptes** (inscription sur demande, validation
   par l'administrateur, Argon2id, sessions côté serveur révocables, limite d'essais), avec la première migration `V1`.
   Puis le tableau de bord administrateur.
6. Serveur : catalogue (synchronisation avec `JsonListReader` et les règles de `shared`), recherche, images réduites, relais.
7. Web : connexion, Direct / Films / Séries, recherche, lecteur, test de débit, reprise et favoris.
8. Box : « Compte Tayef » par code, synchronisation de la reprise et des favoris (la box reste autonome sans serveur).

Nouvelles bibliothèques (Ktor, pilote PostgreSQL, Argon2…) : toujours dans `gradle/libs.versions.toml`, avec une
version **vérifiée** (page officielle), jamais inventée.

## 7. Organisation des sessions proposée

- **Session de développement** (modèle rapide) : prend un ticket à la fois, suit ce document et les règles. Elle n'a
  **pas** l'outil advisor (constaté le 28/11) : les décisions importantes et la relecture passent par une session du
  modèle le plus fort.
- **Avis d'architecture et relecture** (modèle le plus fort) : décisions de #151, relecture des PR avant que le
  propriétaire dise « merge ».
- Une seule session écrit sur une branche donnée à la fois.
