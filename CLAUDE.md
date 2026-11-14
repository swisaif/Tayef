# Instructions pour Claude

## Règle principale : Git

- **Ne jamais travailler ni pousser directement sur `main`.**
- Toute modification se fait sur une **branche dédiée** (préfixe `claude/`, ex. `claude/correction-lecteur`).
- Chaque modification est proposée par une **pull request** vers `main`, que le propriétaire relit et fusionne lui-même.
- Ne jamais fusionner une pull request soi-même, ni forcer un push sur `main`.

## Règles du projet

Les mêmes que pour Copilot, pour que Claude et les agents Copilot travaillent ensemble :

@.github/copilot-instructions.md

Avant de modifier un domaine, lire la règle correspondante dans `.github/instructions/` (UI TV, données, lecteur, session/bibliothèque, tests). Suivi des tâches : tickets GitHub, tableau de bord #16.
