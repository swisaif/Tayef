# Baseline Profile et mesures de performance (ticket #52)

Le **Baseline Profile** liste le code utilisé au démarrage et pendant le parcours type (Accueil → section → défilement).
Android le précompile dès l'installation : démarrage et défilement plus fluides, dès la première ouverture, sur la box.
Il ne sert que dans les versions **non débogables** (`release`, `optimized`) : pas dans l'APK debug.

## 1. Générer le profil (une fois, puis après de gros changements d'écrans)

La génération demande un appareil **Android 13 ou plus** (ou rooté). La Xiaomi Box (Android 9, non rootée) ne peut pas
générer ; on utilise un **émulateur Android TV** sur le PC. Le profil obtenu vaut pour tous les appareils, box comprise.

1. Android Studio → *Device Manager* → créer un appareil **Television (1080p)**, image système **Android 13 (API 33)** ou
   plus, **sans** Google Play (image « Google APIs » ou AOSP, pour pouvoir passer root).
2. Démarrer l'émulateur, puis, dans Tayef sur l'émulateur, **configurer une source** (sinon le profil ne couvre que le
   démarrage et l'écran de connexion). Rien de cette source n'est enregistré dans le dépôt.
3. Sur le PC, à la racine du projet :

   ```
   .\gradlew.bat :app:generateBaselineProfile
   ```

4. Le profil est écrit dans `app/src/main/generated/baselineProfiles/`. Le relire (seulement des noms de classes et de
   méthodes de Tayef et des bibliothèques), puis le **commiter** dans une PR.

## 2. Mesurer sur la box (avant / après)

1. Activer le débogage ADB sur la box, la relier : `adb connect <adresse de la box>` (adresse locale, jamais dans le dépôt).
2. Vérifier qu'une source est configurée dans Tayef sur la box.
3. Lancer :

   ```
   .\gradlew.bat :baselineprofile:connectedBenchmarkReleaseAndroidTest
   ```

4. Résultats : `baselineprofile/build/outputs/connected_android_test_additional_output/` (fichiers JSON et traces).
   Comparer `startupWithoutProfile` / `startupWithProfile` (temps jusqu'à la première image, `timeToInitialDisplayMs`) et
   `scrollWithoutProfile` / `scrollWithProfile` (`frameDurationCpuMs`, images trop longues).

Reporter les chiffres dans le ticket ou la PR. **Aucun chiffre n'est inventé** : sans mesure sur la box, on écrit
« non mesuré ».

## Contenu

- `baselineprofile/` : module de test (Macrobenchmark) avec le parcours type (`TayefJourney.kt`), le générateur
  (`BaselineProfileGenerator.kt`) et les mesures (`TayefBenchmarks.kt`).
- `app` : `androidx.profileinstaller` installe le profil ; `baselineProfile { saveInSrc = true }` garde le profil dans les
  sources pour qu'il soit relu en PR.
