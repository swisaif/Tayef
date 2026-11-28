// Ticket #155 : serveur de Tayef web (#151), compilation séparée de celle de la box, dans le même dépôt.
// Commande : bash ./gradlew -p server test (depuis la racine). Kotlin et Ktor récents ici, sans toucher la box (ADR-151-01).
// Le module shared (règles et modèles) est compilé ici avec le Kotlin du serveur, et à part par la box avec le sien.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}
rootProject.name = "tayef-server"
include(":shared")
project(":shared").projectDir = file("../shared")
