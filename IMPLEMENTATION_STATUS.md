# État d'implémentation (court)

Garder ce fichier sous ~60 lignes : l'état actuel seulement. Le suivi des tâches se fait dans les tickets GitHub (tableau de bord #16). Historique détaillé : `docs/archive/IMPLEMENTATION_STATUS_2026-11-14.md`.

| Zone | État | Reste à vérifier |
|---|---|---|
| Modules (#152) | `app` (la box) + `shared` (règles et modèles en Kotlin JVM, mêmes paquets, préparé pour le serveur de Tayef web #151) ; garde-fou API 24 `SharedModuleApiTest` | Version réduite (R8) sur Xiaomi Box après le déplacement |
| Serveur web (#155, #157, #160, #163) | `server/` : compilation séparée (Kotlin 2.3, Ktor 3.6), PostgreSQL (migrations Flyway), `/api/health` ; comptes : demande, validation par l'administrateur (API), connexion, sessions, Argon2id, limite d'essais (ADR-151-02) ; abonnement Xtream chiffré par compte (AES-256-GCM, clé `TAYEF_CREDENTIALS_KEY` hors base, ADR-151-03), vérifié chez le fournisseur avant d'être enregistré, `source_id` comme la box, garde d'adresse SSRF et client sortant unique `GuardedClient` (ADR-151-04) ; tests contre PostgreSQL réel (`./gradlew -p server test`) | Pas d'interface ni d'e-mail ; vérification jamais essayée contre un vrai fournisseur (faux serveur local seulement) ; Docker, HTTPS, VPS (hébergeur non choisi) |
| Navigation (D22) | `BrowseScreen` par grands groupes + filtres, Paging 3 ; focus d'ouverture gardé (`OpeningFocus` : carrousel, premier contenu, « Filtres » si vide ; jamais après un appui, #47, JVM) | Xiaomi Box : focus d'ouverture (#47, #42), défilement, restauration |
| Visuels des groupes (#8) | `GroupCovers` (domaine, testé) : un visuel par groupe, tiré de la base locale (catégories, plus récents, mieux notés), sans réseau ni fiche détaillée ; choisi une fois, stable ; repli local | Rendu réel du carrousel sur Xiaomi Box |
| Catalogue | Room `tayef.db` v6, FTS4, `CatalogSync` par section ; langue des films et séries (étiquette du titre, `ContentLanguage`), autres que FR/EN/AR masquées par défaut (#108). Performance : recherche et actualisation corrigées (jointure FTS en ordre forcé, déclencheurs FTS limités aux changements de titre, validation des variantes en une requête ; resynchronisation : lignes inchangées ni recalculées ni réécrites, version des règles calculées dans `sync_state` (#132) ; colonnes calculées en un passage et réparties sur les cœurs, lots de 10 000 après un premier de 1 000 (#134) ; listes du serveur lues en flux sans arbre JSON, seuls les champs utiles (`JsonListReader`, #136) ; sondes `CatalogPerfProbeTest` et `ResyncProbeTest`, JVM ; diagnostic de synchronisation dans Réglages, #123/#130) | Mémoire et premier affichage sur appareil ; durée réelle d'une première charge et d'une actualisation sur la box (non mesurée) ; effet du filtre de langue sur la box |
| Stockage (#61) | Cache d'images borné à 64 Mo (`ImageStorage`) ; journal WAL : `journal_size_limit` 512 Ko + `wal_checkpoint(TRUNCATE)` après chaque actualisation validée ; compactage `VACUUM` conditionnel hors synchro et hors lecture (`StoragePolicy`, `StorageUpkeep`) ; place occupée et « Vider le cache d'images » dans Compte (JVM) | Mesure réelle sur Xiaomi Box (`adb shell run-as fr.swisaif.tayef du -h -d 1`) ; `-wal` ramené à 0 octet sur appareil |
| Lecteur (D13) | Barre à 4 contrôles, panneau audio / sous-titres, repli HLS → TS ; Retour en un seul appui (#12, JVM) | Retour réel sur Xiaomi Box (#12) ; bug #13 (focus épisodes) |
| Progression / reprise (D14) | `ProgressRepository`, `WatchedPolicy` 92 % | Épisodes et statut de série sur appareil |
| Sortie / continuité (D15, D16, D19) | « Quitter Tayef ? », `SessionSnapshot`, règle 2 h | Règle 2 h sur appareil |
| Introduction (D20) | `SplashPolicy`, son, fenêtre ≤ 4 s | Rendu et synchro son sur appareil |
| Favoris / historique (D21, D23) | Menu d'appui long, favoris des fiches, 6 recherches récentes | Appui long réel sur télécommande Xiaomi |
| Watch Next (D23) | `tayef://resume/<jeton>`, `WatchNextSync` ; diagnostic dans Réglages → « Accueil Android TV » (#50). Xiaomi TV Box S 3ᵉ gén. (Google TV) : 6 prévues · 6 publiées, aucune erreur, aucune retirée, mais l'accueil Google TV ne les affiche pas (Google demande Engage SDK pour Google TV, accès sur liste blanche Google) | Lanceur Android TV classique (ex. Mi Box S 1ʳᵉ gén.) |
| i18n | FR + AR ; ~45 littéraux français hérités (Login, Compte, fiches, grilles) | Relecture de l'arabe |
| Sécurité | Identifiants en clair dans DataStore ; `usesCleartextTraffic="true"` | Keystore AES-GCM ; HTTPS par défaut |

## Problèmes connus

- Tests instables (#149) : causes trouvées et corrigées. `BrowseViewModelTest` : `BrowseViewModel.publish` lisait `loading` avant de l'écrire (course quand la fin du premier chargement reprend sur un autre fil que le constructeur), corrigé et gardé par un test de répétition ; `DetailFavoritesTest` : première écriture d'un DataStore neuf croisant sa première lecture, évitée par une lecture préalable dans `DataStoreFixture` (mécanisme interne à DataStore 1.1.7, non isolé dans son code). Reproduction : `./gradlew testDebugUnitTest -PtestCpus=2` ; `app/build/timeout-diagnostics.txt` garde l'état des fils au moment d'un délai. DataStore 1.1.7 : lire pendant la toute première écriture d'un fichier ne lève plus `FileNotFoundException` (#44, `DataStoreFirstWriteRaceTest`). Deux échecs de `DatabaseMaintenanceTest` (taille du WAL, `auto_vacuum`) constatés sur le poste Windows de développement, déjà présents avant #149 et sans rapport (non vérifiés sous Linux).
- Lint : 0 erreur, 206 avertissements.

## Prochaine action

Tickets du tableau de bord #16, en commençant par le bug #13 (le #12 attend la validation sur Xiaomi Box).
