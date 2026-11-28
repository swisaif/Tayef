---
applyTo: "shared/**"
---
# Module shared (règles et modèles partagés)

- Kotlin pur sur la JVM (#152) : règles (`domain/**`) et modèles (`Models.kt`, `CatalogStore.kt`, `JsonListReader.kt`, `Attempt.kt`) utilisés par la box (`app`) et par le futur serveur de Tayef web (#151). Tout changement ici touche les deux.
- Jamais de dépendance Android (ni `android.*`, ni `androidx.*`, ni Media3, ni Room, ni ressources `R`). Ce qui en dépend reste dans `app`.
- Le code tourne sur la box (Android 7, API 24) mais compile avec le JDK, et Lint ne vérifie pas les niveaux d'API d'un module JVM : n'utiliser que des fonctions présentes sur Android 7. Interdits notamment : `java.time` et `java.nio.file` (API 26), `java.util.Base64` (API 26), `java.util.concurrent.Flow` (API 30). `SharedModuleApiTest` (dans `app`) refuse les plus courants ; en cas de doute, vérifier le niveau d'API dans la documentation Android.
- Compose : `shared` n'est pas compilé par le compilateur Compose, donc ses classes n'ont pas d'information de stabilité. `app/compose-stability.conf` liste celles qui sont stables (immuables, `val` de types stables), comme quand elles étaient compilées dans `app` : sans elle, l'écran les juge instables et se redessine plus souvent. Une nouvelle classe immuable passée à un composable s'y ajoute ; `SharedComposeStabilityTest` refuse un nom inconnu ou une classe avec un champ modifiable.
- Compilé deux fois : par la box (Kotlin 2.0.21) et par le serveur (Kotlin du serveur, #155). Aucune fonction du langage plus récente que Kotlin 2.0 ; après un changement ici, lancer aussi `./gradlew -p server test`.
- Mêmes paquets qu'avant le déplacement (`fr.swisaif.tayef.domain…`, `fr.swisaif.tayef.data`) : déplacer un fichier entre `app` et `shared` ne change aucun import.
- Bibliothèques : seulement celles du catalogue de versions (`gradle/libs.versions.toml`) ; kotlinx.serialization et coroutines sont exposées à `app` (`api`).
- Tests : pour l'instant dans `app/src/test` (même commande `./gradlew testDebugUnitTest`). Un test qui lit les sources par leur chemin cherche les règles dans `shared/src/main/kotlin`.
