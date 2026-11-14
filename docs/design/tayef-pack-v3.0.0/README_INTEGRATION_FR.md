# Tayef / طيف — ressources Android TV v3.0.0

Pack autonome pour intégrer l’identité Tayef dans un projet Android TV existant (`fr.swisaif.tayef`). Il contient les ressources visuelles, le son de démarrage, les chaînes FR/AR, des maquettes 1080p, des exemples Compose TV et un prompt d’intégration pour GitHub Copilot.

## Intégration rapide

1. Décompresser le pack à la racine du dépôt, sans remplacer les fichiers existants.
2. Ouvrir `COPILOT_TAYEF_INTEGRATION.md` avec GitHub Copilot Agent.
3. Donner la commande :

```text
Lis entièrement COPILOT_TAYEF_INTEGRATION.md. Inspecte le projet existant, établis le baseline, fusionne les ressources Tayef utiles sans écraser l’existant fonctionnel, adapte les samples à l’architecture réelle, puis compile, teste et documente les résultats.
```

## Arborescence

- `android-resource-overlay/` : ressources Android à fusionner dans le module applicatif réel ;
- `brand/` : logo SVG, wordmark et icône Play Store 1024 px ;
- `references/` : huit maquettes 1920×1080 et une planche d’ensemble ;
- `integration-samples/` : exemples Kotlin/Compose TV à adapter ;
- `design-tokens/` : palette, type, espaces, focus ;
- `docs/` : design system et contrat fonctionnel ;
- `licenses/` : attribution et conditions ;
- `checksums.sha256` : contrôle d’intégrité.

## Manifest Android attendu

```xml
<application
    android:theme="@style/Theme.Tayef"
    android:icon="@mipmap/ic_launcher"
    android:roundIcon="@mipmap/ic_launcher_round"
    android:banner="@drawable/tayef_tv_banner"
    android:supportsRtl="true">
```

Le thème de démarrage exact dépend de la version du plugin Android et de l’existant. Copilot doit harmoniser le splash système avec `tayef_system_splash` sans provoquer de double introduction.

## Points importants

- Nom Tayef/طيف en blanc cassé ; le turquoise sert d’accent et de focus.
- `tayef_startup_v2.wav` dure 1,85 s et ne joue que si le splash personnalisé s’affiche.
- Lors d’une restauration valide, entrer directement dans l’état restauré : pas de splash, pas de son.
- Annuler est sélectionné par défaut dans la confirmation de sortie.
- Les polices Inter/Noto Sans Arabic ne sont pas redistribuées dans ce pack. Le sample compile avec le sans-serif système ; si le dépôt possède déjà les fontes OFL locales, Copilot peut les connecter au thème.

## Limite honnête

Ce pack est un overlay, pas le dépôt Android complet. Les ressources XML et les fichiers ont été validés, mais le build Gradle doit être lancé dans le vrai projet pour adapter les imports, versions de Compose TV et conventions existantes.
