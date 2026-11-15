// Ticket #52 : génération du Baseline Profile de Tayef et mesures (démarrage, défilement) avec Macrobenchmark.
// S'exécute sur un appareil ou un émulateur relié en adb ; jamais dans les tests unitaires.
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "fr.swisaif.tayef.baselineprofile"
    compileSdk = 35

    defaultConfig {
        // Génération : Android 9 (API 28) minimum pour Macrobenchmark ; un appareil non rooté doit être en Android 13+.
        minSdk = 28
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    targetProjectPath = ":app"
}

baselineProfile {
    // Appareil ou émulateur déjà relié en adb (aucun appareil géré par Gradle).
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}
