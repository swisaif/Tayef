---
applyTo: "app/src/test/**"
---
# Tests

- JVM + Robolectric, fakes et fixtures fictives uniquement (`https://example.invalid`). Aucune source réelle.
- Règles pures dans `domain/` testées sans Android ; horloge injectable pour les seuils (bornes exactes : 1 h 59 min 59 s / 2 h).
- `CatalogSync` : portée « premier plan » du planificateur, pas `backgroundScope`.
- Migrations Room via `MigrationTestHelper` et les schémas `app/schemas`.
- Un test qui n'a pas été exécuté n'est pas un test réussi : indiquer commande et code de sortie.
- Les événements de télécommande synthétiques ne prouvent pas le comportement du firmware Xiaomi : le signaler dans « Non vérifié ».
