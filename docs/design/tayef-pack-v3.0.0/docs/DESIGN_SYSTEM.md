# Design system Tayef / طيف

## Direction

Expérience TV sombre et cinématographique : bleu nuit dominant, accent turquoise pour le focus et l’action primaire, violet seulement pour la profondeur et les états secondaires. Le texte de marque est blanc cassé sur fond sombre — jamais noir.

## Couleurs

| Rôle | Valeur |
|---|---|
| Fond | `#090F1D` |
| Surface | `#172238` |
| Surface élevée | `#202E49` |
| Texte principal | `#F4F7FB` |
| Texte secondaire | `#B8C4D6` |
| Texte discret | `#93A4BC` |
| Accent/focus | `#37E2CF` |
| Accent secondaire | `#9580FF` |

## Typographie

Préférences : Inter pour le latin et Noto Sans Arabic pour l’arabe, Regular/Medium/SemiBold, embarquées localement si le projet possède les fichiers sous licence OFL. Le pack n’impose pas de binaire de police : le sample utilise `sans-serif`, qui reste compilable et profite du fallback arabe Android. Ne pas télécharger de police au démarrage. Ne jamais appliquer de letter-spacing à l’arabe.

## TV et focus

- zone sûre : 64 dp horizontal, 40 dp vertical ;
- grille de 8 dp ;
- texte courant >= 18 sp ;
- focus : contour 3 dp turquoise, scale 1.055, 140 ms ;
- focus, sélection et média actif sont trois états distincts ;
- pas d’information portée uniquement par la couleur ;
- tests à 3 m sur TV 1080p et Xiaomi Box.

## Motion

Animation courte, continue, sans flash. Le reflet du splash traverse le masque du logo de 0,2 à 0,9 s. Durée totale visée : environ 2 s sans attente artificielle. Si les animations système sont réduites, afficher directement l’état final et poursuivre.
