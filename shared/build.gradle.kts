// Ticket #152 : règles et modèles de Tayef en Kotlin pur (JVM), sans dépendance Android. Utilisés par la box (app) et
// par le futur serveur de Tayef web (#151). Mêmes paquets qu'avant leur déplacement : aucun import ne change dans app.
//
// Contrainte : ce module compile avec le JDK, mais son code tourne aussi sur la box (Android 7, API 24). Lint d'Android ne
// vérifie pas les niveaux d'API d'un module JVM : SharedModuleApiTest (app) refuse les fonctions du JDK absentes
// d'Android 7 les plus courantes (java.time, java.nio.file…) ; la règle est écrite dans .github/instructions/shared.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            // Fonctions du JDK 17 seulement, quel que soit le JDK qui lance Gradle (21 ici, 17 sur le poste Windows) : un
            // JDK plus récent pourrait sinon lier un appel à une fonction absente de la box (ex. List.removeFirst, JDK 21).
            "-Xjdk-release=17",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
            "-opt-in=kotlinx.coroutines.FlowPreview",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }
}

dependencies {
    // Types de ces bibliothèques visibles dans l'API du module (@Serializable, Flow, suspend) : exposés à app.
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)
}
