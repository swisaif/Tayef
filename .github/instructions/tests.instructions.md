---
applyTo: "app/src/test/**"
---
# Tests

- JVM + Robolectric, fakes et fixtures fictives uniquement (`https://example.invalid`). Aucune source réelle.
- Règles pures dans `domain/` testées sans Android ; horloge injectable pour les seuils (bornes exactes : 1 h 59 min 59 s / 2 h).
- `CatalogSync` : portée « premier plan » du planificateur, pas `backgroundScope`.
- Migrations Room via `MigrationTestHelper` et les schémas `app/schemas`.
- Un test qui n'a pas été exécuté n'est pas un test réussi : indiquer commande et code de sortie.
- Test intermittent (n'échoue que dans la suite complète ou sur une petite machine) : le reproduire avec `./gradlew testDebugUnitTest -PtestCpus=2` (JVM de test à 2 processeurs), lire `app/build/timeout-diagnostics.txt` (`TimeoutDiagnostics` : fils et tas au moment d'un délai de 10 s dépassé), chercher la cause. Jamais allonger le délai ni ignorer le test. Un ViewModel dont le calcul reprend sur un autre fil que le constructeur (`UnconfinedTestDispatcher` comme `Main`) doit écrire son état de façon atomique : pas de valeur lue avant, écrite après.
- Les événements de télécommande synthétiques ne prouvent pas le comportement du firmware Xiaomi : le signaler dans « Non vérifié ».