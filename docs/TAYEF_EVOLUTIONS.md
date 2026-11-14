# Tayef : amélioration visuelle, catégories et corrections télécommande

Commence par lire la bibliothèque IA du dépôt :
instructions, workflow, agents et skills existants.

Fais travailler les agents existants en parallèle lorsque
l’environnement le permet, sur des périmètres indépendants :

1. Accueil illustré, thème et changement de langue.
2. Regroupements Séries / Films / Live et requêtes locales.
3. Carrousel des catégories et préchargement des images.
4. Corrections de focus du Live et de la liste des épisodes.
5. Tests et intégration.

Un agent coordinateur répartit les fichiers, évite les modifications
concurrentes d’un même fichier et intègre les résultats.

Les modifications de composants partagés doivent être coordonnées.
Si le parallélisme n’est pas disponible, exécute les lots
séquentiellement sans prétendre avoir lancé plusieurs agents.

Analyse le code avant modification, présente un plan court,
puis implémente réellement les changements.
Ne t’arrête pas à un audit ou à une mise à jour documentaire.

## Contexte

- Application : Tayef / طيف.
- Package : fr.swisaif.tayef.
- Cible : Android TV, Xiaomi Box, écran 50 pouces.
- Navigation à la télécommande.
- Français et arabe avec prise en charge RTL.
- Identité bleu nuit, turquoise, blanc cassé et violet discret.

Réutilise l’architecture, les composants, les dépendances et
les ressources existantes. Ne recrée pas le projet.

Aucun véritable identifiant, mot de passe, token ou URL authentifiée
ne doit être recopié dans le code, les documents ou les logs.

## 1. Conserver la structure de l’accueil

L’accueil actuel me convient.

Conserve :
- l’en-tête et l’identité Tayef ;
- la disposition et les dimensions des cartes LIVE / SÉRIES / FILMS ;
- « Continuer la lecture » ;
- « Favoris » ;
- les comportements et la navigation existants.

Sur cet accueil :
- illustre les trois cartes principales ;
- ajoute l’accès direct au changement de langue.

Ne transforme pas l’accueil principal en carrousel.
Le carrousel concerne les catégories à l’intérieur des sections.

## 2. Images dans les trois cartes principales

Remplace les fonds bleus vides par des images ou compositions
occupant toute la surface des cadres.

Règles communes :
- Conserve les libellés LIVE, SÉRIES et FILMS.
- Ajoute un dégradé sombre pour la lisibilité des textes.
- Texte blanc cassé, jamais noir sur fond bleu sombre.
- Aucun étirement ou recadrage qui rend l’image illisible.
- Seule la carte ayant le focus reçoit le contour turquoise.
- Animation de focus légère.
- Pas de vidéo automatique.
- Pas de diaporama permanent.
- Stabilise le visuel pendant la session.

OK ouvre toujours la section correspondante,
pas le contenu utilisé comme illustration.

### Carte LIVE

Utilise :
- une image représentative d’une chaîne tunisienne ;
- ou une composition sobre de 2 à 3 miniatures de chaînes tunisiennes.

Si seuls de petits logos existent, compose-les sur un fond adapté.
Ne les agrandis pas au point de les rendre flous.

Prévois une illustration locale de repli.
Ne lance aucun flux vidéo pour fabriquer une miniature.

### Carte FILMS

Affiche une image de film en plein cadre.

Sélection :
1. Prends une sélection bornée de films récemment ajoutés
   disposant d’une image valide.
2. Privilégie les plus regardés si une donnée fiable existe.
3. Sinon, choisis le film le plus récemment ajouté avec une image exploitable.

Distingue :
- popularité fournie par une source ;
- lectures locales de l’utilisateur ;
- note du film.

Une bonne note ne signifie pas « le plus regardé ».
Ne fabrique aucune statistique.
N’ajoute pas de collecte externe pour obtenir cette information.

### Carte SÉRIES

Même logique :
- série récente avec image valide ;
- priorité aux plus regardées si l’information est fiable ;
- sinon, série récemment ajoutée avec une image exploitable.

Ne charge pas tous les épisodes ou toutes les fiches détaillées
pour choisir ce visuel.

### Format des images

- Privilégie les fonds paysage disponibles.
- Si seules des affiches portrait existent, utilise une composition
  adaptée, éventuellement avec plusieurs affiches.
- Prévois un repli local soigné.

## 3. Français et arabe directement accessibles

Ajoute un sélecteur visible « FR | العربية » dans l’en-tête.

- Accessible sans passer par les réglages.
- Utilisable à la télécommande.
- Choix mémorisé.
- Traduction des textes d’interface et des catégories locales.
- RTL cohérent.
- Préservation de l’écran, de la sélection et du contexte.
- Aucun téléchargement complet du catalogue.
- Aucun rejeu du splash personnalisé.

