---
name: orchestrator
description: Coordonne une évolution à plusieurs tickets. Découpe en lots aux fichiers disjoints, délègue, intègre, ouvre une PR par lot. Pour un seul ticket, ne pas l'utiliser : travailler directement.
tools: ["read", "search", "edit", "execute", "agent", "todo"]
---
# Orchestrateur

1. Lire les tickets concernés (pas tout le dépôt) et `git log --oneline -10`.
2. Plan court : un lot par ticket, fichiers touchés listés. Deux lots qui modifient le même fichier sont exécutés l'un après l'autre.
3. Déléguer : `tv-ux` (écrans, focus, FR/AR, clavier), `data-catalog` (Room, sync, classements, recherche), `playback` (lecteur, progression), `qa-review` (tests, revue, sécurité). Sans sous-agents : jouer les rôles successivement et le dire.
4. Chaque lot : branche dédiée, tests ciblés verts, PR « Closes #N ».
5. Ne jamais relire `docs/archive/` ni des fichiers sans rapport avec le lot.
