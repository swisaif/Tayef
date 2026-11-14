# Rapport de tests (court)

Dernière exécution complète connue (2026-11-14, poste Windows, JDK 17, sans appareil) — historique : `docs/archive/TEST_REPORT_2026-11-14.md`.

| Commande | Code | Résultat |
|---|---:|---|
| `.\gradlew.bat cleanTestDebugUnitTest testDebugUnitTest` (3 passages consécutifs, ticket #47) | 0 · 0 · 0 | 1 616 tests, 0 échec à chaque passage (dont 26 nouveaux : focus d'ouverture) |
| `.\gradlew.bat lintDebug assembleDebug` (ticket #47) | 0 | lint : 0 erreur, 206 avertissements |
| `.\gradlew.bat assembleOptimized` (variante R8, ticket #44 ; non relancé pour #47) | 0 | compile et minifie sans erreur |

Aucun test d'instrumentation : rendu, focus réel, audio et Watch Next restent à valider sur la Xiaomi Box (`REMOTE_VALIDATION_CHECKLIST.md`).

Ajouter ici une ligne par passage significatif (commande · code · résumé), et remplacer les anciennes lignes plutôt que les empiler.
