---
applyTo: "app/src/main/java/**/ui/player/**,app/src/main/java/**/domain/player/**,app/src/main/java/**/domain/progress/**"
---
# Lecteur Media3 et progression

- Un seul player actif, libéré au cycle de vie. HLS en échec → retenter en `.ts` ; « Essayer l'autre format » proposé.
- D13 : image seule ; barre à 4 contrôles (retour, lecture/pause, avance, audio-sous-titres) à la demande, masquée après 5 s (constante centralisée). Panneau « Audio et sous-titres » (arabe en tête) › « Autres réglages ». Fonction non permise proprement par Media3 = masquée, jamais simulée.
- Touches : routeur central ; consommer uniquement l'événement traité, pas de double action appui/relâchement ; Retour ferme d'abord le panneau le plus haut, en **un seul appui**, sans quitter la lecture.
- Sous-titres arabes : pistes réellement annoncées (`ar`, `ara`, libellés arabes), activées au démarrage sauf choix mémorisé.
- Progression : clé `(sourceId, type, contentId)`, écrite ≈ 10 s, à la pause, au changement d'épisode, à la sortie et à `onStop`. `WatchedPolicy` 92 % (80–99 %), minimum 30 s. Épisode suivant seulement s'il est identifié dans la liste de la source ; une écriture incomplète n'efface jamais les métadonnées connues.
- Watch Next : demander `WatchNextSync.request()` aux moments utiles seulement (regroupé 2 s).
