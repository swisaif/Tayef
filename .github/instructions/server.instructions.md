---
applyTo: "server/**"
---
# Serveur de Tayef web (Ktor, PostgreSQL)

- **Compilation séparée** de la box (#155, ADR-151-01) : `bash ./gradlew -p server test` depuis la racine. Kotlin et Ktor
  du serveur dans `server/gradle/libs.versions.toml` (Kotlin = celui avec lequel Ktor est construit), jamais dans le
  catalogue de la box. Toute version est vérifiée sur Maven Central avant d'être écrite ; bibliothèques au plus Java 17
  (classes de niveau 61), `-Xjdk-release=17`.
- `shared` est compilé deux fois : par la box (Kotlin 2.0.21) et par le serveur (sorties dans `server/build/shared`). Son
  code doit compiler avec les deux : aucune fonction du langage plus récente que Kotlin 2.0.
- **Secrets** : configuration par variables d'environnement seulement (`ServerConfig`) ; aucun secret dans le dépôt, les
  tests (fixtures `example.invalid`, `fixture_user`, `fixture_password_not_real`), les réponses ou le journal.
  `DatabaseConfig` ne s'affiche jamais en clair.
- **Jamais de secret ni de jeton dans le chemin d'une route** (le journal garde le chemin ; les adresses Xtream mettent
  justement l'utilisateur et le mot de passe dans le chemin) : un secret passe dans un en-tête, un cookie ou le corps.
- **Journal** : méthode, chemin **sans paramètres** et code (`requestLogLine`) ; jamais une adresse Xtream ni le message
  d'une exception réseau ou base (ils peuvent contenir des identifiants) : seulement le type d'erreur et le chemin.
- **Réponses** : erreurs génériques (`ErrorBody`) ; jamais d'identifiant ni d'adresse Xtream envoyés au navigateur.
  En-têtes : `X-Robots-Tag: noindex`, `nosniff`, `DENY`, `no-referrer` ; `robots.txt` interdit tout.
- **Base** : seulement par `Database` (pool) ; requêtes paramétrées (`PreparedStatement`), jamais de texte saisi collé
  dans le SQL. Migrations Flyway numérotées dans `src/main/resources/db/migration`, jamais modifiées une fois fusionnées,
  livrées avec le code et les tests qui utilisent leurs tables.
- **Sessions** : côté serveur, jeton opaque en cookie protégé et révocable en base ; ne pas utiliser les cookies de
  session chiffrés de Ktor (faille de falsification connue dans les versions anciennes).
- **Comptes** (ADR-151-02) : mots de passe seulement par `PasswordHasher` (Argon2id, paramètres OWASP), jamais
  journalisés ni renvoyés ; même réponse pour une adresse connue ou inconnue ; statut du compte vérifié à chaque requête ;
  toute route qui modifie quelque chose vérifie l'origine (`sameOrigin`) ; routes d'administration testées en anonyme,
  en utilisateur et en administrateur.
- **Tests** : contre une vraie base PostgreSQL (`TestDatabase`, démarrée par les tests, sans Docker) ; jamais de
  simulation du SQL ; si la base ne démarre pas, les tests échouent. Une règle de sécurité (journal, réponses) a son test,
  prouvé en introduisant volontairement la fuite.
- **Abonnements Xtream** (ADR-151-03) : adresse, utilisateur et mot de passe ne se déchiffrent que par `CredentialCipher` (appelé par `SubscriptionService.credentials`) ; ne jamais journaliser ni renvoyer le résultat ; chiffrés ensemble, liés au compte, nonce neuf à chaque écriture. Clé : `TAYEF_CREDENTIALS_KEY` (32 octets en base64), jamais en base ni dans Git. Toute classe qui porte un secret a un `toString` masqué, et aucune erreur ne recopie la saisie (`URI`, base64 et JSON la citent).
- **Connexions sortantes** (ADR-151-04) : toute connexion à une adresse saisie par un utilisateur (vérification, catalogue, images, relais) passe par `GuardedClient` (garde d'adresse sur les octets résolus, aucun proxy, redirections revérifiées, délais et taille bornés) ; jamais un autre client HTTP dans `server/`. Le bouclage n'est permis que par le paramètre de test `allowLoopback`. Les tests des adresses refusées passent par le vrai client et attendent `Blocked` (pas `Unreachable`).
- **Catalogue** (ADR-151-05) : une copie par `source_id`, remplacée **en une transaction** (échec = ancienne copie intacte), lue en flux par `GuardedClient.read` + `JsonListReader` de `shared` ; avant d'écrire ou de supprimer un abonnement, arrêter sa synchronisation (`SubscriptionChangeListener`) ; tâches de fond dans la portée de `CatalogSync`, jamais dans la requête ; **jamais le message d'une exception dans le journal** (le type seulement) ; aucune route ne rend les adresses de logos ou de flux. Un ticket qui ajoute une section (films, séries) réutilise ces classes.
- **Films, séries, épisodes** (ADR-151-06) : une section du catalogue = une entrée de `CatalogSection` (une transaction, une copie par section) ; un champ absent de la source est `NULL` en base, jamais une valeur d'affichage par défaut ; le titre reste brut ; les fiches de séries (`series_info`, `series_episode`) sont liées à l'**abonnement** ; toute nouvelle table du catalogue entre dans `CATALOG_TABLES`.
- **Images** (ADR-151-07) : `/img/{largeur}/{référence}` ne prend **jamais une adresse** : la référence désigne un élément de la copie du compte ; téléchargement par le `GuardedClient` du relais seulement ; format lu dans le contenu et dimensions lues avant le décodage ; largeurs de `ImageService.WIDTHS` ; aucune adresse d'image dans une réponse ni dans le journal. Les routes de navigation (#167) renvoient des **références** (`ImageRef`), jamais le champ `icon` ou `cover`.
- **Connexion de la box par code** (ADR-171-01) : code appareil, code affiché et jeton de box ne sont stockés que par leur **empreinte** ; jamais dans un chemin d'adresse ni dans le journal ; réponses qui en portent en `Cache-Control: no-store` ; classes qui les portent avec un `toString` masqué. Toute route de box accepte le jeton **seulement** par `DeviceService.authenticate` (compte actif vérifié à chaque appel) et reste limitée en nombre d'appels. Les routes de la box n'ont pas d'en-tête `Origin` : elles ne passent pas par `sameOrigin`.
- **Recherche** (ADR-151-08) : `search_key` = `SearchTextNormalizer.normalize` du titre brut, rempli à la synchronisation ; requête = tous les mots en préfixe de mot, jokers `LIKE` toujours échappés ; filtrée sur le `source_id` de l'abonnement actif ; la saisie (`q`) n'est jamais journalisée ni répétée dans une erreur ; les résultats donnent le titre brut et une **référence d'image** (`ImageRef`), jamais `icon` ou `cover`.
- **Navigation** (ADR-151-09) : groupes, filtres et requêtes viennent des fonctions de `shared` (`CatalogLayoutBuilder`, `BrowseQueries`), jamais réécrites ; les tests comparent à `shared` calculé sur les **données du test**, pas sur la base ; pages par curseur à clé de tri liée à l'empreinte de sa liste (400 si illisible) ; identifiants de catégories liés en paramètre ; toute clé de tri lue sous un nom à elle (`sort_key_N`). Les éléments rendus portent une **référence** d'image, jamais `icon` ou `cover`.
- **Variantes et langue** (ADR-151-10) : `variant_key`, `language`, `is_primary` sont calculés **à la synchronisation** avec les fonctions de `shared` (jamais réécrites), l'entrée affichée d'un groupe est choisie par une seule requête SQL en fin de remplacement ; **chaque lecture du catalogue passe par `Visibility`** (un seul fragment SQL, règles propres à chaque lecture, écarts internes de la box reproduits) ; toute nouvelle colonne calculée va aussi dans le `DO UPDATE SET` de la section. Les tests comparent au code de la box recopié, pas à la base.
- **Variantes d'une chaîne, versions d'une œuvre** (ADR-151-11) : `GET /api/me/variants/{type}/{id}` rend le groupe de l'élément (lui compris) par `Visibility.versions` : films et séries dans les langues affichées **sans regroupement**, Direct sans langue ; plafond de 100 ; `variantCount` n'est exposé que pour le Direct. Le relais et les lectures **par identifiant** ne passent jamais par `Visibility` (une variante non affichée doit rester lisible : le choix de qualité en dépend). Toute lecture de groupe passe par l'index `(source_id, variant_key)`.
- **Identifiant venu de l'extérieur** (#218) : une lecture du catalogue par identifiant (chemin, référence d'image décodée) passe par `CatalogStore.storable()` : un identifiant avec le caractère nul n'existe pas (404 neutre), car PostgreSQL le refuse (`PSQLException` = erreur 500). Le relais vidéo a sa propre expression régulière d'identifiant ; toute nouvelle route à identifiant a son test avec `%00`.