Utilise les titres localisés disponibles.
Sinon, conserve les titres d’origine.

Ne confonds pas langue d’interface, audio et sous-titres.
Les réglages audio et sous-titres restent accessibles dans le lecteur.

## 4. Catégories internes : carrousel visuel circulaire

Après sélection de LIVE, SÉRIES ou FILMS :
affiche les grands groupes sous forme de grandes cartes illustrées.

Remplace la longue rangée de petits boutons par un carrousel horizontal :
- carte ayant le focus plus grande au centre ;
- cartes voisines partiellement visibles ;
- image plein cadre ;
- titre lisible ;
- transition courte et fluide.

Navigation :
- Gauche/Droite : parcourir les catégories.
- Après la dernière : revenir à la première.
- Avant la première : revenir à la dernière.
- OK : ouvrir directement les résultats.
- Retour : revenir au niveau précédent.
- Haut : accéder à l’en-tête.

Il s’agit d’une navigation circulaire horizontale :
pas de roue 3D ni de rotation automatique.

Contraintes :
- Ne crée pas une liste réellement infinie.
- Ne duplique pas les chargements.
- Utilise des identités de focus stables et non ambiguës.
- Restaure la catégorie sélectionnée au retour des résultats.
- Avec une seule catégorie, pas de fausse boucle visible.
- Sans catégorie, affiche un état vide utilisable.
- Respecte le RTL.

## 5. Ordre exact des catégories SÉRIES

1. Dernières séries.
2. Séries arabes.
3. Anglais / International.
4. Netflix.
5. Apple TV+.
6. Autres catégories.
7. Anime.

### Dernières séries

Cette première entrée regroupe les séries récemment ajoutées,
toutes plateformes, langues et origines confondues.

- Ne limite pas cette entrée à une plateforme.
- Trie par date d’ajout décroissante.
- Ne confonds pas date d’ajout, mise à jour et année de sortie.
- Si seule une date de mise à jour existe, indique ce repli clairement.
- N’invente aucune date.
- Utilise un départage stable pour la pagination.

### Classement

- Utilise les catégories et métadonnées fiables.
- Langue et plateforme sont des dimensions distinctes.
- Une série peut appartenir à plusieurs groupes pertinents.
- Aucun doublon à l’intérieur d’un groupe.
- Ne duplique pas les contenus en base pour ces regroupements.
- N’invente pas d’attribution Netflix ou Apple TV+.
- Ne suggère aucun partenariat.
- Conserve les catégories non reconnues dans « Autres catégories ».
- Préserve un accès à toutes les séries via une action ou un filtre.

Masque les groupes réellement vides après chargement fiable.
Ne les considère pas comme vides simplement parce que le cache
est encore incomplet.

## 6. Ordre exact des catégories FILMS

1. Derniers films.
2. Films arabes / أفلام عربية.
3. Films tunisiens / أفلام تونسية.
4. Films égyptiens / أفلام مصرية.
5. Films d’animation / أفلام أنمي.
6. Les mieux notés de tous les temps.
7. Autres catégories.

### Derniers films

- Tous les films récemment ajoutés, toutes origines confondues.
- Tri par date d’ajout décroissante.
- Pas de confusion avec l’année de sortie.
- Pas de chargement de toutes les fiches détaillées pour cette liste.

### Origine des films

Pour les films arabes, tunisiens et égyptiens :
- utilise les catégories serveur et métadonnées disponibles ;
- centralise les variantes de noms FR/AR ;
- ne déduis pas le pays uniquement de la langue du titre ;
- autorise les recoupements utiles sans doublons dans un groupe ;
- en cas de doute, conserve un classement plus général.

### Animation et anime

Regroupe les contenus identifiables comme animation.
Si les données permettent de distinguer anime et autres animations,
propose un filtre, pas un niveau de dossiers supplémentaire.

### Les mieux notés de tous les temps

Cette entrée classe les films disponibles dans le catalogue
selon les notes fiables disponibles.

- Précise le périmètre : « Parmi les films de votre catalogue ».
- Ne prétends pas fournir un classement universel exhaustif.
- Ne confonds pas note, popularité et nombre de lectures.
- Compare uniquement des notes d’échelle connue et normalisée.
- Si le nombre de votes existe, applique une règle documentée
  pour éviter qu’une note isolée domine artificiellement.
- N’invente ni note ni nombre de votes.
- Ne bloque pas le démarrage pour enrichir toutes les fiches.
- Sans notes exploitables, affiche un état explicatif ou masque
  cette entrée sans fabriquer de classement.

Préserve un accès à tous les films.

## 7. Organisation du LIVE

