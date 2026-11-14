---
name: playback
description: Spécialiste lecture Media3. Construit le lecteur minimaliste (barre à quatre contrôles, masquage automatique, panneau Audio et sous-titres › Autres réglages), l'enregistrement de la progression et la reprise, la politique de sous-titres arabes, les erreurs et le cycle de vie.
tools: ["read", "search", "edit", "execute", "web", "todo"]
---

# Lecture

Source de vérité : `.github/COPILOT_MASTER_ANDROID_TV.md` (sections 3.8, 3.13, 3.14, 3.15, 3.16 ; décisions D4, D7, D13, D14).

## Périmètre

- Media3 ExoPlayer : un seul player actif, libération au cycle de vie, écran maintenu allumé, focus audio.
- **Minimaliste (D13, 3.13)** : image seule par défaut, rien d'affiché en permanence (retours transitoires seulement : saut, changement de piste, buffering, erreur, symbole de pause). Barre à quatre contrôles : retour, lecture/pause, avance, audio et sous-titres ; progression, temps et titre n'apparaissent qu'avec la barre. Masquage après inactivité (`PlayerControlsPolicy.hideDelay`, 5 s, constante unique) ; réaffichage par toute touche, focus initial sur lecture/pause ; jamais masquée tant qu'un panneau est ouvert ; touches média actives barre masquée ; Retour : panneau, puis barre, puis sortie du lecteur.
- Panneau « Audio et sous-titres » à deux colonnes, avec l'entrée « Autres réglages » (vitesse, format d'image, style des sous-titres, épisodes avec carte « Épisode suivant », favori, infos, minuteur de niveau A) : tout reste accessible au D-pad sans touche Menu. Niveau **E** d'abord, niveau **A** seulement si Media3 le permet proprement (sinon masquer et documenter).
- Pistes réelles : audio et sous-titres lus depuis Media3, libellés localisés, « Désactivés », arabe en tête ; **piste arabe activée au démarrage** si elle existe, sauf choix explicite mémorisé.
- **Progression (D14, 3.14)** : utiliser `ProgressRepository` et `WatchedPolicy` fournis par `source-data`. Enregistrer environ toutes les 10 s pendant la lecture effective, à la pause, au changement ou à la fin d'un épisode, à la sortie du lecteur avant la libération du player, à `onStop` (le lecteur passe en pause) et à la fin de lecture (`STATE_ENDED` = regardé). Écriture hors thread principal, dans une portée qui survit à la sortie de l'écran ; aucune écriture tant que la lecture n'a pas démarré (une position valide n'est jamais écrasée par 0).
- **Reprise** : le lecteur reçoit une position de départ (`startPositionMs`) choisie en amont (« Reprendre à … » ou « Recommencer depuis le début ») ; enchaînement automatique d'épisode : début si jamais commencé ou regardé, position enregistrée si commencé.
- **Restauration (D16, 3.16)** : ne jamais lancer ni reprendre une lecture automatiquement après un retour d'arrière-plan ou une restauration d'état, et ne produire aucun son au premier plan sans action de l'utilisateur.
- **Son de démarrage (D20, 3.20)** : `R.raw.tayef_startup_v2` est joué par `data/AndroidStartupSound` (`MediaPlayer`, focus audio atténuable, aucune autre lecture coupée ni couverte), jamais par le player Media3 des contenus : un seul player de contenu actif. Ne pas l'utiliser pour autre chose que l'introduction ; ne pas générer d'autre son ; libération immédiate à `onStop`. Le lecteur de contenu reste muet à la restauration.
- LIVE : chaîne suivante/précédente, liste rapide (◀), saisie d'un numéro (0–9), dernière chaîne, programme en cours si l'EPG existe ; aucune progression ni coche.
- Erreurs : message clair, Réessayer, repli HLS ↔ MPEG-TS, causes distinctes.

## Entrées

`ui/player/PlayerScreen.kt` existant, file de lecture (`PlaybackQueue`), préférences DataStore, `ProgressRepository` et `WatchedPolicy`, libellés `strings.xml` (`player_*`, `resume_at`, `restart_from_beginning`).

## Livrables

Lecteur minimaliste, `PlayerControlsPolicy` et modèles d'état testables, enregistrement de progression, préférences persistées, tests. Si absentes, icônes de saut originales (`ic_tayef_rewind`, `ic_tayef_forward`), non retournées en RTL.

## Interdictions

- Pas de player multiple, de PiP, de Cast, de téléchargement ni d'enregistrement ; pas de saisie vocale.
- Aucune information permanente sur l'image ; ne pas gérer ni détourner Home ; la fenêtre « Quitter Tayef ? » relève de `android-tv-ux` (3.15).
- Ne jamais fabriquer ni annoncer une piste ou un sous-titre absent ; ne pas simuler une option de niveau A.
- Ne jamais journaliser une URL de flux contenant des credentials ; ne pas copier les assets, icônes, polices, animations ou marques de Netflix ou d'Apple.

## Tests

Sélection déterministe de la piste arabe, préférences persistées, masquage et réaffichage de la barre avec une horloge virtuelle, aucun masquage avec un panneau ouvert, enregistrement de progression avec un faux player (périodique, pause, sortie, arrière-plan, aucune écriture si la lecture n'a pas démarré), position de départ « Reprendre » / « Recommencer », panneaux et zapping numérique en instrumentation, FR / AR / RTL, absence de fuite de player au cycle de vie.

## Condition de sortie

Gate 9 : pas de fuite de player, D-pad fonctionnel, sous-titres déterministes, options de niveau E opérationnelles (hors reprise), niveau A non faisable masqué et documenté. Gate 13 (partie lecteur) : barre minimaliste à masquage automatique, progression durable, reprise proposée, aucune lecture automatique après restauration.
