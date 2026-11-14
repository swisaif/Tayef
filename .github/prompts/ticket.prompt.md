---
name: ticket
description: Traite un ticket GitHub Tayef de bout en bout (branche, code, tests, PR).
---
Traite le ticket GitHub #${input:numero} du dépôt swisaif/Tayef.
Commence par passer le ticket en « statut : en cours » (voir copilot-instructions.md), crée une branche dédiée et ouvre une PR brouillon « Closes #${input:numero} ». Lis uniquement le ticket et les fichiers concernés, puis implémente, lance les tests ciblés, passe le ticket en « statut : en revue » et la PR en prête, avec dans sa description : Modifié · Vérifié · Non vérifié · Suite.
