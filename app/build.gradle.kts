plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.baselineprofile)
}

val tayefServerBaseUrl = providers.gradleProperty("tayefServerBaseUrl").orElse("").get()

// Room : le schéma est exporté dans le dépôt (app/schemas) pour écrire et tester les migrations.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

android {
    namespace = "fr.swisaif.tayef"
    compileSdk = 35

    defaultConfig {
        applicationId = "fr.swisaif.tayef"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "TAYEF_SERVER_BASE_URL", "\"${tayefServerBaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signé avec la clé debug pour pouvoir l'installer directement sur ta TV.
            signingConfig = signingConfigs.getByName("debug")
        }
        // « release » est désormais réduite par R8 (validée sur la box, ticket #51). « optimized » reste un alias de même
        // configuration (mêmes règles proguard-rules.pro). Les tests unitaires ne sont exécutés que sur « debug » (voir
        // androidComponents plus bas).
        create("optimized") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.tv.material3.ExperimentalTvMaterial3Api",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
            "-opt-in=kotlinx.coroutines.FlowPreview",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    testOptions {
        // Robolectric : les tests Room (SQLite réel) s'exécutent sur la JVM, sans appareil.
        unitTests.isIncludeAndroidResources = true
    }

    // Les schémas exportés (app/schemas) servent d'« assets » aux tests de migration Room (MigrationTestHelper sous
    // Robolectric lit les assets de la variante debug ; ils n'entrent jamais dans l'APK release).
    sourceSets {
        getByName("debug").assets.srcDir("$projectDir/schemas")
        // « optimized » reprend les sources de « release » (pré-remplissage de développement absent).
        getByName("optimized").java.srcDir("src/release/java")
    }
}

// Tests et instrumentation : uniquement sur « debug » (un seul jeu de tests, pas de doublon pour la variante optimisée).
androidComponents {
    beforeVariants(selector().withBuildType("optimized")) { variant ->
        variant.enableUnitTest = false
        variant.enableAndroidTest = false
    }
}

dependencies {
    // Ticket #152 : règles et modèles (domain, Models, CatalogStore, JsonListReader), mêmes paquets qu'avant.
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    // Ticket #52 : installe le Baseline Profile (code précompilé des parcours principaux) sur la box.
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.tv.material)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.datastore.preferences)

    // Watch Next (accueil système Android TV) : WatchNextProgram, TvContractCompat.
    implementation(libs.androidx.tvprovider)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Pagination : listes du catalogue par pages (PagingSource sur l'index local), jamais chargées en entier.
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.paging.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    // Tests d'interface Compose exécutés sur la JVM avec Robolectric (focus, touches de télécommande), sans appareil.
    // Versions : celles de la BOM Compose. ui-test-manifest déclare l'activité de test dans le manifeste de debug.
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

// Ticket #152 : stabilité, pour Compose, des classes du module shared (compilées hors de app) : voir compose-stability.conf.
composeCompiler {
    stabilityConfigurationFile = layout.projectDirectory.file("compose-stability.conf")
}

// Ticket #149 : `-PtestCpus=2` simule une machine à 2 processeurs pour les tests (JVM de test seulement). Les tests de
// ViewModel qui dépendent de l'ordre de plusieurs fils (calcul hors du fil principal) n'échouaient que sur de petites
// machines : c'est ainsi que la course de `BrowseViewModel.publish` a été reproduite. Absent = comportement habituel.
tasks.withType<Test>().configureEach {
    (findProperty("testCpus") as String?)?.let { jvmArgs("-XX:ActiveProcessorCount=$it") }
}

// Ticket #52 : le profil généré (app/src/main/generated/baselineProfiles) est inclus dans les versions release et
// optimized. Génération : voir docs/BASELINE_PROFILE.md (émulateur Android TV 13+ ; la box sous Android 9 non rootée ne
// peut pas générer, mais profite du profil et sert aux mesures).
baselineProfile {
    saveInSrc = true
    automaticGenerationDuringBuild = false
}