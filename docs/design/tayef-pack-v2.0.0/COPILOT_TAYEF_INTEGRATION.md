# COPILOT — Intégrer Tayef / طيف dans l’application Android TV existante

## Mission

Tu travailles dans une base Android TV déjà préparée par Claude. Tu dois l’inspecter, conserver tout ce qui fonctionne, puis intégrer l’identité et l’ergonomie **Tayef / طيف** avec le package cible `fr.swisaif.tayef`.

Le pack associé est `Tayef_Android_TV_Assets_v2.0.0`. Lis aussi `README_INTEGRATION_FR.md`, `spec/design_tokens.json` et `spec/navigation_contract.yaml`.

## Règles absolues

1. Ne recrée pas le projet.
2. N’écrase pas une architecture fonctionnelle pour appliquer un exemple.
3. N’invente jamais d’API Xtream ni de champ absent : inspecte les DTO, dépôts et fixtures existants.
4. Ne mets aucun serveur, utilisateur, mot de passe ou token dans le code, les logs, les captures ou le dépôt.
5. L’application est un lecteur : elle ne fournit ni contenu ni abonnement.
6. Toute interaction critique doit fonctionner à la télécommande, sans tactile.
7. Compile et teste après chaque lot cohérent.
8. Si une décision dépend de l’existant, choisis l’adaptation minimale compatible et documente-la.

## Phase 0 — Audit obligatoire

Avant toute modification :

- identifier les modules Gradle, versions Kotlin/AGP, `minSdk`, `targetSdk` et `compileSdk` ;
- identifier le toolkit UI : Compose TV, Leanback/XML ou hybride ;
- cartographier les écrans, routes, ViewModels, repositories, DTO et état de focus ;
- repérer les fonctions opérationnelles : connexion, stockage sécurisé, refresh serveur, LIVE, séries, films, recherche, lecteur, sous-titres, favoris, historique ;
- exécuter les tests et un build Debug de référence ;
- créer `docs/tayef-baseline.md` avec : état constaté, éléments conservés, problèmes et plan minimal ;
- ne pas continuer tant que le build de référence n’est pas compris. Si le build est déjà cassé, isoler et consigner les erreurs préexistantes.

## Phase 1 — Migration de l’identité

Appliquer :

- nom affiché `Tayef` en français et `طيف` en arabe ;
- package/namespace cible `fr.swisaif.tayef` ;
- couleurs, dimensions, chaînes, icônes et visuels du pack ;
- bannière TV `@drawable/tayef_tv_banner` ;
- launcher `@mipmap/ic_launcher` ;
- `android:supportsRtl="true"` ;
- thème Tayef fusionné avec le thème technique existant.

Pour le renommage, mettre à jour de façon atomique : Gradle, packages Kotlin/Java, imports, manifeste, providers, Hilt/KSP/KAPT, Room, workers, receivers, services, tests, règles R8, liens profonds et éventuelles configurations Google. Ne change pas l’`applicationId` d’une application déjà publiée sans consigner clairement le risque de rupture de mise à jour.

Supprimer les noms visuels SWIVA/Veillo/Mivox présents dans l’UI et les ressources, mais ne supprime pas une clé technique ou une migration de données sans vérifier son rôle.

## Phase 2 — Système de design TV

Utiliser les jetons Tayef comme source de vérité :

- fond `#07111F` ;
- surface `#101C2E` ;
- focus `#27E1C1` ;
- spectre violet `#8B5CF6` et corail `#FF6B81` ;
- marge sûre 48 dp × 27 dp ;
- corps 16 sp, métadonnées 13 sp minimum ;
- focus : contour 3 dp, échelle 1,06, élévation ;
- un seul focus visible ;
- aucune animation décorative supérieure à 220 ms ;
- respecter le réglage système de réduction des animations si disponible.

Réutiliser le composant de carte TV déjà présent. Si aucun composant cohérent n’existe, adapter `templates/compose/TayefTvComponents.kt`. Ne mélange pas arbitrairement Material mobile et TV Material.

## Phase 3 — Parcours fonctionnel

Implémenter ou finaliser exactement :

```text
Accueil
  ├─ LIVE
  │   └─ catégories → sous-catégories → résultats récents → détail/lecture
  ├─ SÉRIES
  │   └─ catégories → sous-catégories → séries récentes → saisons → épisodes
  └─ FILMS
      └─ catégories → sous-catégories → films récents → détail/lecture
```

Contraintes :

- la barre principale reste stable ;
- le niveau courant est indiqué par un fil d’Ariane lisible mais non focusable ;
- une source sans sous-catégorie obtient un nœud synthétique `Tout` ;
- ne jamais afficher un écran vide intermédiaire uniquement pour respecter la hiérarchie ;
- les résultats sont triés par ajout récent ;
- les valeurs de date nulles/invalides sont en fin de liste ;
- l’ordre est stable à égalité ;
- le retour restaure focus et position de liste.

Créer un modèle de navigation indépendant des DTO réseau, par exemple :

```kotlin
data class CatalogNode(
    val id: String,
    val title: String,
    val type: ContentType,
    val parentId: String?,
    val children: List<CatalogNode>,
)
```

