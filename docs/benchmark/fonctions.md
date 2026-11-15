# Benchmark fonctionnel — application de référence (analyse locale)

Ticket #80. Analyse faite en local sur le poste du propriétaire, à partir d'une application IPTV tierce décompilée.
Seules des **idées** sont décrites, avec nos propres mots. Aucun code, texte, image, logo, nom de marque, adresse de serveur,
identifiant ou ressource de cette application n'est repris. Rien n'est écrit sur la vérification de licence, l'activation,
la publicité, les DRM ou les contrôles d'accès (règles du projet).

La décompilation est partielle (beaucoup de classes illisibles) : toute fonction déduite d'un simple indice (nom d'écran,
clé de ressource) est marquée **à confirmer**.

## Légende

- **Référence** : `oui` (écran ou logique lue) · `partiel` · `à confirmer` (indice indirect) · `non vu`
- **Tayef** : `oui` / `partiel` / `non`, avec l'écran ou le fichier
- **Intérêt TV** (box à la télécommande) : `fort` / `moyen` / `faible`
- **Effort** : `S` / `M` / `L` (« — » : déjà couvert)

## 1. Accueil

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Entrées principales Films · Séries · Direct · Réglages sous forme de carrousel d'images | oui | oui (`ui/home/HomeScreen.kt` : 3 tuiles LIVE · SÉRIES · FILMS, Réglages dans la barre du haut) | fort | — | Déjà couvert ; Tayef a un focus initial mémorisé. |
| Rangée « Continuer la lecture » | à confirmer (aucune rangée de reprise lue sur l'accueil ; la position et la langue sont mémorisées par film) | oui (`ui/home/HomeViewModel.kt`, `domain/history/WatchHistory.kt`) | fort | — | Point fort de Tayef : une carte par série, retrait annulable. |
| Rangée « Favoris » | à confirmer (listes de favoris vues pour films, séries et chaînes ; leur place sur l'accueil non établie) | oui (`ui/home/HomeScreen.kt`) | moyen | — | Présent des deux côtés. |
| Rangées éditoriales (tendances, nouveautés, par genre) | à confirmer | partiel (`domain/catalog/CatalogLayoutBuilder.kt` : groupes « Derniers films » et « Dernières séries », mais aucune rangée sur l'Accueil) | moyen | M | Possible depuis les métadonnées locales (date d'ajout, note). Jamais de « tendance » inventée : aucune donnée de popularité fiable côté serveur de l'utilisateur. |
| Mise en avant d'un contenu (bandeau héros) | à confirmer | non | faible | M | Demanderait une règle de choix honnête (dernier ajout, note de la source). |

## 2. Catalogue films / séries

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Parcours par catégories puis liste de contenus | oui | oui (`ui/browse/BrowseScreen.kt`, groupes + filtres) | fort | — | Tayef : un seul niveau de groupes, subdivisions en filtres (D22). |
| Filtre de langue des séries | partiel (un paramètre de langue semble être transmis au serveur de la référence, à confirmer) | oui (`FilterKey.LANG_*`, `CatalogGroupRules.LANGUAGES`) | fort | — | Chez Tayef le filtre est local, d'après le nom de catégorie. |
| Tris (récents, notes) | à confirmer | oui (tri « ajouts récents », groupe « Les mieux notés », `ItemOrder`) | moyen | — | Tayef n'utilise jamais l'année de sortie ni la date de synchronisation. |
| Collections ou sagas | non vu | non | moyen | M | Utile seulement si la source fournit un lien fiable entre films ; ne pas deviner d'après le titre. |
| Fiche : résumé, genre, distribution, durée, note, année | oui | oui (`ui/detail/MovieDetailScreen.kt`, `ui/detail/SeriesDetailScreen.kt`) | fort | — | Fiche utilisable même hors ligne (route stable). |
| Bande-annonce | partiel (écran de lecture YouTube et libellé « voir la bande-annonce » vus, origine du lien à confirmer) | non | moyen | M | À faire seulement si le serveur de l'utilisateur fournit explicitement le lien ; sinon rien. |
| Saisons et épisodes, reprise par épisode | oui | oui (`ui/detail/SeriesDetailScreen.kt`) | fort | — | Tayef : épisode suivant et « série terminée » déjà gérés. |
| Mention « dernier épisode / dernière saison » | partiel (libellés vus) | partiel (saison et numéro affichés, pas de mention « dernier ») | faible | S | Se calcule localement depuis la liste d'épisodes de la source. |
| « Ma liste » distincte des favoris (films et séries) | partiel (deux listes distinctes vues dans le code : favoris et « ma liste », sens exact à confirmer) | non (favoris seulement : `FavoriteKey`, `AppContainer.favoriteKeys`) | moyen | M | À ne retenir que si l'usage « à regarder plus tard » est clair ; sinon les favoris suffisent. |
| Casting avec photos des acteurs | oui (liste horizontale avec photos, données d'une base publique de métadonnées) | non (texte seulement) | moyen | L | Exige un service tiers ; voir section 11 pour les contraintes. |
| Classification d'âge et motifs (violence, langage…) | oui (étiquette « 18+ » et liste de motifs, d'après une base publique) | non | moyen | L | Aucune donnée équivalente dans la réponse Xtream standard ; ne jamais en fabriquer. |
| Badges techniques sur la fiche (SD, HDR, 5.1) | oui (champ de qualité fourni par le service de la référence) | partiel (badges lus dans le titre : `DisplayTitle`) | moyen | S à M | Voir section 11 : la fiche détaillée standard peut contenir des informations vidéo et audio. |
| Choix de la version linguistique d'un film (français, anglais, tunisien) | oui (bouton « langue » dans la fiche) | non (des versions n'existent que pour les chaînes) | moyen | L | Chez la référence le service regroupe les versions ; en Xtream chaque version est un film distinct. |

## 3. TV en direct

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Liste de chaînes avec numéros | oui | oui (`ui/browse/BrowseScreen.kt`, `LiveList`) | fort | — | Numéro du serveur, sinon rang. |
| Zapping ▲▼ / CH+ CH−, saisie d'un numéro, dernière chaîne | partiel (zapping vu, saisie numérique à confirmer) | oui (`ui/player/PlayerScreen.kt`, `domain/player/ChannelEntry.kt`) | fort | — | Déjà couvert. |
| Programme en cours et suivant | partiel (un bandeau « programmes de la chaîne » glisse en bas pendant 4 s ; son contenu exact est à confirmer) | oui (`ui/live/ChannelPreview.kt`, `InfoPage` du lecteur) | fort | — | Tayef charge le court programme à la demande. |
| Guide des programmes en grille horaire | non vu (l'entrée « guide » du menu racine ouvre simplement la liste du direct avec son bandeau de programmes) | non | fort | L | Gros chantier : volume de données, fuseaux horaires, navigation D-pad en 2D. Dépend de la qualité du guide du serveur. |
| Rattrapage / replay (`tv_archive`) | oui (lecteur dédié : choix d'un jour parmi ceux annoncés, puis d'une heure parmi 24 créneaux, puis « Regarder » ; l'adresse d'archive est composée à partir du jour et de l'heure) | non | fort | L | Seulement si le serveur de l'utilisateur annonce une archive pour la chaîne (champ `tv_archive`, à vérifier sur une réponse réelle sans la consigner) ; jamais de simulation. Chez la référence les plages viennent d'un service propre, pas du standard Xtream. |
| Chaînes récentes | non vu (l'« historique du direct » de la référence est en réalité l'écran de rattrapage, pas une liste de chaînes regardées) | partiel (`recentChannels` alimente le sous-ensemble « récentes » de `BrowseViewModel`) | moyen | S | À vérifier côté interface : visibilité du filtre. |
| Masquer des catégories de chaînes (« bouquets ») | oui (réglage protégé par un code, Live seulement) | non | fort | M | Voir aussi `categories.md`. À stocker localement par source. |
| Plusieurs versions d'une même chaîne | non vu | oui (`ChannelVariants`, bouton « versions ») | moyen | — | Avantage Tayef. |
| Radio | oui (écran dédié) | non | faible | M | Hors périmètre actuel ; à ne retenir que s'il y a un besoin réel. |
| Changer de catégorie depuis le lecteur du direct | oui (tiroir de catégories et de chaînes ouvert dans le lecteur) | non (`ChannelListPanel` ne montre que la file ouverte depuis le catalogue) | moyen | M | Éviterait de quitter la lecture pour parcourir un autre groupe ; Tayef a déjà les groupes et filtres (`CatalogLayoutBuilder`). |
| Filtre d'une liste par catégorie et par texte (fenêtre « filtre ») | oui | oui (`FilterPanel` et recherche dans le groupe) | — | — | Tayef est plus riche (dimensions combinables). |

## 4. Lecteur

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Choix de piste audio et de sous-titres | oui | oui (`ui/player/PlayerPanels.kt`, `PlayerTracks.kt`) | fort | — | Tayef met l'arabe en tête (`ArabicTrackPolicy`). |
| Sous-titres externes (fichier lié à un contenu) | oui (un fichier de sous-titres par adresse, associé au film ou à l'épisode, ajouté au flux au lancement) | non | moyen | M | La réponse Xtream standard ne fournit pas ces fichiers : à n'envisager que si la source les donne ou si l'utilisateur en ajoute un lui-même (parcours lisible à la télécommande, formats limités). |
| Style des sous-titres (taille, couleur, fond, contour, position) | à confirmer | oui (`SubtitleStyleEditor`) | moyen | — | Avantage Tayef. |
| Vitesse de lecture | non vu (seulement des libellés de bibliothèques, aucun choix de vitesse lu dans le lecteur) | oui (`SettingsPage.SPEED`) | moyen | — | Désactivée en direct. Avantage Tayef. |
| Format d'image (ajusté, rempli, 16:9, 4:3) | à confirmer (un libellé « échelle » seulement, aucun code de redimensionnement lu) | oui (`AspectMode`) | moyen | — | Déjà couvert. |
| Qualité vidéo manuelle | partiel (sélecteur de qualité vu) | oui (`QualityPolicy`) | moyen | — | Déjà couvert. |
| Minuterie de mise en veille | non vu (aucune occurrence dans le code de l'application) | oui (`SleepTimer`) | moyen | — | Avantage Tayef (minutes ou fin de l'épisode). |
| Informations techniques du flux (débit, images/s, codec, résolution) | oui pour le direct (débit et résolution affichés à l'écran) ; pour les films, à confirmer | partiel (résolution et débit dans le panneau Qualité) | moyen | M | Un panneau « infos du flux » discret aiderait au support ; données réellement fournies par Media3 seulement. |
| Choix du moteur de lecture (deux moteurs proposés) | oui (réglage) | non | faible | M | Coûteux à tester ; Tayef a un seul lecteur et un repli `.ts`. |
| Lancer dans un lecteur externe | non vu | non | faible | M | Aucun indice net dans la référence ; à écarter faute de besoin. |
| Diffusion vers un autre écran (cast) | oui (bibliothèque Cast intégrée) | non | moyen | L | Dépend d'appareils compatibles ; contrôle à repenser pour la télécommande. |
| Aperçu de la scène au survol de la barre de progression | oui (miniature construite à partir d'un petit fichier d'aperçu fourni par le service de la référence) | non | moyen | L | Non transposable tel quel : dépend d'un fichier produit par le serveur ; rien de tel dans le protocole standard. |
| Verrouillage des commandes | partiel (boutons présents, mais la fonction est vide dans le code lu) | non | faible | S | Non abouti chez la référence ; sans intérêt sans besoin exprimé (enfants, par exemple). |
| Détection d'un écran 4K et choix de la plus haute qualité | oui (test des modes de l'écran, puis choix de la meilleure piste vidéo) | partiel (Automatique ou hauteur choisie, pas de test des capacités de l'écran) | moyen | S à M | À valider sur Xiaomi Box ; Media3 limite déjà la qualité selon l'écran. |
| Bouton « Réessayer » après une erreur de lecture | oui | oui (`PlayerErrorPanel`, « Essayer l'autre format ») | — | — | Tayef va plus loin (repli `.ts`). |
| Reprise de lecture | oui (fenêtre « reprendre / recommencer » ; position, piste de sous-titres et langue mémorisées par film) | oui (`domain/progress/*`) | fort | — | Avantage Tayef : jamais de lecture automatique au retour. |
| Épisode suivant automatique | oui (carte « épisode suivant » avec compte à rebours circulaire) | oui (carte « Épisode suivant », compte à rebours annulable) | fort | — | Déjà couvert. |

## 5. Recherche

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Recherche texte sur films, séries, chaînes | partiel (un mode « recherche » existe dans les adaptateurs de listes ; portée exacte à confirmer) | oui (`ui/search/SearchScreen.kt`) | fort | — | Locale, instantanée, sans réseau. |
| Clavier à l'écran intégré | oui (un service de saisie et un clavier maison sont présents) | oui (`TvKeyboard`, ligne de chiffres) | fort | — | Déjà couvert. |
| Recherche limitée au groupe courant ou à tout le catalogue | non vu | oui | moyen | — | Avantage Tayef. |
| Historique des recherches | oui (dernières recherches et suggestions mémorisées) | oui (`domain/search/SearchHistory.kt`) | moyen | — | Déjà couvert. |
| Recherche vocale | à confirmer (seulement un libellé générique d'une bibliothèque standard) | non | moyen | M | Dépend du micro de la télécommande Xiaomi : à valider sur l'appareil avant tout ticket. |

## 6. Profils et contrôle parental

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Code PIN local qui protège des réglages sensibles, modifiable | oui | non | moyen | M | Pour Tayef : stockage sécurisé, saisie au clavier TV, essais limités. |
| Catégories verrouillées par un code | oui (une catégorie précise du direct, fixée dans le code de l'application, ne s'ouvre qu'après saisie du code) | non | moyen | M | Le choix des catégories verrouillées n'est pas laissé à l'utilisateur ; pour Tayef il faudrait le lui laisser (liste locale par source). |
| Profils multiples | non vu | non | moyen | L | Aucun indice net ; à écarter tant qu'un besoin n'est pas exprimé. |
| Masquage des contenus adultes | non vu | non | moyen | M | Si un jour : uniquement d'après les noms de catégories du serveur de l'utilisateur, jamais par heuristique sur les titres. |

## 7. Sources

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Une source par compte, actualisation manuelle | oui | oui (`ui/login/LoginScreen.kt`, `ui/account/AccountScreen.kt`) | fort | — | Déjà couvert, avec cache affiché d'abord et échec non bloquant. |
| Plusieurs comptes ou listes | à confirmer | non | moyen | L | Touche tout le modèle (la clé `(sourceId, type, id)` existe déjà). |
| Import M3U / lecture de fichiers ou de partages réseau | à confirmer (clés de ressources qui ressemblent à celles d'une bibliothèque de démonstration, usage réel non établi) | non | moyen | L | Gros chantier produit et sécurité ; à ne décider qu'avec un besoin clair. |
| Plusieurs écrans simultanés | non vu | non | faible | L | Dépend de la limite de connexions du serveur de l'utilisateur. |
| Test de débit réseau | oui (page dédiée dans les réglages) | non | moyen | S | Utile pour diagnostiquer une box ; à faire sans serveur tiers imposé. |

## 8. Réglages et confort

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Plusieurs langues d'interface | oui (huit environ) | oui (FR + AR, `values/`, `values-ar/`) | fort | — | Tayef se limite volontairement aux deux langues du projet. |
| Page d'informations du compte (statut, échéance, connexions) | oui | oui (`ui/account/AccountScreen.kt`) | moyen | — | Déjà couvert. |
| Choix de la langue de l'interface dans l'application | oui (fenêtre à l'ouverture : anglais, français, arabe, avec drapeaux) | **oui** (ticket #3 : sélecteur « FR \| العربية » dans l'en-tête, `data/AppLanguage.kt`, `LanguageSwitch` ; indépendant de la langue du système) | fort | — | Correction après relecture : l'analyse initiale indiquait « non ». |
| Vider les caches | à confirmer | oui (cache d'images, catalogue) | moyen | — | Déjà couvert. |
| Thèmes de couleur | non vu | non | faible | M | Identité visuelle unique voulue pour Tayef. |
| Taille du texte | non vu | non | moyen | M | Utile en 50" ; à voir avec la réduction des animations. |
| Sauvegarde et restauration des réglages | non vu | non | faible | M | Peu pertinent sur une box sans compte. |

## 9. Notifications

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Notification de lecture en cours | oui (service média) | partiel (cartes « Continuer à regarder » de l'accueil Android TV, `domain/watchnext/*`) | moyen | — | Chemin différent mais équivalent côté TV. |
| Alerte de proche expiration de l'abonnement | à confirmer | partiel (échéance visible dans `AccountScreen`) | moyen | S | Seulement avec la date fournie par le serveur de l'utilisateur ; bandeau discret, jamais de notification intrusive. |
| Alerte « nouvel épisode » | non vu | non | moyen | L | Exige de comparer des listes d'épisodes entre deux actualisations ; faux positifs à éviter. |

## 10. Écran par écran (lecture des classes, des widgets et de mises en page de la référence)

Lecture par signatures de méthodes, identifiants de widgets, mises en page et début de corps des fonctions clés ; pas de
relecture ligne à ligne des plus longues classes.

### 10.1 Démarrage
- **Fait** : vidéo d'introduction avec bouton « passer » ; choix de la langue de l'interface (anglais, français, arabe).
- **Chez Tayef** : introduction sonore courte (`SplashPolicy`) ; choix de la langue dans l'en-tête (ticket #3).
- **À retenir** : rien de nouveau.

### 10.2 Accueil
- **Fait** : carrousel d'images Films · Séries · Direct · Réglages, avec barres de progression pendant le chargement et un
  bandeau d'avertissement.
- **Chez Tayef** : trois tuiles, rangées « Continuer la lecture » et « Favoris », bandeau de synchronisation non bloquant.
- **À retenir** : rien de nouveau.

### 10.3 Grille des catégories
- **Fait** : six colonnes, une image par catégorie, ordre du serveur, ouverture directe de la liste de contenus.
- **Chez Tayef** : groupes et filtres sans niveau supplémentaire (D22), couvertures de groupes (`GroupCovers`).
- **À retenir** : voir `categories.md`.

### 10.4 Liste de contenus d'une catégorie
- **Fait** : grille paginée ; champ de recherche avec clavier intégré ; suggestions et dernières recherches mémorisées ;
  fenêtre de filtre (catégorie et texte) ; favoris et « ma liste » pour films et séries.
- **Chez Tayef** : `BrowseScreen` paginé, recherche locale, filtres combinables, favoris.
- **À retenir** : « ma liste », à n'ajouter que si son rôle est clair.

### 10.5 Fiche d'un film
- **Fait** : fenêtre qui monte sur l'image de fond ; année, durée, classification, badges (SD, HDR), note en pourcentage,
  genres, acteurs avec photos, réalisateur et scénariste ; boutons langue, bande-annonce, favori, ma liste, regarder ;
  un extrait vidéo semble joué dans la fiche (à confirmer).
- **Chez Tayef** : `MovieDetailScreen` : affiche, année, durée, note, genre, résumé, réalisateur, distribution, reprise.
- **À retenir** : bande-annonce, badges techniques, éventuellement casting avec photos (service tiers).

### 10.6 Fiche d'une série
- **Fait** : saisons en onglets, épisodes avec vignette, badges de qualité, bande-annonce, mention « complète ».
- **Chez Tayef** : `SeriesDetailScreen` : saisons, épisodes, reprise par épisode, « série terminée ».
- **À retenir** : bande-annonce si le serveur la fournit.

### 10.7 Lecteur des films et des épisodes
- **Fait** : lecture/pause, ±10 s, précédent/suivant, muet, dialogue de sous-titres (avec fond réglable), réglages (audio,
  qualité), diffusion vers un autre écran, aperçu de la scène, carte « épisode suivant » avec compte à rebours,
  bouton « Réessayer », adaptation de l'échelle d'affichage à l'écran, détection d'un écran 4K ; OK affiche les contrôles,
  ◀ ▶ avancent par pas de 10 s.
- **Chez Tayef** : barre à quatre contrôles, panneau « Audio et sous-titres » puis « Autres réglages », vitesse, format,
  qualité, minuterie, style des sous-titres, carte « épisode suivant ».
- **À retenir** : détection 4K (à valider sur la box) ; le reste est déjà couvert ou non transposable.

### 10.8 Lecteur du direct
- **Fait** : tiroir à gauche avec catégories puis chaînes ; numéro de chaîne affiché ; ▲ ▼ pour zapper ; bandeau de
  programmes qui glisse pendant 4 s ; débit et résolution affichés ; fenêtre de filtre ; favoris de chaînes ; une
  catégorie verrouillée par code.
- **Chez Tayef** : zapping, saisie d'un numéro, dernière chaîne, bannière, liste rapide des chaînes de la file, favoris
  par appui long.
- **À retenir** : changer de catégorie sans quitter la lecture ; affichage optionnel du débit.

### 10.9 Rattrapage
- **Fait** : lecteur dédié ; liste des jours annoncés, puis des heures (24 créneaux), puis « Regarder » ; la lecture reprend
  à l'heure choisie ; les créneaux hors plages annoncées ne sont pas proposés.
- **Chez Tayef** : absent.
- **À retenir** : voir section 11 : un choix par programme serait plus lisible qu'un choix par heure.

### 10.10 Radio
- **Fait** : mêmes widgets et mêmes méthodes que le lecteur du direct (catégories, liste, numéro, bandeau), pour des
  chaînes audio.
- **Chez Tayef** : absent, hors périmètre.

### 10.11 Réglages
- **Fait** : cinq pages : informations du compte, code, bouquets (masquer des catégories du direct, derrière le code),
  test de débit (téléchargement, envoi, latence), choix du moteur de lecture.
- **Chez Tayef** : `AccountScreen` : compte, actualisation, caches, seuil « regardé », sons, accueil Android TV.
- **À retenir** : masquage de catégories, test de débit.

### 10.12 Hors connexion
- **Fait** : écran dédié « aucune connexion » vers lequel la perte du réseau renvoie.
- **Chez Tayef** : cache affiché d'abord, échec réseau non bloquant, jamais de redirection : **mieux**.

## 11. Ce que révèle la couche réseau (idées applicables au protocole standard)

Cette section décrit la **forme** des échanges, jamais les adresses, scripts, clés, identifiants ni codes. Aucun serveur n'a
été interrogé : tout vient de la lecture du code.

### 11.1 Trois sources de données chez la référence
1. **Un service propre**, interrogé par un paramètre d'opération : liste des langues (avec drapeau), catégories par langue
   (films, séries), chaînes d'une catégorie avec leurs champs de rattrapage et de sous-titres, films avec qualité,
   année et bande-annonce, favoris de chaînes, plages d'archive, fichiers d'aperçu. **Non transposable** : Tayef ne
   parle qu'au serveur Xtream de l'utilisateur.
2. **Le protocole Xtream standard** : chaînes en direct, séries, fiche d'une série (`get_series_info`), comme chez Tayef.
3. **Des bases publiques de métadonnées** (de type TMDB et IMDb) : fiches de films, de séries et d'épisodes, distribution
   avec photos, genres, affiches, fonds d'écran, classification d'âge.

### 11.2 Champs du protocole standard que la référence lit et que Tayef ne lit pas (vérifié dans `data/`)
| Champ standard | Usage chez la référence | Chez Tayef | Remarque |
| --- | --- | --- | --- |
| Lien de bande-annonce (`youtube_trailer`) | Bouton « bande-annonce » des films et des séries | non lu | À vérifier sur une réponse réelle du serveur de l'utilisateur ; sans lien, aucun bouton. |
| Note sur cinq (`rating_5based`) | Note affichée | non lue | `rating` est déjà lu ; peu de gain. |
| Durée moyenne d'un épisode (`episode_run_time`) | Affichage dans la fiche | non lue | Utile quand l'épisode n'a pas de durée. |
| Réalisateur d'une série (`director`) | Affichage | non lu pour les séries | Déjà lu pour les films. |
| Archive de la chaîne (`tv_archive`, durée d'archive) et identifiant du guide (`epg_channel_id`) | La référence passe par son service propre pour le rattrapage | non lus | Champs du protocole standard : **à vérifier sur une réponse réelle**, sans la consigner dans le dépôt. Base d'un rattrapage chez Tayef. |
| Informations vidéo et audio d'une fiche (`info`) | Badges de qualité (SD, HDR, 5.1) fournis par le service de la référence | non lues | Si le serveur les fournit : badges « 4K · HDR · 5.1 », jamais déduits. À vérifier. |

### 11.3 Pistes concrètes déduites
1. **Bande-annonce** : lire le champ, afficher le bouton seulement s'il existe, ouvrir dans un lecteur compatible TV
   (S à M ; dépend de la présence d'une application ou d'un lecteur capable de lire le lien).
2. **Rattrapage** : afficher l'archive d'une chaîne seulement si le serveur l'annonce ; proposer le jour puis le programme
   (liste du guide du jour) plutôt que l'heure ; composer l'adresse d'archive du protocole standard (L).
3. **Badges techniques** depuis les informations de la fiche, quand elles existent (S).
4. ~~Langue de l'interface réglable dans l'application~~ : déjà présente (ticket #3).
5. **Enrichissement par une base publique** (casting avec photos, classification d'âge) : décision produit à part. Contraintes :
   clé d'accès à gérer sans la mettre dans le dépôt, mentions de source obligatoires, envoi des titres à un tiers (à
   expliquer à l'utilisateur), risque d'associer le mauvais film (« ne jamais inventer »). Effort L.

### 11.4 Ce que la référence fait et que nous n'allons pas reprendre
- aperçu de scène par fichiers produits côté serveur (inexistant en Xtream standard) ;
- liste de langues et regroupement des versions d'un film fournis par un service propre.

## Synthèse : fonctions à étudier en priorité (un ticket chacune, au choix du propriétaire)

1. **Masquer des catégories de chaînes**, par source, avec code PIN facultatif (fort, M).
2. **Rattrapage (replay)** des chaînes du direct, si le serveur de l'utilisateur annonce une archive, avec choix par programme
   (fort, L) ; **guide des programmes en grille** ensuite (fort, L), après un test de la qualité du guide chez l'utilisateur.
3. ~~Langue de l'interface réglable~~ : déjà présente dans Tayef (ticket #3, sélecteur « FR | العربية »).
4. **Bande-annonce** si le serveur fournit le lien, et **badges techniques** (4K, HDR, 5.1) si la fiche les contient (moyen, S à M).
5. **Changer de catégorie depuis le lecteur du direct** (moyen, M).
6. **Panneau « infos du flux »** et **test de débit** pour le diagnostic (moyen, S à M).
7. **Sous-titres externes** avec parcours clair à la télécommande (moyen, M).
8. **Recherche vocale** : seulement après un essai du micro de la télécommande sur la Xiaomi Box.
9. **Enrichissement par une base publique** (casting avec photos, classification d'âge) : décision produit à part (L).

## Non vérifié et limites de l'analyse

- L'application de référence n'a jamais été exécutée : tout vient de la lecture du code décompilé et des ressources.
- La décompilation est incomplète (l'outil signale des erreurs). Les classes les plus longues (lecteur principal, lecteur du
  direct, fiches) ont été lues par signatures de méthodes, identifiants de widgets, mises en page et début de corps de
  fonctions clés, **pas ligne à ligne** : une fonction absente de ces extraits peut exister.
- Les images, les animations et l'ergonomie réelle (focus, enchaînement des écrans) n'ont pas été vus : seules les mises en
  page textuelles ont été lues.
- L'interface d'accès aux serveurs a été lue pour sa **forme** seulement (opérations, paramètres, types de réponses) ;
  aucune adresse, clé, nom de script ni code n'est consigné, et aucun serveur n'a été interrogé.
- Les champs « standard » de la section 11.2 sont ceux du protocole connu ; leur présence réelle dépend du serveur de
  l'utilisateur et doit être vérifiée sur une réponse réelle, sans la consigner dans le dépôt.
- Une relecture indépendante par un second agent n'a pas pu être faite (il n'avait pas accès aux fichiers).
- Aucun essai sur Xiaomi Box.

## Tickets créés (tableau de bord #16, lot 6)

#85 catégories masquées · #86 code PIN et catégories verrouillées · #87 rattrapage · #88 guide en grille · #89 bande-annonce et infos techniques · #90 changer de groupe depuis le lecteur du Direct · #91 infos du flux et test de débit · #92 filtres langue / plateforme des films · #93 ordre de la source · #94 sous-titres externes · #95 recherche vocale · #96 rappel d'expiration. Enrichissement par une base publique (casting, classification d'âge) : décision produit, pas de ticket tant qu'elle n'est pas prise.
