---
applyTo: "app/src/main/java/**/ui/player/**,app/src/main/java/**/domain/player/**,app/src/main/java/**/domain/progress/**,shared/src/main/kotlin/**/domain/player/**,shared/src/main/kotlin/**/domain/progress/**"
---
# Lecteur Media3 et progression

- Un seul player actif, libéré au cycle de vie. HLS en échec → retenter en `.ts` ; « Essayer l'autre format » proposé.
- D13 : image seule ; barre à 4 contrôles (retour, lecture/pause, avance, audio-sous-titres) à la demande, masquée après 5 s (constante centralisée). Panneau « Audio et sous-titres » (arabe en tête) › « Autres réglages ». Fonction non permise proprement par Media3 = masquée, jamais simulée.
- Touches : routeur central ; consommer uniquement l'événement traité, pas de double action appui/relâchement ; Retour (ou Exit) ferme d'abord le panneau le plus haut, en **un seul appui**, sans quitter la lecture. Retour est décidé en tête de chaîne (`PlayerChromeState.onPreviewKey` → `PlayerBackPolicy`), pas seulement par `BackHandler` : une racine `focusable()` dont un descendant a le focus fait consommer l'appui avant l'activité, le gestionnaire système ne reçoit alors rien. Tester Retour avec un vrai `KEYCODE_BACK` envoyé à l'activité (`backKey()` de `PlayerInputUiTest`), pas par `onBackPressedDispatcher`.
- Sous-titres arabes : pistes réellement annoncées (`ar`, `ara`, libellés arabes), activées au démarrage sauf choix mémorisé.
- Progression : clé `(sourceId, type, contentId)`, écrite ≈ 10 s, à la pause, au changement d'épisode, à la sortie et à `onStop`. `WatchedPolicy` 92 % (80–99 %), minimum 30 s. Épisode suivant seulement s'il est identifié dans la liste de la source ; une écriture incomplète n'efface jamais les métadonnées connues.
- Watch Next : demander `WatchNextSync.request()` aux moments utiles seulement (regroupé 2 s).
