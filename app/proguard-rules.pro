# Règles R8 de la variante « optimized » (voir app/build.gradle.kts). Les bibliothèques (Room, Compose, Media3, OkHttp,
# Coil, DataStore, kotlinx.serialization, Navigation) fournissent leurs propres règles « consumer » ; on ne garde ici
# que ce qui est propre à l'application.

# Valeurs d'énumération persistées par leur NOM (colonne `type` de la base, DataStore, chemin de session `local:…`) :
# R8 ne doit jamais les renommer, sinon `valueOf("MOVIE")` échouerait sur des données déjà enregistrées.
-keepclassmembers enum fr.swisaif.tayef.** { *; }

# kotlinx.serialization : DTO du serveur, instantanés de session, favoris, routes de navigation typées (@Serializable).
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class fr.swisaif.tayef.** {
    *** Companion;
}
-keepclasseswithmembers class fr.swisaif.tayef.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class fr.swisaif.tayef.**$$serializer { *; }

# Routes de navigation : petites classes sérialisables résolues par leur type.
-keep class fr.swisaif.tayef.ui.navigation.** { *; }

# Focus Compose : sous R8 la navigation ↓/↑ sautait la rangée « Continuer la lecture » de l'Accueil (constaté sur la box,
# absent en debug). La recherche de focus compare des FocusRequester spéciaux (Default, Cancel) par identité.
-keep class androidx.compose.ui.focus.** { *; }

# Traces d'erreur lisibles.
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

