# Design system Tayef / طيف

## Concept

**Tayef** renvoie à « طيف » : spectre, image, apparition. L’identité associe un fond cinéma bleu nuit à trois rubans spectraux turquoise, violet et corail. Elle reste lisible à distance et ne dépend jamais de la couleur seule pour indiquer le focus.

## Signature

- Nom latin : **Tayef**
- Nom arabe : **طيف**
- Nom d’application : **Tayef** en FR, **طيف** en AR
- Descriptor facultatif : `LIVE • SÉRIES • FILMS`
- Package : `fr.swisaif.tayef`

## Couleurs

| Jeton | Hex | Usage |
|---|---:|---|
| Background | `#07111F` | écran principal |
| Surface | `#101C2E` | cartes et barres |
| Surface raised | `#17263D` | focus et superposition |
| Accent | `#27E1C1` | focus, action principale |
| Violet | `#8B5CF6` | spectre et catégories |
| Coral | `#FF6B81` | spectre et catégories |
| Text primary | `#F7FAFC` | texte essentiel |
| Text secondary | `#A9B4C5` | métadonnées |
| Outline | `#2A3B55` | séparation et repos |

## Typographie

Utiliser la police système sans-serif pour limiter le poids et garantir l’arabe. Poids 700 pour titres/focus, 400–500 pour texte et métadonnées. Minimum TV : 13 sp ; corps recommandé : 16 sp.

## Focus

État repos : surface + contour 1 dp. État focus : surface relevée, contour turquoise 3 dp, échelle 1,06, élévation. Transition 140–180 ms. Ne pas animer simultanément la grille entière.

## Grilles

- Zone sûre 1080p : 96 px horizontaux et 54 px verticaux, représentée par 48/27 dp dans les ressources.
- Catégorie 16:9 : 190 × 108 dp.
- Affiche 2:3 : 120 × 180 dp.
- Chaîne 16:9 : 176 × 100 dp.
- Écart : 16 dp.

## États obligatoires

Chaque liste ou écran possède : chargement, contenu, vide, erreur récupérable, hors ligne. Le focus initial va vers l’action utile, jamais vers un élément décoratif.

## Logo

Conserver les trois rubans et les proportions. Zone de respiration minimale : 20 % de la hauteur du logo. Taille minimale : 48 dp à l’écran. Le mot-symbole bilingue est réservé aux écrans d’accueil, réglages et communication ; l’icône seule convient à la barre supérieure.

## Accessibilité

- Ne jamais communiquer un état uniquement par couleur.
- Ajouter libellé ou icône aux actions.
- Contraste élevé sur fond sombre.
- TalkBack : descriptions pour actions, éléments décoratifs exclus.
- Préserver l’ordre logique en RTL.
