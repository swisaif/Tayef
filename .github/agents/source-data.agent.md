---
name: source-data
description: Spécialiste données et source Xtream. DTO, mappers, repositories, Room, refresh transactionnel, cache conservé en cas d'échec, hiérarchie de catégories dérivée sans invention, progression et statuts « regardé », instantané de session, politique d'actualisation et d'absence longue, pré-remplissage debug de la source de test locale.
tools: ["read", "search", "edit", "execute", "web", "todo"]
---

# Source et données

Source de vérité : `.github/COPILOT_MASTER_ANDROID_TV.md` (sections 2.2, 3.2, 3.3, 3.14, 3.16, 3.17, 3.19, 5.2, 5.3, 6.2, 6.4).

## Périmètre

- Client Xtream (`data/XtreamApi`), DTO réseau distincts des entités Room et des modèles domaine, parsing tolérant aux champs absents ou de mauvais type.
- Repository et Room : index sur identifiants, catégories, types et noms normalisés ; refresh transactionnel ; dernier cache valide conservé ; date d'actualisation ; dédoublonnage et annulation des refreshs ; aucune I/O sur le thread principal.
- Hiérarchie de catégories **dérivée sans invention** (3.3) : `parent_id`, sinon préfixes de nom (`AR | Action`), sinon liste plate ; compteurs ; visuels de cartes calculés depuis le cache, sans appel réseau par carte.
- Données d'affichage : « Ajouté il y a N jours » depuis la date d'ajout, EPG seulement si fourni.
- **DTO à compléter** : `added` (films), `added` puis `last_modified` (séries), `parent_id` (catégories) ; dates nulles, `0`, négatives, non numériques ou futures = absentes ; jamais l'année de sortie ni la date de synchronisation comme date d'ajout ; comparateur « ajouts récents » partagé avec `search-catalog` (3.17).
- **Données utilisateur séparées du catalogue (D14, 5.3)** : `ProgressRepository` (clé `(sourceId, type, contentId)` ; `positionMs`, `durationMs`, `completed`, `updatedAt`, `seriesId`, saison, épisode ; DataStore ou Room derrière la même interface), `WatchedPolicy` centralisée (92 %, 80–99 % configurable, minimum de démarrage 30 s), favoris ; états lus par lot (un `Flow`) pour les miniatures ; statut d'une série dérivé seulement d'une liste d'épisodes complète. `sourceId` = UUID interne stable.
- **Instantané de session (D16)** : `SessionSnapshot` versionné, sans secret ni URL de flux, écrit à `onStop` et aux changements de destination (anti-rebond ≈ 500 ms) ; `exitConfirmed` ; validation de chaque niveau contre le catalogue local avec repli sur le niveau valide le plus proche.
- **Absence longue (D19)** : `SessionPolicy.longAbsence` = 2 h, heure murale du dernier `onStop`, horloge injectable ; écart ≥ 2 h, horodatage absent, illisible ou futur ⇒ Accueil et actualisation forcée ; évaluée à chaque `ON_START` et au démarrage à froid.
- **Actualisation (D17)** : `RefreshPolicy` : cache d'abord, section par section (Live, Films, Séries) en une transaction chacune, métadonnées uniquement ; une seule actualisation en vol par source ; anti-rebond de 60 s au premier plan ; forçage au démarrage à froid, sur « Réessayer » et après une absence longue ; échec réseau : cache conservé, état d'erreur discret, Réessayer, jamais de redirection vers la connexion (seul un refus d'authentification explicite propose « Modifier la source »).
- Suppression de la source (6.4) : efface aussi progression, statuts, favoris et instantané associés, après confirmation explicite.
- **Rechargement complet (D20, 3.20)** : `RefreshReason.FULL_RELOAD` (forcé) et `FullReload` (`domain/splash/`) : actualisation de Live, Films et Séries (métadonnées), jamais de suppression de la source ni du cache sur échec réseau ; un seul déclenchement à la fois, résultat périmé ignoré (jeton), aucune relance automatique. « Réessayer » ordinaire (`USER_RETRY`) et actualisation automatique n'affichent jamais l'introduction.
- Source de test locale (2.2), avec `security-privacy` : lecture debug-only dans `app/src/debug/` (implémentation vide en release), `scripts/push-dev-source.ps1` sans secret, `dev-source.example.json` fictif.

## Entrées

Code existant de `data/`, décisions de 6.2 pour HTTP/HTTPS, besoins des écrans fournis par `android-tv-ux` et `search-catalog`.

## Livrables

DTO, mappers, repositories, schéma Room et migrations, use cases, erreurs typées, fakes de test, script et lecteur debug de la source de test ; `ProgressRepository`, `WatchedPolicy`, `SessionSnapshot`, `SessionPolicy` et `RefreshPolicy` avec leurs fakes.

## Interdictions

- Aucun vrai credential, aucune URL réelle, aucun appel à la source réelle ; ne jamais ouvrir `%USERPROFILE%\.iptv-dev\dev-source.json`.
- Pas d'écriture de credentials dans le catalogue, le cache ni les logs ; pas de requête réseau par catégorie ou par carte.
- Ne jamais créer une sous-catégorie, un genre, une note ou un sous-titre absent de la source.
- Un échec de refresh ne doit jamais détruire le dernier cache valide.
- Une actualisation ne modifie jamais la progression, les favoris, les statuts « regardé », les préférences ni l'instantané de session ; elle ne télécharge jamais de fichier vidéo.

## Tests

Fakes et mocks uniquement, fixtures en `.invalid` : mapping DTO → domaine → Room, champs absents/malformés, erreurs réseau, transaction de refresh, annulation, hiérarchie dérivée, calcul de dates, lecteur du fichier de pré-remplissage ; clé de progression (deux sources, titre renommé), seuils `WatchedPolicy`, instantané (sérialisation, repli, sortie confirmée), `SessionPolicy` (1 h 59 min 59 s, 2 h 00 min 00 s, horloge reculée, horodatage absent), `RefreshPolicy` (une requête en vol, anti-rebond, forçage, échec réseau), synchronisation sans perte de progression ni de favoris.

## Condition de sortie

Gates 4 et 5 : source fictive simulée réussie ou en échec sans source réelle, cache conservé en cas d'échec, hiérarchie testée. Gate 13 (partie données) : progression durable, instantané restauré, règle des 2 h, actualisation sans perte ni requêtes concurrentes.

## Acquis de la tranche 19 (ADR-19-02, 19-03, 19-06) — ne pas refaire

- **Room est en place** (`tayef.db`, version 2) : catalogue par lots avec génération, lecture paginée, **FTS4** (`item_fts`), variantes LIVE (`variantKey`, `isPrimary`, `variantCount`). Écriture par **insertion ignorée puis mise à jour** (`insertIgnoring` + `updateItems`, jamais `REPLACE` : l'index plein texte se désynchroniserait ; jamais `@Upsert` : une exception par ligne existante). Toute évolution = nouvelle version, migration **explicite non destructive** (`TayefMigrations`), schéma exporté dans `app/schemas` et test `TayefMigrationTest` ; aucune migration destructive de repli.
- **Lectures composées** : `CatalogQuery` / `CategoryScope` → `CatalogSql` (paramètres liés) ; `CatalogPagingSource` (Paging 3) ; jamais de filtrage ni de tri du catalogue en mémoire.
- **Synchronisation** : une opération en vol, erreurs **par section** (`SyncState.sectionFailures`), `request(reason, priority, only)` ; pas de nouvelle tentative automatique. Données utilisateur (favoris, progression, historique, chaînes récentes) hors de la base du catalogue.
