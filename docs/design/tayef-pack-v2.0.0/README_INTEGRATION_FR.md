# Tayef / طيف — Pack design Android TV v2.0.0

Pack prêt à intégrer dans l’application Android TV existante.

- **Marque :** Tayef / طيف
- **Package cible :** `fr.swisaif.tayef`
- **Cible prioritaire :** Android TV, Xiaomi Box, écran 50 pouces, 1080p
- **Langues :** français et arabe, avec RTL réel
- **Parcours :** LIVE / SÉRIES / FILMS → catégories → sous-catégories → résultats → détail → lecture
- **Tri initial :** ajouts récents, du plus récent au plus ancien

> Le pack ne contient aucun contenu audiovisuel, aucune marque de fournisseur et aucun visuel tiers. Les affiches de démonstration sont abstraites et originales.

## 1. Contenu

| Dossier | Utilisation |
|---|---|
| `android/app/src/main/res/` | Ressources Android copiables : couleurs, dimensions, chaînes FR/AR, thèmes, sélecteurs de focus, icônes vectorielles, launcher et bannière TV. |
| `brand/` | Sources de l’identité : logo SVG, wordmark bilingue, icône 1024 px et bannière 320 × 180. |
| `references/` | Maquettes 1920 × 1080 : accueil, catégories, sous-catégories, résultats et accueil arabe RTL. |
| `spec/` | Jetons de design JSON et contrat de navigation YAML. |
| `templates/compose/` | Exemples Compose TV à adapter à la base existante, sans les copier aveuglément. |
| `COPILOT_TAYEF_INTEGRATION.md` | Mission autonome à donner à GitHub Copilot Agent. |

## 2. Identité visuelle

La base bleu nuit/turquoise de SWIVA est conservée pour la continuité, mais l’identité devient propre à **Tayef**, « spectre » en arabe :

- fond `#07111F` ;
- surface `#101C2E` ;
- accent de focus `#27E1C1` ;
- spectre secondaire violet `#8B5CF6` et corail `#FF6B81` ;
- texte principal `#F7FAFC` ;
- texte secondaire `#A9B4C5`.

Le logo représente trois rubans spectraux. Ne pas étirer, recolorer séparément ou ajouter une ombre permanente. L’effet lumineux est réservé aux grands visuels, jamais au texte courant.

## 3. Intégration sûre dans la base préparée par Claude

### 3.1 Avant toute copie

1. Créer une branche : `git switch -c feat/tayef-design`.
2. Compiler et tester la base existante.
3. Relever le toolkit UI réellement utilisé : Compose TV, Leanback/XML ou hybride.
4. Relever les noms déjà présents dans `res/` pour éviter d’écraser une ressource fonctionnelle.
5. Faire une copie de sauvegarde ou un commit propre.

Toutes les ressources de ce pack sont préfixées `tayef_` sauf les noms Android conventionnels `ic_launcher*`. Si le projet possède déjà une chaîne de génération d’icônes, conserver cette chaîne et y importer `brand/tayef_icon_1024.png`.

### 3.2 Copier les ressources

Depuis la racine du pack, fusionner le dossier :

```text
android/app/src/main/res/
```

vers :

```text
<projet>/app/src/main/res/
```

Ne pas remplacer en masse le dossier `res`. Fusionner fichier par fichier. En cas de conflit dans `themes.xml` ou `strings.xml`, reporter uniquement les éléments `tayef_*` et les chaînes manquantes dans les fichiers existants.

### 3.3 Manifeste Android TV

Adapter le manifeste existant au lieu de le remplacer :

```xml
<manifest ...>
    <uses-feature
        android:name="android.software.leanback"
        android:required="true" />
    <uses-feature
        android:name="android.hardware.touchscreen"
        android:required="false" />

    <application
        android:name=".TayefApplication"
        android:allowBackup="false"
        android:banner="@drawable/tayef_tv_banner"
        android:icon="@mipmap/ic_launcher"
        android:label="@string/app_name"
        android:roundIcon="@mipmap/ic_launcher_round"
        android:supportsRtl="true"
        android:theme="@style/Theme.Tayef">
        ...
    </application>
</manifest>
```

Si l’application actuelle possède déjà un thème, fusionner les couleurs et conserver les attributs techniques indispensables. `android:banner` doit pointer vers l’image exacte 320 × 180 fournie.

### 3.4 Renommer le package

Dans `app/build.gradle.kts` :

```kotlin
android {
    namespace = "fr.swisaif.tayef"
    defaultConfig {
        applicationId = "fr.swisaif.tayef"
    }
}
```

Ensuite, déplacer les packages Kotlin/Java et mettre à jour :

- imports et déclarations `package` ;
- `AndroidManifest.xml` et autorités de `FileProvider` ;
- règles ProGuard/R8 ;
- tests unitaires et instrumentés ;
- schémas Room, Hilt/KSP/KAPT et classes générées ;
- liens profonds, workers, receivers et services ;
- configuration Firebase/Google si elle existe.

**Attention :** changer `applicationId` crée une nouvelle application pour Google Play. Si une application publiée existe déjà, ne modifier l’ID qu’après validation de la stratégie de migration.

## 4. Mise en page TV 50 pouces

Les dimensions sont en `dp`/`sp`, pas en pixels. La maquette 1920 × 1080 correspond à une référence visuelle.

