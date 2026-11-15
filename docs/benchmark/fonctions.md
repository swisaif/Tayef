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
| Rangée « Continuer la lecture » | partiel (écran d'historique du direct vu, reprise des films à confirmer) | oui (`ui/home/HomeViewModel.kt`, `domain/history/WatchHistory.kt`) | fort | — | Point fort de Tayef : une carte par série, retrait annulable. |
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

## 3. TV en direct

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Liste de chaînes avec numéros | oui | oui (`ui/browse/BrowseScreen.kt`, `LiveList`) | fort | — | Numéro du serveur, sinon rang. |
| Zapping ▲▼ / CH+ CH−, saisie d'un numéro, dernière chaîne | partiel (zapping vu, saisie numérique à confirmer) | oui (`ui/player/PlayerScreen.kt`, `domain/player/ChannelEntry.kt`) | fort | — | Déjà couvert. |
| Programme en cours et suivant | à confirmer (une entrée de menu « EPG » et un libellé « pas de guide » seulement ; aucune logique lue) | oui (`ui/live/ChannelPreview.kt`, `InfoPage` du lecteur) | fort | — | Tayef charge le court programme à la demande. |
| Guide des programmes en grille horaire | non vu | non | fort | L | Gros chantier : volume de données, fuseaux horaires, navigation D-pad en 2D. Dépend de la qualité du guide du serveur. |
| Rattrapage / replay (`tv_archive`) | oui (le lecteur du direct propose de choisir une date puis une heure de début parmi des plages d'archive annoncées par le service de la référence) | non | fort | L | Seulement si le serveur de l'utilisateur annonce une archive pour la chaîne (champ `tv_archive`, à vérifier sur une réponse réelle sans la consigner) ; jamais de simulation. Chez la référence les plages viennent d'un service propre, pas du standard Xtream. |
| Chaînes récentes | oui (écran d'historique du direct) | partiel (`recentChannels` alimente le sous-ensemble « récentes » de `BrowseViewModel`) | moyen | S | À vérifier côté interface : visibilité du filtre. |
| Masquer des catégories de chaînes (« bouquets ») | oui (réglage protégé par un code, Live seulement) | non | fort | M | Voir aussi `categories.md`. À stocker localement par source. |
| Plusieurs versions d'une même chaîne | non vu | oui (`ChannelVariants`, bouton « versions ») | moyen | — | Avantage Tayef. |
| Radio | oui (écran dédié) | non | faible | M | Hors périmètre actuel ; à ne retenir que s'il y a un besoin réel. |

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
| Informations techniques du flux (débit, images/s, codec, résolution) | à confirmer (libellés d'un écran « informations média » dans les ressources, probablement issus d'une bibliothèque) | partiel (résolution et débit dans le panneau Qualité) | moyen | M | Un panneau « infos du flux » discret aiderait au support ; données réellement fournies par Media3 seulement. |
| Choix du moteur de lecture (deux moteurs proposés) | oui (réglage) | non | faible | M | Coûteux à tester ; Tayef a un seul lecteur et un repli `.ts`. |
| Lancer dans un lecteur externe | non vu | non | faible | M | Aucun indice net dans la référence ; à écarter faute de besoin. |
| Diffusion vers un autre écran (cast) | oui (bibliothèque Cast intégrée) | non | moyen | L | Dépend d'appareils compatibles ; contrôle à repenser pour la télécommande. |
| Reprise de lecture | partiel | oui (`domain/progress/*`) | fort | — | Avantage Tayef : jamais de lecture automatique au retour. |
| Épisode suivant automatique | à confirmer | oui (carte « Épisode suivant », compte à rebours annulable) | fort | — | Déjà couvert. |

## 5. Recherche

| Fonction (nos mots) | Référence | Tayef | Intérêt TV | Effort | Remarques |
| --- | --- | --- | --- | --- | --- |
| Recherche texte sur films, séries, chaînes | partiel (un mode « recherche » existe dans les adaptateurs de listes ; portée exacte à confirmer) | oui (`ui/search/SearchScreen.kt`) | fort | — | Locale, instantanée, sans réseau. |
| Clavier à l'écran intégré | oui (un service de saisie et un clavier maison sont présents) | oui (`TvKeyboard`, ligne de chiffres) | fort | — | Déjà couvert. |
| Recherche limitée au groupe courant ou à tout le catalogue | non vu | oui | moyen | — | Avantage Tayef. |
| Historique des recherches | à confirmer | oui (`domain/search/SearchHistory.kt`) | moyen | — | Déjà couvert. |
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

## Synthèse : fonctions à étudier en priorité (un ticket chacune, au choix du propriétaire)

1. **Masquer des catégories de chaînes**, par source, avec code PIN facultatif (fort, M).
2. **Rattrapage (replay)** des chaînes du direct, si le serveur de l'utilisateur annonce une archive (fort, L) ; **guide des programmes en grille** ensuite (fort, L), après un test de la qualité du guide chez l'utilisateur.
3. **Panneau « infos du flux »** et **test de débit** pour le diagnostic (moyen, S à M).
4. **Sous-titres externes** avec parcours clair à la télécommande (moyen, M).
5. **Recherche vocale** : seulement après un essai du micro de la télécommande sur la Xiaomi Box.

## Non vérifié et limites de l'analyse

- L'application de référence n'a jamais été exécutée : tout vient de la lecture du code décompilé et des ressources.
- La décompilation est incomplète (l'outil signale des erreurs) ; le lecteur principal, très long, n'a été parcouru que par
  recherches ciblées, pas lu en entier.
- Les mises en page et les images de la référence n'ont pas été examinées : l'ergonomie réelle (focus, enchaînement des
  écrans) reste inconnue.
- L'interface d'accès au serveur de la référence n'a volontairement pas été lue (adresses et paramètres sensibles).
- Une relecture indépendante par un second agent n'a pas pu être faite (il n'avait pas accès aux fichiers).
- Aucun essai sur Xiaomi Box.
















