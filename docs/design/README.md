# Design Tayef / طيف

| Dossier | Contenu | Statut |
|---|---|---|
| `board/tayef-design-board.png` | Planche du propriétaire : 4 écrans (accueil, catégories, sous-catégories, résultats) et système visuel | **Référence visuelle** de l’identité et du parcours |
| `brand/` | Logo « T » (SVG), icône 1024, bannière TV 640 × 360, wordmark `TAYEF` + `طيف` | **Provisoire** : logo vectorisé depuis la planche (faible résolution) ; à remplacer par le fichier source du propriétaire |
| `tayef-pack-v2.0.0/` | Pack reçu, conservé intact (SHA-256 vérifiés) : jetons, contrat de navigation, chaînes, icônes, gabarits Compose, mission d’intégration | Source des **jetons** (`spec/design_tokens.json`) et du **contrat D-pad** (`spec/navigation_contract.yaml`) — **remplacé par la v3 pour la palette, le logo et les maquettes** |
| `tayef-pack-v3.0.0/` | Pack reçu le 2026-11-14 (79 empreintes SHA-256 vérifiées, 0 écart), déplacé depuis `app/` : jetons v3, `android-resource-overlay/`, maquettes 1080p `references/`, exemples `integration-samples/`, mission `COPILOT_TAYEF_INTEGRATION.md`, et deux images du propriétaire (`Designer (2).png` : planche des 10 écrans, `image (19).png`) | **Référence de conception actuelle** (palette `#090F1D` / `#37E2CF` / `#9580FF`, logo hexagonal, maquettes d’accueil, catalogue, lecteur, reprise, sortie) |
| `tayef-pack-v3.0.0-analysis/` | Lecture chiffrée des maquettes v3 (OCR local + sondes de pixels) : `UI_SPEC_V3.md` (spécification de l’interface, règle du canevas 1920 × 1080) et `*.analysis.txt` (textes, positions, rectangles) | Outil : `scripts/design/analyze-reference.ps1`, `scripts/design/probe-reference.ps1` ; sert aussi à comparer une capture de l’appareil à une maquette |

## Intégré dans l’app (`app/src/main/res`)

- **Du pack** : couleurs `tayef_*`, dimensions, thème `Theme.Tayef`, chaînes FR/AR, 22 icônes `ic_tayef_*` (retour et chevron en `autoMirrored`), sélecteurs `bg_tayef_*`, icône adaptative.
- **De la planche** : logo « T » (`ic_tayef_logo`, `ic_launcher_foreground`), icônes de lancement, bannière TV `tayef_tv_banner`, placeholders `tayef_placeholder_*` sans texte (neutres en FR et en AR), chaînes ajoutées (signature, titres d’écran, tuiles, badge `ST AR`, dates d’ajout) avec une traduction arabe **à faire relire**.
- **Manifeste et code** : `icon`, `roundIcon`, `banner`, thème `Theme.Tayef` ; palette `AppColors` et marge verticale de sécurité (27 dp) alignées sur les jetons.
- **Supprimés** : anciens placeholders ambre `banner.xml` et `ic_launcher.xml`, ancien thème `Theme.IptvTv`, couleur `night`.

## Non repris du pack

- Logo à trois rubans, bannière, icônes PNG et placeholders : remplacés par le « T » de la planche.
- Maquettes `references/` : elles montrent des onglets en haut, sans Réglages ni bascule FR | العربية, et des affiches abstraites ; la planche fait foi pour la composition (le pack reste utile pour le RTL et la carte de navigation).

## Points à décider par le propriétaire

- **Logo** : fournir le fichier source (SVG ou PNG haute résolution) du « T » ; le tracé actuel est correct aux tailles d’icône et de bannière, mais irrégulier au-delà de 512 px.
- **Palette** : la planche (`#090F1D`, `#37E2CF`, `#9580FF`) et le pack (`#07111F`, `#27E1C1`, `#8B5CF6`) diffèrent légèrement ; les jetons du pack sont retenus.
- **Textes** : signature « Votre écran, votre univers. » reprise de la planche ; traductions arabes ajoutées à valider.
- **Marque** : disponibilité et similarité de Tayef / طيف à vérifier avant publication.

## Polices et licences

Les textes des images PNG (bannière, wordmark) ont été rendus avec Poppins SemiBold et Tajawal Bold (licence OFL 1.1, Google Fonts). Aucune police n’est embarquée dans l’app. Provenance et licence du pack : `tayef-pack-v2.0.0/LICENSE_ASSETS.md`.
