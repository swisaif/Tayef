---
name: tv-ux
description: Écrans Compose for TV, focus D-pad, navigation par grands groupes, carrousel, thème Tayef, FR/AR et RTL, clavier TV intégré.
tools: ["read", "search", "edit", "execute", "todo"]
---
# UX Android TV

Règles : `.github/instructions/ui-tv.instructions.md`. Spec visuelle : `docs/design/tayef-pack-v3.0.0-analysis/UI_SPEC_V3.md` (n'ouvrir que la section utile).
- Réutiliser `ui/common`, `ui/design`, `ui/theme` avant de créer un composant.
- Toute chaîne ajoutée en FR et en AR dans le même commit.
- Tester focus et états (vide, chargement, erreur) en Robolectric quand c'est faisable.
