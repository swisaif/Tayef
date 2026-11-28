---
applyTo: "app/src/main/java/**/data/**,app/src/main/java/**/domain/catalog/**,app/src/main/java/**/domain/refresh/**,app/src/main/java/**/domain/search/**,shared/src/main/kotlin/**/data/**,shared/src/main/kotlin/**/domain/catalog/**,shared/src/main/kotlin/**/domain/refresh/**,shared/src/main/kotlin/**/domain/search/**"
---
# Données, catalogue, recherche

- Room `tayef.db` (migrations explicites et testées, schémas exportés dans `app/schemas`) ; catalogue écrit par lots avec génération : le dernier contenu valide n'est jamais détruit. FTS4 `item_fts` pour la recherche.
- `CatalogSync` : une seule synchronisation en vol, erreurs par section, métadonnées seulement (jamais les vidéos). Cache affiché d'abord, échec réseau non bloquant, jamais de redirection vers la connexion.
- Parsing JSON tolérant (`ignoreUnknownKeys`, `isLenient`, `coerceInputValues`) ; erreurs via `attempt` (`shared`, `data/Attempt.kt`) / `toUserMessage` (`app`, `data/Util.kt`). Les grandes listes (Direct, Films, Séries) passent par `JsonListReader` (#136) : lecture en flux des seuls champs utiles, même tolérance, vérifiée contre kotlinx par `JsonListReaderTest` ; ne pas revenir à un arbre JSON par élément.
- Dates : `added` (films), `added` puis `last_modified` (séries, repli signalé) ; nulles, 0, négatives, futures = absentes ; jamais l'année de sortie ni la date de synchro. Tri « ajouts récents » décroissant, invalides en dernier, départage stable.
- Classements (`LiveCategoryRanking`, groupes Séries/Films) : règles centralisées dans `domain/catalog`, testées, calculées hors des composables. Noms et ids serveur conservés ; aucune attribution (Netflix, pays, événement) inventée ; recoupements sans doublon interne ni duplication en base.
- Recherche locale : normalisation `SearchTextNormalizer` (casse, accents FR, harakat/tatweel AR) ; exact > préfixe > début de mot > sous-chaîne.
- Données utilisateur (progression, favoris, historique, recherches) séparées du catalogue, clé `(sourceId, type, id)`, jamais le titre. Suppression de la source = tout effacer après confirmation.