L’exemple n’est pas une obligation de réécriture : adapte-le au domaine existant.

## Phase 4 — Tri récent

Centraliser un comparateur testé :

1. parser secondes ou millisecondes Unix ;
2. timestamp valide décroissant ;
3. valeurs nulles/invalides en dernier ;
4. ordre source stable ;
5. titre normalisé en dernier départage.

Ajouter des tests pour : secondes, millisecondes, chaîne vide, valeur non numérique, égalité et fuseau d’affichage.

## Phase 5 — Français, arabe, RTL

- aucune chaîne utilisateur en dur dans les composants ;
- français dans `values`, arabe dans `values-ar` ;
- utiliser `start/end` ;
- vérifier l’ordre des rangées en RTL ;
- miroir uniquement pour retour/chevron directionnels ;
- pas de miroir pour lecture, pause, audio, volume ou logo ;
- vérifier les nombres, durées et titres mixtes arabe/latin ;
- tester le changement de langue après redémarrage de l’activité.

Pour les sous-titres, préférer automatiquement une piste arabe si l’utilisateur l’a demandé. Garder un sélecteur accessible pour désactiver ou changer de piste.

## Phase 6 — Recherche approximative

Réutiliser la recherche existante si elle est correcte. Sinon :

- normaliser casse, ponctuation, espaces et diacritiques ;
- clé française sans accents ;
- clé arabe sans harakats ni tatweel, avec variantes d’alif et ya normalisées ;
- classer : exact > préfixe > sous-chaîne > tokens > distance floue bornée ;
- debounce et traitement hors thread UI ;
- surligner le terme sans casser le bidi ;
- ne pas conserver les requêtes privées dans les logs.

Ajouter des tests français/arabe avec fautes légères et résultats stables.

## Phase 7 — Connexion et sécurité

Conserver le parcours déjà préparé : serveur + utilisateur + mot de passe, écran supprimé après première connexion valide, actualisation serveur à chaque ouverture.

Vérifier :

- secrets stockés via mécanisme chiffré adapté à la base ;
- HTTPS privilégié ; si HTTP est indispensable au serveur choisi, config réseau limitée au besoin et avertissement clair ;
- URL nettoyée et validée ;
- aucun secret dans exceptions, analytics ou logs ;
- timeouts, annulation, retry borné et état hors ligne ;
- cache non secret utilisable en mode dégradé.

## Phase 8 — Tests télécommande et performance

Tester au minimum :

- lancement à froid et à chaud ;
- refresh serveur réussi, lent, annulé et échoué ;
- chaque niveau du parcours ;
- D-pad dans toutes les directions ;
- `OK`, `BACK` et restauration de focus ;
- listes vides et erreurs ;
- 1, 20, 500 et plusieurs milliers d’éléments ;
- FR, AR/RTL, textes longs et mélange bidi ;
- lecture, choix audio et sous-titres arabes ;
- reprise après mise en arrière-plan ;
- Xiaomi Box ou émulateur Android TV 1080p.

Objectifs : pas de blocage du thread principal, images chargées à la taille utile, pagination/lazy lists, placeholders Tayef, aucune reconstruction globale au déplacement du focus.

## Phase 9 — Validation visuelle

Comparer l’application aux références :

- `references/tayef_home_1920x1080.png` ;
- `references/tayef_categories_1920x1080.png` ;
- `references/tayef_subcategories_1920x1080.png` ;
- `references/tayef_results_1920x1080.png` ;
- `references/tayef_home_rtl_ar_1920x1080.png`.

Ces maquettes définissent l’intention, pas un positionnement pixel-perfect si l’architecture existante fournit déjà un système responsive correct.

## Livrables à produire dans le dépôt

- code et ressources intégrés ;
- `docs/tayef-baseline.md` ;
- `docs/tayef-integration-report.md` avec fichiers modifiés, décisions, dettes restantes et captures ;
- tests unitaires et UI pertinents ;
- aucune ressource SWIVA encore visible ;
- build Debug installable ;
- si la signature Release n’est pas disponible, ne pas inventer de clé.

## Critères de sortie

La mission est terminée seulement si :

- le build Debug réussit ;
- l’application se lance sur cible TV ;
- le package/namespace est cohérent avec `fr.swisaif.tayef` ou l’exception de migration est documentée ;
- logo, launcher et bannière Tayef sont visibles ;
- LIVE / SÉRIES / FILMS fonctionnent ;
- catégories, sous-catégories et résultats récents sont accessibles ;
- FR et AR/RTL sont testés ;
- toute l’interface essentielle fonctionne à la télécommande ;
- le retour restaure le focus ;
- aucun secret n’est exposé ;
- les tests ajoutés passent ;
- les limites restantes sont listées précisément, sans fausse déclaration de réussite.

## Commande unique à exécuter dans Copilot Agent

```text
Lis entièrement COPILOT_TAYEF_INTEGRATION.md et les spécifications du pack Tayef. Inspecte la base préparée par Claude, établis le baseline, conserve ce qui fonctionne, intègre l’identité Tayef et termine le parcours TV jusqu’aux critères de sortie. Compile et teste chaque lot, corrige les erreurs introduites et documente honnêtement tout blocage préexistant.
```
