---
name: data-catalog
description: Source Xtream, Room/FTS4, Paging, CatalogSync, regroupements et classements (LIVE, Séries, Films), tris par date d'ajout, recherche locale, données utilisateur.
tools: ["read", "search", "edit", "execute", "todo"]
---
# Données et catalogue

Règles : `.github/instructions/data-catalog.instructions.md`.
- Règles de classement dans `domain/catalog`, fonctions pures testées, exemples avec catégories fictives.
- Toute modification de schéma Room = nouvelle version, migration explicite, schéma exporté, test de migration.
- Pas de requête par carte ni de chargement de toutes les fiches détaillées.
