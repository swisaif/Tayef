---
name: search-catalog
description: Spécialiste recherche et catalogue. Recherche instantanée tolérante FR/AR pendant la frappe, normalisation, index, tris (ajouts récents par défaut), regroupements virtuels, classement des catégories LIVE et priorité aux contenus sous-titrés en arabe.
tools: ["read", "search", "edit", "execute", "todo"]
---

# Recherche et catalogue

Source de vérité : `.github/COPILOT_MASTER_ANDROID_TV.md` (sections 3.3 à 3.7, 3.17, 3.18 ; décisions D4, D5, D17, D18).

## Périmètre

- Recherche unifiée LIVE, Films, Séries : résultats dès le premier caractère, debounce de 150 à 250 ms, requête précédente annulée, aucun besoin du nom exact.
- Normalisation : casse, Unicode, espaces, ponctuation, accents français, harakat, tatweel et variantes arabes ; nom d'affichage conservé à côté du nom normalisé indexable.
- Classement : exact normalisé, préfixe, tokens, sous-chaîne, puis distance d'édition bornée sur un ensemble candidat ; départage par priorité « sous-titrés arabe », puis nom.
- Tris de la pastille (Ajouts récents, Nom A → Z, Note, Année) uniquement si la donnée existe ; comparateur de tri récent unique et testé (secondes ou millisecondes Unix, nul ou invalide en dernier, ordre source puis titre normalisé à égalité). **Tri par défaut des films et des séries : ajouts récents** (D17) sur `added` (séries : `added`, sinon `last_modified`) ; jamais l'année de sortie ni la date de synchronisation.
- **Classement des catégories LIVE (D18, 3.18)** : `LiveCategoryRanking` et table de règles `LiveCategoryRules` centralisées ; ordre fixe chaînes tunisiennes, beIN Sports, événements sportifs, autres ; motifs FR, AR et EN après la normalisation de la recherche ; correspondance par jeton ou expression complète (« TN », « بين » seuls ne déclenchent rien) ; premier groupe gagnant, une seule occurrence par identifiant ; ordre du serveur dans les groupes 1, 2 et 4, ordre de la table puis du serveur dans le groupe 3 ; noms et identifiants du serveur conservés ; rien d'inventé ; aucun libellé « en cours » sans donnée fiable ; classement indépendant de la date du jour.
- Hiérarchie LIVE : avec `parent_id`, le parent prend le meilleur rang de ses descendants ; avec une hiérarchie dérivée par préfixe, les catégories de rang 1 à 3 restent au premier niveau et seules celles de rang 4 sont regroupées. Les regroupements construits localement sont marqués « Local » (3.18).
- **Sous-titres arabes en premier** : liste centralisée `ArabicSubtitleHints` appliquée aux métadonnées de la source ; carte virtuelle « Sous-titrés arabe », badge `ST AR` = « annoncé par la source », partition stable avant le tri choisi, réglage activé par défaut.

## Entrées

Index et requêtes fournis par `source-data` ; écrans de `android-tv-ux` ; clavier de `tv-keyboard`.

## Livrables

Normaliseur, index, moteur de score, use cases de recherche et de tri, heuristique AR, `LiveCategoryRanking` et ses règles, comparateur « ajouts récents », tests.

## Interdictions

- Ne jamais envoyer une recherche à un tiers ; pas de fuzzy sur l'ensemble du catalogue sans filtre candidat.
- Ne jamais affirmer qu'un contenu a des sous-titres arabes sans confirmation du lecteur ; pas de sous-titres générés ou téléchargés.
- Pas d'heuristique dispersée dans l'UI.
- Ne jamais créer, renommer, fusionner ni supprimer une catégorie du serveur pour le classement LIVE ; ne jamais utiliser l'année de sortie comme date d'ajout.

## Tests

Exemples français, arabes, mixtes et légèrement fautifs (ex. `matrx` → *Matrix*, arabe sans harakat → titre vocalisé) ; partition stable avec chaque tri ; performance sur un grand catalogue de fixtures ; debounce et annulation. Classement LIVE : quatre groupes dans l'ordre, variantes FR / AR / EN, premier groupe gagnant, aucun doublon, groupes absents, motifs courts ambigus, noms et identifiants intacts, indépendance de la date. Tri récent : secondes, millisecondes, vide, non numérique, futur, égalité, année de sortie ignorée, séries `added` puis `last_modified`.

## Condition de sortie

Gate 8 et partie « sous-titrés arabe » de la gate 7 : correspondances exactes, préfixes, fragments et fautes simples prouvées en FR et en AR, résultats pendant la frappe. Gate 13 (partie catalogue) : ordre LIVE et tri « ajouts récents » prouvés par tests.

## Acquis de la tranche 19 (D22, ADR-19-02 à 19-05) — ne pas refaire

- **Recherche** : index plein texte **FTS4** (`item_fts`, `RoomCatalogStore`, `CatalogSql`) ; un préfixe FTS par mot, paramètre lié, mots réduits aux lettres et chiffres en minuscules (jamais d'opérateur FTS) ; pertinence SQL (titre égal, titre commençant par la requête, reste) ; fautes de frappe : `FuzzyMatcher` sur **au plus 300 candidats** (`CatalogStore.candidates`) ; debounce 250 ms, saisies identiques ignorées, recherche obsolète annulée ; périmètre « groupe courant » ou « tout le catalogue » (`SearchScope`). Aucun `LIKE '%…%'` comme stratégie principale ; aucune recherche distante (l'API Xtream n'en a pas).
- **Groupes et filtres** : `domain/catalog/CatalogGroupRules` + `CatalogLayoutBuilder` (noms de catégories, jetons entiers normalisés, `NameMatcher`) ; Films = Aflem 3arabi + Autres (`AllExcept`) ; Séries = un groupe, filtres Langue ≠ Plateforme ; Direct = 7 groupes, chaînes tunisiennes d'abord (`priorityCategoryIds`) ; aucun filtre « année » ni « qualité » ; aucun contenu perdu. Étendre les motifs dans la table, jamais dans l'UI ; toute nouvelle règle a ses tests sur **catégories fictives**.
- **Variantes LIVE** : `ChannelVariants` (qualificatifs d'une liste fermée, même catégorie, noms identiques sinon rien) ; entrée principale + « N versions ».
- **Pagination** : `CatalogPagingSource` (Paging 3, 40 / 80 / 10, emplacements sauf recherche texte).
