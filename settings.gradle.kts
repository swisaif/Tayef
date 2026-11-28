pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Tayef"
include(":app")
// Ticket #152 : règles et modèles en Kotlin pur, partagés par la box (app) et le futur serveur de Tayef web (#151).
include(":shared")
// Ticket #52 : génération du Baseline Profile et mesures du démarrage et du défilement (Macrobenchmark).
include(":baselineprofile")
