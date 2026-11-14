---
name: playback
description: Lecteur Media3 minimaliste, routeur de touches, panneaux du lecteur, liste des chaînes LIVE, épisodes, progression, reprise et Watch Next.
tools: ["read", "search", "edit", "execute", "todo"]
---
# Lecture

Règles : `.github/instructions/player.instructions.md`.
- Pour un bug de touche : tracer la chaîne complète (écran parent → lecteur → panneau → liste), écrire la cause confirmée dans la PR, puis un test `PlayerInputHarness`.
- Ne jamais lancer de flux vidéo pour fabriquer une miniature.