Ordre prioritaire :
1. Tunisie / Maghreb, chaînes tunisiennes en premier.
2. beIN Sports.
3. Sport et événements.
4. Actualités et généralistes.
5. Cinéma et divertissement.
6. Documentaires et jeunesse.
7. Toutes les chaînes.

Favoris et chaînes récentes restent facilement accessibles.

- N’affiche pas de groupe vide.
- N’invente pas d’événement.
- Ne déclare pas un événement en cours sans donnée fiable.
- Conserve les chaînes non classées dans Toutes les chaînes.
- Les subdivisions deviennent des filtres, pas des dossiers imbriqués.

## 8. Images et calcul des regroupements

Pour chaque grande catégorie :
- choisis un visuel représentatif des contenus du groupe ;
- réutilise les métadonnées et images disponibles ;
- prévois une illustration locale de repli ;
- ne lance pas une requête complète par carte ;
- ne charge pas tous les détails pour choisir une image.

Centralise et teste les règles de classement.
Calcule les regroupements hors des composables.
Ne les reconstruis pas à chaque déplacement du focus.

Préserve les noms et identifiants d’origine dans les données.
Les groupes visuels locaux ne doivent pas altérer le catalogue serveur.

## 9. Résultats, recherche et filtres

OK sur une catégorie ouvre directement ses contenus.

Conserve :
- recherche et filtres directement accessibles ;
- périmètre de recherche clairement indiqué ;
- filtres actifs visibles ;
- action Réinitialiser ;
- pagination ;
- favoris ;
- progression et statut regardé ;
- restauration du défilement et du focus.

Tri :
- ajouts récents par défaut ;
- notes pour le groupe « Les mieux notés » ;
- départage stable dans tous les cas.

Pas de sous-sous-catégories inutiles.
Pas de groupe contenant seulement un autre groupe.

Nettoie les préfixes techniques des titres affichés uniquement
lorsqu’ils sont reconnus de façon fiable.
Conserve le titre original en base.
Présente langue et qualité sous forme de badges si pertinent.

Évite les fils de navigation redondants comme :
« Accueil / Séries / Séries ».

## 10. Images prêtes avant de révéler l’accueil

Évite d’afficher les trois cadres principaux vides,
puis leurs images tardivement.

Prépare uniquement les visuels LIVE / SÉRIES / FILMS :
- utilise immédiatement le cache ;
- charge les visuels prioritaires si nécessaire ;
- utilise les replis locaux en cas d’échec ou de lenteur ;
- révèle les cartes lorsque les visuels distants ou locaux sont prêts.

N’attends pas toutes les images des favoris et de la reprise de lecture.

Respecte la fenêtre de préparation existante de 4 secondes maximum :
- aucune seconde attente ajoutée ;
- aucune attente artificielle si tout est prêt ;
- aucune attente infinie d’une image distante ;
- cache et replis locaux hors connexion.

Lors d’une restauration d’état :
- aucun splash personnalisé ;
- reprise directe du contexte ;
- cache ou replis immédiatement disponibles.

Une image en erreur ne doit jamais empêcher d’utiliser l’application.

## 11. Préchargement progressif

Priorités :
1. Images visibles.
2. Cartes voisines du carrousel.
3. Petite portion suivante des résultats dans le sens du défilement.

- Réutilise le chargeur d’images et le cache partagés.
- Décode à la taille d’affichage.
- Limite concurrence et mémoire.
- Évite les téléchargements en double.
- Annule ou dépriorise les préchargements devenus inutiles.
- Ne télécharge pas toutes les images du catalogue.
- Aucun chargement en cascade sans navigation.
- Aucun téléchargement des vidéos.

Coordonne ce comportement avec Paging.
Ne crée pas une seconde pagination concurrente.

Les résultats disponibles restent navigables pendant le chargement
des images secondaires.

## 12. Correction Live : un seul Retour ferme la liste

Problème :
OK ouvre la liste avec la chaîne courante ayant le focus,
mais deux appuis Retour/Exit sont nécessaires pour la fermer.

Comportement attendu :
un seul appui sur Retour, ou sur Exit si la télécommande expose
réellement cette touche, ferme directement la liste.

Cet appui :
- ferme le panneau ;
- laisse la lecture continuer ;
- rend le contrôle au lecteur ;
- ne quitte pas l’application ;
- n’affiche pas la confirmation de sortie.

Ne fais pas seulement clearFocus au premier appui.
La fermeture du panneau doit être une action unique.

Vérifie les gestionnaires du lecteur, du panneau, de la liste
et de l’écran parent.

- Consomme uniquement l’événement traité.
- Empêche la propagation qui fermerait aussi le lecteur.
- Évite les doubles actions entre appui et relâchement.
- Ne détourne pas Home ou les touches système non interceptables.

Exception :
si un clavier, un menu contextuel ou un panneau de filtres
est ouvert au-dessus de la liste, Retour ferme d’abord cet élément.
Sinon, la liste se ferme en un seul appui.

