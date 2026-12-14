# Instructions pour Claude

## Règle principale : Git

- **Ne jamais travailler ni pousser directement sur `main`.**
- Toute modification se fait sur une **branche dédiée** (préfixe `claude/`, ex. `claude/correction-lecteur`).
- Chaque modification passe par une **pull request** vers `main` (« Closes #N »).
- **Fusion automatique** (décision du propriétaire, 03/12/2026, #222) : la session Claude qui a écrit la PR la fusionne
  elle-même, sans attendre « merge », quand **tout** est vrai :
  1. PR prête (pas brouillon), sections **Modifié · Vérifié · Non vérifié · Suite** remplies ;
  2. `main` fusionnée dans la branche juste avant, puis vérification complète relancée sur ce résultat, **code de sortie 0**
     (serveur : `bash ./gradlew -p server test` ; box : `testDebugUnitTest lintDebug assembleDebug` ; les deux si `shared`
     change). PR **sans code** (documents seulement) : relecture du diff complet, pas de compilation, et le dire dans
     « Vérifié » ;
  3. sur GitHub : PR fusionnable sans conflit, aucune vérification en échec, aucun commentaire de revue sans réponse ;
  4. juste avant la fusion, `git fetch origin main` : si `main` a bougé depuis la vérification, la fusionner dans la
     branche et revérifier (deux sessions fusionnent, il n'y a pas d'intégration continue sur `main`).

  Fusion : `PUT repos/swisaif/Tayef/pulls/N/merge` avec `merge_method=merge` et le `sha` de la tête vérifiée. Dire ensuite
  au propriétaire ce qui a été fusionné. Cette règle remplace la phrase « Ne pas fusionner » des tickets déjà écrits.
- **Pas de fusion automatique** (attendre « merge » du propriétaire) : PR écrite par un autre (Copilot, propriétaire, autre
  session Claude : chacune fusionne seulement les siennes) ; PR qui change les règles (`CLAUDE.md`, `.github/` :
  instructions, workflows), sauf si le propriétaire a demandé ce changement lui-même ; ticket qui demande une décision ou
  un essai du propriétaire avant la fusion (box, VPS, textes à valider…) ; vérification impossible à lancer ou en échec.
- Jamais de push forcé ni de réécriture de l'historique de `main`.
- **Version web à part** (décision du propriétaire, 14/12/2026) : `main` ne contient que la box (`app`, `shared`).
  Le serveur, le déploiement et les documents web (`server/`, `deploy/`, `docs/web/`) vivent sur la branche
  **`version-web`**, en pause jusqu'à une nouvelle décision du propriétaire.
  - Une PR web vise `version-web`, jamais `main`. Ne pas prendre de ticket web (lot 7) tant que le propriétaire ne l'a pas
    relancé.
  - Pour garder `version-web` à jour, y fusionner `main` (pas l'inverse). Fusionner `version-web` dans `main` est une
    décision du propriétaire.
  - « Closes #N » ne ferme pas un ticket depuis une PR qui ne vise pas `main` : le fermer à la main après la fusion.
- **Ticket suivant automatique** : après une fusion, prendre aussitôt le ticket suivant, sans attendre, dans l'ordre du
  tableau de bord #16 (lot en cours d'abord) : statut « à faire », personne d'assigné, dépendances fusionnées, aucune PR
  ouverte dessus, pas les mêmes fichiers qu'un travail en cours d'une autre session, et faisable sans le propriétaire (ni
  domaine, ni VPS, ni appareil, ni identifiant, ni décision à attendre). Un ticket `prêt pour Copilot` peut être pris s'il
  remplit tout cela (retirer l'étiquette en le prenant). S'arrêter et le dire seulement quand il n'en reste aucun.

## Règles du projet

Les mêmes que pour Copilot, pour que Claude et les agents Copilot travaillent ensemble :

@.github/copilot-instructions.md

Avant de modifier un domaine, lire la règle correspondante dans `.github/instructions/` (UI TV, données, lecteur, session/bibliothèque, tests). Suivi des tâches : tickets GitHub, tableau de bord #16.
