// Ticket #155 : serveur de Tayef web (Ktor, PostgreSQL). Voir .github/instructions/server.instructions.md.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

// shared est aussi compilé par la box (autre version de Kotlin) : ses sorties vont dans server/build/shared, jamais
// dans shared/build, pour que les deux compilations ne se mélangent pas.
project(":shared").layout.buildDirectory.set(layout.buildDirectory.dir("shared"))

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        // Fonctions du JDK 17 seulement : le serveur tourne sur Java 17 ou plus, quel que soit le JDK qui compile.
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

application {
    mainClass.set("fr.swisaif.tayef.server.MainKt")
}

dependencies {
    implementation(project(":shared"))

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.default.headers)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.body.limit)
    implementation(libs.bouncycastle)
    implementation(libs.okhttp)
    implementation(libs.logback.classic)

    implementation(libs.postgresql)
    implementation(libs.hikari)
    implementation(libs.flyway.core)
    runtimeOnly(libs.flyway.postgresql)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.junit)
    // Base PostgreSQL de test démarrée par les tests eux-mêmes, sans Docker ni installation (aussi en root) : TestDatabase.
    testImplementation(libs.zonky.embedded.postgres)
    testImplementation(platform(libs.zonky.binaries.bom))
}