Après fermeture :
- OK rouvre immédiatement la liste ;
- la chaîne regardée retrouve le focus ;
- le défilement est cohérent.

## 13. Correction épisodes : ne jamais perdre le focus en bas

Problème :
en descendant tout en bas de la liste des épisodes,
le focus disparaît.

Comportement attendu :
- Sur le dernier épisode réellement disponible, Bas conserve le focus.
- Aucun retour automatique au premier épisode.
- Aucun transfert vers un élément invisible ou le fond de page.
- Haut permet de remonter immédiatement.
- OK ouvre toujours l’épisode sélectionné.
- Un appui prolongé sur Bas ne fait pas sortir le focus.

Distingue :
- dernier épisode chargé ;
- dernier épisode réel.

Si une page supplémentaire est disponible :
- conserve le focus sur le dernier élément visible ;
- déclenche le chargement prévu ;
- affiche un indicateur discret ;
- ne saute pas automatiquement vers les nouveaux épisodes.

Si la liste est terminée :
- conserve le focus ;
- affiche éventuellement « Fin de la liste » ;
- ne présente pas cette fin comme la fin définitive de la série
  sans information fiable.

Si la présentation est une grille :
- empêche Bas de sortir par le bord inférieur ;
- conserve la navigation latérale normale sur la dernière rangée.

Utilise des identifiants stables.
Évite les délais arbitraires et les boucles de requestFocus.

Au retour du lecteur, restaure :
- saison ;
- épisode sélectionné ;
- défilement ;
- progression et statut regardé.

## 14. Thème et performances

Conserve :
- fond bleu nuit ;
- textes blanc cassé ;
- accent turquoise ;
- violet discret ;
- typographie moderne FR/AR ;
- focus unique, net et lisible.

Pas de texte noir sur fond sombre.
Pas de flou lourd, de 3D ou de particules coûteuses.

- Aucun calcul lourd dans les composables.
- Aucune requête à chaque mouvement de focus.
- Aucun nouveau cache ou chargeur d’images par écran.
- Pas de duplication du catalogue en mémoire.
- Respecte la réduction des animations.

Une bibliothèque peut être utilisée si elle est maintenue,
compatible, correctement licenciée et personnalisable avec Tayef.

## 15. Préserver les fonctionnalités existantes

Aucune régression sur :
- favoris et appui long ;
- historique des 6 dernières recherches ;
- recherche locale prioritaire ;
- filtres et pagination ;
- reprise de lecture ;
- indicateurs regardé/en cours ;
- Watch Next ;
- qualité automatique/manuelle réellement disponible ;
- audio et sous-titres arabes ;
- confirmation de sortie avec Annuler sélectionné par défaut ;
- restauration de l’état.

## 16. Tests et livraison

### Accueil et images
- Cache présent, absent et hors connexion.
- Images lentes, absentes ou invalides.
- Fenêtre de préparation respectée.
- Aucun splash lors d’une restauration.
- Choix de visuel stable pendant la session.

### Catégories
- Ordre exact Séries et Films.
- Dernières séries toutes plateformes confondues.
- Derniers films toutes origines confondues.
- Groupes qui se recoupent sans doublons internes.
- Catégories inconnues accessibles.
- Cache incomplet.
- Notes absentes ou non comparables.
- Recherche, filtres et pagination.

### Carrousel
- 0, 1, 2 et plusieurs catégories.
- Passage dernière/première carte.
- Navigation rapide sans double action.
- Focus restauré au retour.
- Français et arabe RTL.

### Live
- OK ouvre la liste sur la chaîne courante.
- Un seul Retour ferme la liste.
- Lecture maintenue.
- Aucun déclenchement de sortie.
- Réouverture immédiate.
- Fermeture prioritaire d’un éventuel menu supérieur.

### Épisodes
- Liste vide, un épisode et plusieurs épisodes.
- Dernier épisode gardant le focus après plusieurs appuis Bas.
- Remontée avec Haut.
- Pagination en cours et fin réelle de liste.
- Dernière rangée incomplète si grille.
- Retour du lecteur et mise à jour sans perte de focus.

### Performance
- Préchargement borné, sans doublons.
- Consommation mémoire.
- Fluidité sur une version optimisée.
- Préservation des données utilisateur.

Mets à jour les MD, agents et skills concernés sans doublons.
Exécute compilation, tests et lint disponibles.

Termine par :
- les causes confirmées des bugs ;
- les fichiers et écrans modifiés ;
- les règles de classement et de sélection des images ;
- les limites de préchargement retenues ;
- les résultats des vérifications ;
- les points restant à tester sur Xiaomi Box.

Ne prétends pas avoir exécuté des agents en parallèle
ou testé sur un appareil si l’environnement ne le permet pas.