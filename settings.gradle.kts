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
// Ticket #52 : génération du Baseline Profile et mesures du démarrage et du défilement (Macrobenchmark).
include(":baselineprofile")
