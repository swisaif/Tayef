# Benchmark des catégories — application de référence (analyse locale)

Ticket #80. Même cadre que `fonctions.md` : analyse locale d'une application IPTV tierce décompilée, idées décrites avec nos
propres mots, aucune liste de catégories issue d'un serveur réel, aucun code, texte, nom de marque, adresse ou identifiant.
Ce qui n'est établi que par un indice est marqué **à confirmer**.

## 1. Organisation observée dans la référence

### 1.1 Niveaux

1. **Entrées principales** (carrousel d'images) : Films · Séries · Direct · Réglages. Une section Radio existe à part (écran
   dédié, hors du carrousel d'accueil lu).
2. **Grille de catégories** (six colonnes, une image par catégorie) pour Films, Séries et Direct. Le Direct a en plus un
   **tiroir de catégories et de chaînes dans le lecteur lui-même**, qui permet de changer de catégorie sans quitter la lecture ;
   la Radio reprend la même mise en page.
3. **Liste des contenus** de la catégorie choisie, puis fiche (films, séries) ou lecture (chaînes).

Il n'y a donc que deux niveaux avant les contenus : univers → catégorie. Aucun sous-niveau de catégorie n'a été vu.

### 1.2 Regroupements proposés et ordre d'affichage

| Regroupement | Vu dans la référence ? | Ordre d'affichage |
| --- | --- | --- |
| Type de média (Films, Séries, Direct, Radio) | oui | Films, Séries, Direct, Réglages dans le carrousel d'accueil |
| Catégorie du serveur (nom + image + numéro d'ordre) | oui | Croissant selon un champ d'ordre fourni par le serveur |
| Langue | oui : une liste de langues avec drapeau est fournie par le service de la référence ; les catégories de films et de séries sont demandées pour la langue choisie | Sans objet (filtre, pas un ordre) |
| Genre | à confirmer : seulement si le serveur le met dans le nom de catégorie | Même ordre que les catégories |
| Pays | non vu | — |
| Plateforme | non vu | — |
| Année | non vu comme regroupement ; affichée dans la fiche | — |
| Qualité | non vu comme regroupement ; étiquette par contenu (SD, HDR…) dans la fiche | — |
| Saison | non vu au niveau catalogue ; les saisons n'existent que dans la fiche d'une série | Numérique croissant dans la fiche |
| Masquage et verrouillage | masquage par l'utilisateur pour le Direct seulement (page « bouquets » des réglages, derrière un code) ; en plus, une catégorie précise du direct, fixée dans l'application, ne s'ouvre qu'après saisie du code | Les catégories masquées disparaissent de la grille |
| Retouche locale de la liste reçue | oui : l'application ajoute elle-même des entrées virtuelles (nouveautés en films et en séries, une entrée arabe en films, une entrée configurée à distance), puis trie le tout par l'ordre ; elle retire aussi une entrée finale côté séries (but à confirmer) | Selon le numéro d'ordre (les nouveautés des séries passent en tête) |

### 1.3 Règle générique de rattachement d'une catégorie à un groupe

Décrite en mots, sans donnée d'un serveur réel :

- le **type de média** décide de l'univers : une catégorie reçue par la demande « films » va dans Films, par la demande
  « séries » dans Séries, par la demande « direct » dans Direct ;
- à l'intérieur d'un univers, **aucun regroupement n'est déduit du nom** : la référence affiche les catégories du serveur
  une par une, dans l'ordre du champ d'ordre ; la langue est demandée au serveur plutôt que reconnue dans le nom (à confirmer) ;
- la liste est **gardée en cache local** et remplacée quand la liste du réseau diffère (comparaison identifiant, nom, ordre,
  image) ;
- l'utilisateur peut **masquer** une catégorie de direct ; le masque est enregistré localement.

### 1.4 Catégories fabriquées par l'application elle-même (le reste vient du serveur)

Les noms réels des catégories du catalogue viennent du serveur de la référence **à l'utilisation** : ils ne sont pas dans
l'application (aucune liste ni base embarquée ; les ressources ne contiennent que des profils de démarrage, des images et
une vidéo d'introduction). Il n'y a donc aucune liste à relever, et le ticket l'interdit de toute façon. Ce que l'application
fabrique, elle :

| Où | Ce qui est codé en dur | Rôle |
| --- | --- | --- |
| Accueil | quatre entrées : films, séries, direct, réglages | Entrées principales, avec images distantes |
| Menu racine | cinq entrées : favoris, séries, direct, films, guide | Favoris ouvre une page à onglets ; « guide » ouvre la liste du direct avec son bandeau de programmes (ce n'est pas une grille horaire) |
| Films | entrée virtuelle « nouveautés » (identifiant négatif, ordre 0) ; entrée « films arabes » injectée (identifiant et ordre fixes) ; entrée dont le nom et l'image viennent d'une configuration distante | Complètent la liste reçue ; tout est ensuite trié par le numéro d'ordre |
| Séries | entrée virtuelle « nouveautés » (identifiant négatif, ordre négatif, donc en tête) | Même principe |
| Direct | deux identifiants de catégories traités à part : une pseudo-catégorie « favoris » (liste locale de chaînes, où un appui retire la chaîne) et une catégorie verrouillée par le code | La catégorie verrouillée est fixée dans l'application, pas choisie par l'utilisateur |
| Ressources | cinq images de studios et de franchises embarquées, et cinq champs d'image par catégorie | Bandeau de logos de studios dans les écrans de catégories |

**Ce qu'une catégorie porte** (champs, en nos mots) : identifiant, nom, image, image de fond, numéro d'ordre, état visible ou
masqué, visuels propres aux films et aux séries, cinq visuels de studios, et les informations d'une chaîne de rattrapage
associée (logo, nom, adresse). Une **langue** porte un identifiant, un drapeau et un nom.

**Masquage** : la page « bouquets » des réglages montre les catégories du direct avec une case par catégorie ; décocher met
l'état à « masqué » et la catégorie sort de la liste locale.

**Écran de contenus d'une catégorie** : une liste latérale des autres catégories (pour en changer sans revenir), la grille
de contenus, la recherche et la fenêtre de filtre.

## 2. Comparaison avec Tayef

Fichiers : `domain/catalog/CatalogGroupRules.kt`, `domain/catalog/CatalogGroups.kt` (`GroupId`, `FilterKey`),
`domain/catalog/CatalogLayoutBuilder.kt`, libellés dans `ui/browse/BrowseComponents.kt`.

### 2.1 Ce qui existe déjà chez Tayef

| Univers | Groupes, dans l'ordre d'affichage (`CatalogLayoutBuilder`) | Filtres (dimensions) |
| --- | --- | --- |
| Films | Derniers films · Films arabes · Films tunisiens · Films égyptiens · Films d'animation · Les mieux notés · Autres catégories | Catégorie du serveur (nom d'origine) dans « Autres catégories » et dans les groupes qui en ont plusieurs |
| Séries | Dernières séries · Séries arabes · Anglais / International · Netflix · Apple TV+ · Autres catégories · Anime | Langue (anglais, français, arabe, turc) et plateforme (sept) dans « Dernières séries » ; catégorie dans les autres groupes |
| Direct | Maghreb · beIN · Sport · Info · Divertissement · Documentaires et Enfants · Toutes les chaînes | Pays du Maghreb, compétitions sportives, langue (si au moins deux), thème (documentaire, enfants) |

Règle générique de rattachement chez Tayef (`NameMatcher`) :

- la correspondance se fait sur le **nom de la catégorie du serveur**, jamais sur les titres ;
- noms normalisés (casse, accents, signes arabes) puis comparés par **jetons entiers** (« arab » ne se déclenche pas dans
  « arabesque ») ;
- **code de langue ou de pays à deux lettres** reconnu seulement en premier ou en dernier jeton (« AR | Action ») ;
- **mots écartés** (sous-titres) : une catégorie « films anglais sous-titrés arabe » n'est pas un film arabe ;
- mot-clé de **plateforme** reconnu dans le nom (aucune attribution inventée) ;
- une catégorie de Direct ne tombe que dans **un seul** groupe thématique (premier gagnant) ;
- ce qui ne correspond à rien reste dans « Autres catégories », « Séries » ou « Toutes les chaînes » : **aucun contenu perdu**.

### 2.2 Ce qui manque chez Tayef

| Manque | Détail | Effort | Remarque |
| --- | --- | --- | --- |
| Masquer des catégories par l'utilisateur | Aucun réglage ; la référence le propose pour le Direct, derrière un code | M | Voir `fonctions.md`. Stockage local par source, hors catalogue. |
| Filtres de langue et de plateforme sur les films | Ils n'existent que pour les séries et le direct ; « Derniers films » n'a aucun filtre | S à M | Les règles (`LANGUAGES`, `PLATFORMS`) sont déjà prêtes à servir. |
| Ordre du serveur proposé en option | Tayef impose l'ordre des groupes du produit ; l'ordre du serveur n'est pas offert | S | Peut aider un utilisateur qui connaît sa liste ; jamais en défaut. |
| Section Radio | Absente | M | Hors périmètre tant qu'aucun besoin n'est exprimé. |
| Changer de catégorie depuis le lecteur du direct | `ChannelListPanel` ne montre que la file ouverte depuis le catalogue ; pour parcourir un autre groupe il faut quitter la lecture | M | Les groupes et filtres existent déjà (`CatalogLayoutBuilder`) : il s'agirait de les exposer dans le panneau. |
| Bandeau de studios et de franchises dans les écrans de catégories | Absent : aucun regroupement de films par studio ; les plateformes (`PLATFORMS`) ne concernent que les séries | M | Seulement d'après les noms de catégories du serveur de l'utilisateur ; jamais d'attribution inventée, et les logos ne sont pas à reprendre. |
| Verrouillage d'une catégorie par un code choisi par l'utilisateur | Absent ; la référence verrouille une seule catégorie de direct, fixée dans l'application | M | Chez Tayef : liste locale par source, jamais un identifiant écrit dans le code. |
| Regroupement par genre | Seul le nom de catégorie du serveur sert de genre | — | Volontaire : pas de genre inventé. |
| Regroupement par année | Absent | — | Volontaire : le serveur ne donne que la date d'ajout, pas l'année de sortie. |
| Regroupement par qualité (4K, HD) | Absent | M | Des badges existent déjà sur les titres (`DisplayTitle`) ; un filtre exigerait une règle sur les noms de catégories. |

### 2.3 Ce qui est mieux chez Tayef

- Règles **centralisées, testées et lisibles** (`CatalogGroupRules`, tests dans `app/src/test/.../domain/catalog/`) au lieu
  d'une liste à plat sans logique.
- **Aucun contenu perdu, aucun groupe vide, aucun doublon de groupe** (invariants de `CatalogLayoutBuilder`).
- Recoupements utiles possibles (une série « Netflix en anglais » est dans les deux groupes) sans duplication en base.
- **Aucune catégorie écrite à la main** : le groupe « Derniers films » (et « Dernières séries ») est calculé d'après la date
  d'ajout réelle de la source, là où la référence ajoute une entrée « nouveautés » à la main ; le groupe arabe est reconnu par
  **règle** sur le nom des catégories, là où la référence injecte une entrée à identifiant fixe.
- La pseudo-catégorie « favoris » du direct existe chez nous sous forme de **sous-ensemble** (`Subset.FAVORITES`) valable dans
  chaque groupe, sans identifiant réservé.
- Langue et plateforme sont des **dimensions distinctes** et combinables ; les filtres ne forment jamais un niveau de plus (D22).
- Reconnaissance **FR / AR** avec normalisation arabe, absente d'une simple liste de noms.
- Noms et identifiants du serveur **conservés tels quels** ; rien n'est renommé ni fusionné.
- Mise à jour par lots avec **génération** : le dernier contenu valide n'est jamais détruit par une actualisation.

## 3. Suites possibles (un ticket chacune, au choix du propriétaire)

1. Masquage de catégories de direct par source, avec code facultatif.
2. Filtres de langue et de plateforme pour les films (réemploi des règles existantes).
3. Option « ordre du serveur » dans le panneau de filtres.
4. Exposer les groupes du Direct dans le panneau de chaînes du lecteur.

## Non vérifié et limites de l'analyse

- Le comportement réel de la référence n'a pas été exécuté ; tout vient du code décompilé (incomplet) et des ressources.
- Les mises en page et images de la référence n'ont pas été examinées ; l'interface d'accès au serveur n'a volontairement pas
  été lue.
- Les retouches locales de listes (ajout, retrait) sont décrites telles que lues, sans certitude sur leur but.
- Aucun essai sur Xiaomi Box.

## Tickets créés

#85 masquage de catégories · #86 verrouillage par code · #92 filtres langue / plateforme des films · #93 ordre de la source · #90 groupes du Direct dans le lecteur.
