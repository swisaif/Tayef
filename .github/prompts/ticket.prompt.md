---
name: ticket
description: Traite un ticket GitHub Tayef de bout en bout (branche, code, tests, PR).
---
Traite le ticket GitHub #${input:numero} du dépôt swisaif/Tayef.
Lis uniquement le ticket et les fichiers concernés. Crée une branche dédiée, implémente, lance les tests ciblés, puis ouvre une PR « Closes #${input:numero} » avec : Modifié · Vérifié · Non vérifié · Suite.