- marge sûre : 48 dp horizontale et 27 dp verticale ;
- corps : 16 sp ; métadonnées : 13 sp minimum ;
- cible focusable : 48 × 48 dp minimum ;
- carte catégorie : 190 × 108 dp ;
- affiche : 120 × 180 dp ;
- focus : contour turquoise 3 dp + échelle 1,06 + élévation, sans décaler la grille ;
- un seul focus visible ;
- texte principal toujours contrasté ;
- aucune action accessible uniquement au toucher ou au survol.

Le contenu important reste dans la zone sûre. Vérifier l’overscan réel de la Xiaomi Box et le réglage de mise à l’échelle du téléviseur.

## 5. Parcours et navigation télécommande

### Accueil

Trois entrées fortes et stables : **LIVE**, **SÉRIES**, **FILMS**. À l’ouverture, restaurer la dernière section et la dernière carte focalisée si l’état est encore valide.

### Catalogue

1. Type : LIVE / SÉRIES / FILMS.
2. Catégorie.
3. Sous-catégorie.
4. Résultats triés par ajout récent.
5. Détail.
6. Lecteur.

Si la source ne fournit pas de sous-catégories, afficher une sous-catégorie synthétique **Tout** plutôt qu’un écran vide. Ne pas inventer de genre à partir du titre.

### Contrat D-pad

- `↑ ↓ ← →` : déplacement géométrique, sans boucle implicite ;
- `OK` : ouvrir ou exécuter l’action principale ;
- `BACK` : lecteur → détail → résultats → sous-catégorie → catégorie → accueil ;
- retour : restaurer l’élément précédemment focalisé et la position de défilement ;
- `MENU`, si disponible : tri et filtres ;
- aucun piège de focus dans les carrousels ou boîtes de dialogue.

Le contrat complet se trouve dans `spec/navigation_contract.yaml`.

## 6. Tri par ajouts récents

Le tri par défaut des résultats doit être déterministe :

```text
added_timestamp DESC
puis source_order ASC
puis normalized_title ASC
```

- accepter les timestamps Unix en secondes ou millisecondes ;
- considérer les valeurs nulles ou invalides comme les plus anciennes ;
- ne jamais trier lexicographiquement un timestamp brut ;
- conserver l’ordre stable à égalité ;
- afficher « Ajouté aujourd’hui », « hier » ou une date localisée sans modifier la valeur source.

## 7. Français, arabe et RTL

- `values/strings.xml` : français ;
- `values-ar/strings.xml` : arabe ;
- `android:supportsRtl="true"` obligatoire ;
- utiliser `start/end`, jamais `left/right`, dans les layouts ;
- en Compose, préférer `Arrangement.Start/End` et laisser `LayoutDirection` piloter l’interface ;
- les icônes directionnelles retour/chevron doivent être miroir en RTL ; les icônes lecture, volume et média ne le sont pas ;
- tester avec l’arabe comme langue système, pas seulement en remplaçant les textes.

Pour les sous-titres : sélectionner automatiquement une piste arabe si la préférence utilisateur l’autorise, mais toujours permettre de choisir **désactivé**, arabe ou une autre piste.

## 8. Recherche approximative FR/AR

Normaliser pour la comparaison, sans altérer le texte affiché :

- casse, espaces répétés et ponctuation ;
- diacritiques français ;
- tatweel et harakats arabes ;
- variantes arabes courantes (alif, ya/alif maqsura) dans une clé de recherche dédiée ;
- classement : préfixe exact, sous-chaîne, tokens, puis distance floue bornée.

Lancer le calcul hors du thread UI, avec debounce. Ne pas journaliser les identifiants serveur ni les requêtes privées en production.

## 9. Ressources principales

- `@drawable/ic_tayef_logo`
- `@drawable/tayef_tv_banner`
- `@drawable/bg_tayef_focus`
- `@drawable/bg_tayef_button_primary`
- `@drawable/bg_tayef_spectrum`
- `@drawable/tayef_placeholder_poster`
- `@drawable/tayef_placeholder_backdrop`
- `@drawable/tayef_placeholder_channel`
- `@color/tayef_accent`
- `@dimen/tayef_safe_horizontal`

Le dossier `drawable` contient 22 icônes VectorDrawable préfixées `ic_tayef_`.

## 10. Contrôles avant validation

- build Debug réussi ;
- installation et lancement sur Xiaomi Box ;
- navigation complète sans souris ;
- focus visible sur chaque action ;
- retour et restauration de focus testés à chaque niveau ;
- FR et AR/RTL testés ;
- textes longs sans troncature bloquante ;
- tri récent vérifié avec timestamps valides, nuls et invalides ;
- TalkBack : libellés utiles, pas de lecture décorative ;
- aucun secret, URL avec identifiants ou mot de passe dans les logs ;
- bannière et launcher visibles dans l’écran d’accueil Android TV.

## 11. Commande minimale pour GitHub Copilot

Copier `COPILOT_TAYEF_INTEGRATION.md` à la racine du dépôt, puis donner à Copilot Agent :

```text
Lis entièrement COPILOT_TAYEF_INTEGRATION.md. Inspecte d’abord la base existante préparée par Claude, puis applique le pack Tayef sans recréer ce qui fonctionne. Exécute les tests et poursuis jusqu’aux critères de sortie.
```
