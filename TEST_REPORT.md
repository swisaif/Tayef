# Rapport de tests (court)

Dernière exécution complète connue (2026-11-14, poste Windows, JDK 17, sans appareil) — historique : `docs/archive/TEST_REPORT_2026-11-14.md`.

| Commande | Code | Résultat |
|---|---:|---|
| `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --continue` | 1 | 1 439 tests, 12 échecs, tous `Browse*` (course `Dispatchers.Default`, voir `IMPLEMENTATION_STATUS.md`) |
| `.\gradlew.bat :app:assembleDebug :app:lintDebug` | 0 | lint : 0 erreur, 204 avertissements |

Aucun test d'instrumentation : rendu, focus réel, audio et Watch Next restent à valider sur la Xiaomi Box (`REMOTE_VALIDATION_CHECKLIST.md`).

Ajouter ici une ligne par passage significatif (commande · code · résumé), et remplacer les anciennes lignes plutôt que les empiler.
