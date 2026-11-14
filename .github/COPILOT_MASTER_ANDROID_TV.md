# COPILOT MASTER — Reprise et finalisation de l’application Android TV « Tayef »

- **Emplacement** : `.github/COPILOT_MASTER_ANDROID_TV.md` dans le dépôt Android TV préparé par Claude.
- **Mode recommandé** : GitHub Copilot en mode Agent, avec Sonnet 5.5 si ce modèle est disponible dans l’environnement.
- **Agents** : `.github/agents/*.agent.md` (11 rôles, section 7). **Prompts de démarrage** : `.github/prompts/demarrer.prompt.md` (reprise complète) et `.github/prompts/evolution.prompt.md` (évolution du lecteur et de la continuité de session, D13 à D19).
- **Prompt minimal à donner à Copilot** :

```text
Lis .github/COPILOT_MASTER_ANDROID_TV.md puis exécute-le en tant qu’orchestrateur.
```

- **Prompt minimal pour l’évolution lecteur et continuité** (base déjà avancée) :

```text
Lis .github/COPILOT_MASTER_ANDROID_TV.md (D13 à D19, sections 3.13 à 3.19, phase 13), analyse l’existant, présente un plan court puis implémente sans attendre de validation.
```

## Décisions figées du propriétaire (2026-11-13)

Ces décisions sont des exigences explicites. Elles priment sur la conservation de l’existant (1.2).

| # | Décision | Détail |
|---|---|---|
| D1 | Nom de l’app : **Tayef** en français, **طيف** en arabe ; signature « Votre écran, votre univers. » | package `fr.swisaif.tayef` ; marque non vérifiée (2.1, 15) ; remplace les noms Tayf et Veillo |
| D2 | **Pas de menu latéral** | écrans plein cadre à grandes cartes, comme la planche `docs/design/board/tayef-design-board.png` ; `ModalNavigationDrawer` supprimé (3.3) |
| D3 | **LIVE, SÉRIES et FILMS** ont la même navigation : catégorie → sous-catégorie → contenus | accueil à 3 tuiles, fil d’Ariane, niveau sans choix sauté (3.3 à 3.6) |
| D4 | **Sous-titres arabes en premier** | contenus annoncés sous-titrés en arabe en tête de liste ; piste arabe activée au démarrage si elle existe (3.5, 3.8) |
| D5 | **Recherche instantanée et tolérante** | résultats pendant la frappe, sans nom exact (3.7) |
| D6 | **Tous les claviers ont la ligne des chiffres** | clavier TV intégré FR / AR / URL (3.9) |
| D7 | **Lecteur complet** façon Netflix / Apple TV | fonctions : audio et sous-titres, vitesse, format, épisodes, zapping (3.8) ; **présentation minimaliste imposée par D13** |
| D8 | **Inspiration Alpha IPTV et Avatar**, via la planche du propriétaire | composition et identité Tayef de la planche ; rien d’Alpha IPTV ni d’Avatar repris ; images d’illustration de la planche non embarquées (3.10) |
| D9 | **Source de test réelle locale** | hors dépôt, pré-remplissage debug-only (2.2) |
| D10 | **Source de test en `http://`** | HTTP toléré vers l’hôte de la source avec avertissement ; politique de production à valider (6.2, 13) |
| D11 | **Bascule FR / العربية** dans la barre supérieure de chaque écran | langue appliquée sans redémarrage manuel, RTL réel (3.3, 4.3) |
| D12 | **Ressources graphiques Tayef** | pack v2.0.0 (jetons, contrat de navigation, icônes, chaînes) et planche, rangés dans `docs/design/` et intégrés dans `app/src/main/res` ; logo « T » provisoire (3.12) |
| D13 | **Lecteur minimaliste** | sobre et fluide (esprit Apple TV / Netflix, sans copier leur identité) ; contrôles masqués après inactivité et réaffichés à la télécommande ; barre à quatre contrôles (retour, lecture/pause, avance, audio et sous-titres) ; rien d’affiché en permanence sur l’image ; sous-titres arabes prioritaires (3.13) |
| D14 | **Progression, reprise et « regardé »** | progression durable par film et par épisode, clé = source + identifiant stable ; « Reprendre à … » / « Recommencer depuis le début » ; coche et fine barre sur les miniatures ; seuil de fin centralisé et configurable (3.14) |
| D15 | **Sortie confirmée** | Retour remonte d’abord ; à la racine ou via « Quitter » : « Quitter Tayef ? » avec Annuler (focus initial) et Quitter ; Home jamais détourné ; Menu distinct (3.15) |
| D16 | **Continuité de session** | l’app reprend là où elle a été laissée (section, catégories, défilement, focus, sélection, préférences) ; jamais de lecture automatique avec du son ; repli sur le niveau valide le plus proche (3.16) |
| D17 | **Catalogues actualisés à chaque ouverture** | cache affiché d’abord, actualisation en arrière-plan (métadonnées uniquement, jamais les vidéos), sans requêtes concurrentes ; films et séries triés par ajouts récents ; échec réseau non bloquant (3.17) |
| D18 | **Ordre des catégories LIVE** | chaînes tunisiennes, beIN Sports, événements sportifs, puis les autres ; règles centralisées FR / AR / EN ; rien d’inventé ; regroupements locaux marqués « Local » (3.18) |
| D19 | **Absence longue (2 h ou plus)** | après 2 h ou plus hors de l’app, redémarrage complet : retour à l’Accueil et retéléchargement forcé des catalogues (métadonnées) ; progression, favoris et préférences conservés (3.19) |
| D20 | **Introduction de démarrage animée** (2026-11-14) | courte (≈ 2 s), logo Tayef, reflet découpé dans le logo synchronisé avec le son `tayef_startup_v2` (`res/raw`), jouée uniquement pour un nouveau démarrage sans état restaurable ou un rechargement complet explicite, jamais à un retour d’arrière-plan ni à une restauration ; réglage « Son au démarrage » ; animations système respectées (3.20) |
| D21 | **Favoris et historique par menu d’appui long** (2026-11-14) | appui long sur OK = menu contextuel sur les cartes et lignes (« Retirer de l’historique » sur l’historique, « Ajouter aux / Retirer des favoris », « Annuler ») ; appui court inchangé ; retrait de l’historique sans toucher progression, statut « regardé » ni favoris, annulable, réapparition après une nouvelle lecture seulement ; favoris identifiés par source + type + identifiant ; OK du lecteur LIVE inchangé (3.21) |
| D22 | **Navigation par grands groupes, recherche locale indexée, performances** (2026-11-14) | **remplace D3** (catégorie → sous-catégorie → contenus) : Films / Séries = trois raccourcis côte à côte **Séries · Aflem 3arabi / أفلام عربية · Autres catégories** ; Direct = sept groupes (Tunisie / Maghreb, beIN Sports, Sport et événements, Actualités et généralistes, Cinéma et divertissement, Documentaires et jeunesse, Toutes les chaînes) ; un groupe ouvre directement ses contenus, ses subdivisions sont des **filtres** (langue ≠ plateforme, pays, compétition, thème, catégorie), jamais des niveaux ; Recherche et Filtres toujours visibles, périmètre affiché ; recherche plein texte locale (FTS4) ; listes par pages (Paging 3) ; textes jamais noirs sur fond sombre ; ordre LIVE D18 conservé à l'intérieur de « Tunisie / Maghreb » (ADR-19-01 à 19-08) |

## Sommaire

0. [Mandat de l’agent principal](#0-mandat-de-lagent-principal)
1. [Règles de vérité et de conservation](#1-règles-de-vérité-et-de-conservation)
2. [Namespace, identité et secrets](#2-namespace-identité-et-secrets)
3. [Produit à terminer](#3-produit-à-terminer)
4. [Exigences Android TV](#4-exigences-android-tv)
5. [Architecture et stack](#5-architecture-et-stack)
6. [Sécurité et confidentialité](#6-sécurité-et-confidentialité)
7. [Agents à créer ou réutiliser](#7-agents-à-créer-ou-réutiliser)
8. [Workflow d’exécution obligatoire](#8-workflow-dexécution-obligatoire)
9. [Stratégie de tests](#9-stratégie-de-tests)
10. [Performance et qualité TV](#10-performance-et-qualité-tv)
11. [Exigences légales et Store](#11-exigences-légales-et-store)
12. [Fichiers de pilotage à maintenir](#12-fichiers-de-pilotage-à-maintenir)
13. [Conditions d’arrêt et questions humaines](#13-conditions-darrêt-et-questions-humaines)
14. [Critères de sortie technique](#14-critères-de-sortie-technique)
15. [Critères de sortie commerciale](#15-critères-de-sortie-commerciale)
16. [Rapport final attendu de Copilot](#16-rapport-final-attendu-de-copilot)
17. [Instruction de démarrage immédiat](#17-instruction-de-démarrage-immédiat)

---

## 0. Mandat de l’agent principal

Tu es l’orchestrateur technique chargé de reprendre une base Android TV déjà préparée par Claude, de l’analyser, de conserver tout ce qui est correct, puis de terminer le développement de l’application.

Tu ne pars pas d’un projet vide. Tu dois appliquer un principe strict :

> **Inspecter → comprendre → mesurer → réutiliser → corriger → compléter → vérifier.**

Ne régénère pas mécaniquement l’architecture, les fichiers Gradle, les modèles, les écrans, les ressources, les tests ou la documentation déjà présents. Ne remplace un élément existant que si tu peux démontrer qu’il est incorrect, dangereux, incompatible, inutilisable ou qu’il empêche un critère fonctionnel explicite.

Travaille directement dans le dépôt. Produis de vrais fichiers compilables et des tests exécutables, pas seulement des propositions ou des extraits de code. Avance de manière autonome tant qu’aucune décision réellement bloquante n’exige une information humaine.

### Priorités

1. Ne pas casser la base préparée par Claude.
2. Obtenir un build reproductible et des tests fiables.
3. Livrer une excellente expérience Android TV à la télécommande : accueil en tuiles, sous-catégories, recherche instantanée, clavier avec chiffres, lecteur minimaliste, reprise de lecture et continuité de session.
4. Protéger les identifiants de la source configurée par l’utilisateur.
5. Livrer l’interface complète en français et en arabe RTL.
6. Terminer Direct, Films, Séries, Recherche et Lecture.
7. Conserver une séparation juridique nette entre le lecteur et les contenus.
8. Documenter honnêtement ce qui est terminé, vérifié, partiel ou bloqué.

---

## 1. Règles de vérité et de conservation

### 1.1 Ne pas supposer l’état du dépôt

Avant toute modification :

- lire ce fichier en entier ;
- lire les fichiers d’instructions existants : `README*`, `AGENTS.md`, `CLAUDE.md`, `AI_TASK.md`, `.github/copilot-instructions.md`, prompts, ADR et documentation ;
- examiner `git status`, l’historique récent et les différences non validées si Git est disponible ;
- inventorier les modules, sources, ressources, tests, scripts et documents ;
- identifier précisément ce que Claude a déjà préparé ;
- exécuter le build et les tests existants avant d’attribuer une erreur à la nouvelle intervention.

Ne prétends jamais qu’une fonction existe parce qu’un fichier, un TODO ou une interface existe. Vérifie son chemin d’exécution réel.

### 1.2 Hiérarchie des décisions

En cas de divergence, appliquer cet ordre :

1. sécurité, droit applicable et absence de contenu/source intégrés ;
2. exigences explicites de ce fichier ;
3. comportement réellement fonctionnel et testé de la base existante ;
4. décisions d’architecture documentées dans le dépôt ;
5. conventions déjà cohérentes du projet ;
6. préférences d’implémentation de l’agent.

Ne détruis pas une solution existante et fonctionnelle uniquement pour appliquer ton style préféré.

Exception : les décisions D1 à D19 sont des exigences explicites du propriétaire. Elles peuvent remplacer une partie fonctionnelle de l’existant (par exemple le menu latéral actuel de `HomeScreen.kt`), après inventaire et sans casser le reste.

### 1.3 Classification obligatoire de l’existant

Créer au début un tableau dans `IMPLEMENTATION_STATUS.md` :

| Zone | État observé | Décision | Justification | Preuve |
|---|---|---|---|---|
| Build/Gradle | absent / partiel / fonctionnel / cassé | conserver / corriger / compléter / remplacer | raison courte | commande, fichier ou test |

Couvrir au minimum :

- configuration Gradle et versions ;
- namespace/application ID ;
- architecture et injection de dépendances ;
- onboarding et stockage des credentials ;
- client réseau et parsing ;
- Room/cache/synchronisation ;
- navigation TV et focus ;
- Direct ;
- Films ;
- Séries ;
- Recherche ;
- Media3/player ;
- français/arabe/RTL ;
- tests ;
- sécurité ;
- documents légaux et préparation de publication.

### 1.4 Modifications non destructives

- Préserver les changements locaux de l’utilisateur.
- Ne jamais utiliser une commande destructive de type réinitialisation forcée sans instruction explicite.
- Faire des modifications petites, cohérentes et compilables.
- Après chaque tranche verticale importante, relancer les validations pertinentes.
- Si une migration est nécessaire, conserver les données ou documenter clairement l’impact.
- Si une API existante doit changer, mettre à jour tous ses consommateurs et tests dans la même tranche.

---

## 2. Namespace, identité et secrets

### 2.1 Identité et namespace

Le namespace et l’application ID suivent :

```text
fr.swisaif.<nom_app>
```

Identité arrêtée par le propriétaire le 2026-11-13 :

| Élément | Valeur |
|---|---|
| Nom de la marque et de l’application | **Tayef** en français, **طيف** en arabe |
| `app_name` | `Tayef` dans `values/strings.xml`, `طيف` dans `values-ar/strings.xml` |
| Package, `namespace` et `applicationId` | `fr.swisaif.tayef` |
| Signature (FR) | « Votre écran, votre univers. » (planche du propriétaire) |
| Signature (AR) | proposition à valider : « شاشتك، عالمك. » |

Règles :

- le nom s’affiche `Tayef` quand l’app est en français et `طيف` quand elle est en arabe (Accueil, « Ajouter une source », À propos, fiche Store localisée) ; logo, icône et bannière : 3.12 (logo « T » provisoire) ;
- la signature s’affiche sous le logo de l’Accueil et de l’écran « Ajouter une source » ; elle ne promet aucun contenu (11.1) ;
- le dernier segment du package reste en minuscules ASCII, sans espace ni tiret ;
- ne pas inventer de nom de repli : si la vérification de marque échoue, demander au propriétaire ;
- identité **non validée juridiquement** : disponibilité Google Play, marque (INPI, EUIPO), domaine et comptes à vérifier ; la recherche web du 2026-11-13 n’a trouvé aucune app IPTV ou de streaming nommée Tayef, Tayf ou طيف, mais une app sans rapport existe sous le même nom (« Tayf - طيف للتبرعات العينية », dons, package `qa.tayf.www`) : examiner le risque de confusion ; ce n’est pas une recherche de marque ; la release commerciale reste bloquée (section 15) ;
- le package actuel `com.iptvplayer.tv` est remplacé par `fr.swisaif.tayef` en phase 3, après l’inventaire, avec l’outil de renommage de l’IDE : mettre à jour `namespace`, `applicationId`, manifest, imports, règles R8 et tests, puis vérifier le build ; si un `applicationIdSuffix` de debug est adopté (`.debug`), le script de la source de test (2.2) doit l’utiliser ;
- aucune version n’a été publiée : pas de migration de données, désinstaller l’ancienne app de la box ;
- ne pas réutiliser un package professionnel ou tiers tel que `fr.laposte.smarteo.myapplication`.

Les noms **Nuvora, Nayora, Lumeya et Zayro** sont exclus : ne pas les proposer, les générer ou les utiliser dans les ressources, exemples, domaines ou packages. Les noms abandonnés **SWIVA** (exemple visuel et pack de ressources), **Veillo** et **Tayf** ne doivent apparaître ni dans le code, ni dans les ressources, ni dans les textes de l’app ni dans l’APK release.

### 2.2 Identifiants réels et source de test

Ne jamais demander, écrire, copier, générer, journaliser ou committer de vrais identifiants, à l’exception unique de la source de test locale décrite plus bas.

Interdictions dans le dépôt, les prompts, les agents, la documentation et les logs :

- aucune URL de serveur réelle ;
- aucun username réel ;
- aucun password réel ;
- aucun token réel ;
- aucun abonnement, playlist ou fournisseur préconfiguré ;
- aucun secret dans `BuildConfig`, Gradle, XML, Kotlin, tests, captures, documentation, `.env` versionné ou historique Git.

Pour les tests automatisés, utiliser exclusivement des données fictives manifestement non fonctionnelles, par exemple :

```text
https://example.invalid
fixture_user
fixture_password_not_real
```

#### Source de test locale du propriétaire (D9)

Le propriétaire utilise une source réelle pour ses essais sur appareil. Elle reste **hors du dépôt** :

- les valeurs sont dans le fichier `%USERPROFILE%\.iptv-dev\dev-source.json` du PC du propriétaire ; aucun agent ne l’ouvre, ne l’affiche, ne le copie ni ne le cite ;
- format : `{"name": "…", "server": "…", "username": "…", "password": "…"}` ; le dépôt ne contient que `dev-source.example.json` avec des valeurs fictives (`example.invalid`) ;
- `scripts/push-dev-source.ps1` (sans aucun secret) envoie ce fichier vers l’appareil de debug avec `adb` et `run-as`, dans le stockage privé de l’app ;
- le code de lecture vit uniquement dans le source set `app/src/debug/` (variante `release` : implémentation vide) : il est absent du build release ;
- il **pré-remplit** le formulaire « Ajouter une source » avec des champs modifiables ; aucune connexion ni sauvegarde automatique ; aucun log ; aucune écriture dans le catalogue ni dans le cache ;
- `.gitignore` exclut déjà `dev-source*.json` (sauf `dev-source.example.json`) et `.iptv-dev/` ;
- la validation réelle contre cette source est faite par le propriétaire sur son appareil, jamais par un agent ni par un test automatisé.

Ne jamais contourner TLS, la vérification d’hôte, les DRM, le géoblocage ou un contrôle d’accès.

---

## 3. Produit à terminer

### 3.1 Positionnement

Construire un lecteur multimédia indépendant Android TV. L’application ne fournit, n’héberge, ne vend ni ne recommande de chaînes, films, séries, playlists ou abonnements. L’utilisateur ajoute une source compatible qu’il est autorisé à utiliser.

L’expérience cible est d’abord :

- Android TV ;
- Xiaomi Box ;
- téléviseur 50 pouces ;
- navigation complète à la télécommande ;
- interface française et arabe ;
- forte priorité aux sous-titres arabes disponibles ;
- fluidité sur matériel TV réel.

La version smartphone est une étape ultérieure. Ne compromets pas l’UX TV pour anticiper le tactile. Mutualise seulement le domaine et les données lorsque cela est naturel.

### 3.2 Parcours essentiel

#### Premier lancement

Afficher « Ajouter une source » avec :

- nom local de la source ;
- adresse du serveur ;
- utilisateur ;
- mot de passe masqué ;
- bouton de connexion ;
- message précisant que l’application ne fournit aucun contenu ou abonnement.

Règles :

- tous les champs utilisent le clavier TV intégré avec ligne de chiffres (3.9) ;
- adresse en `http://` : afficher « Connexion non chiffrée » et demander une confirmation explicite avant de continuer (6.2) ;
- en build debug seulement, les champs peuvent être pré-remplis depuis la source de test locale (2.2) ; l’utilisateur valide lui-même la connexion.

Valider le serveur avant la sauvegarde. En cas d’échec, afficher une erreur utile sans révéler de secret et ne pas écraser une éventuelle source valide existante.

#### Après première connexion réussie

- chiffrer et enregistrer localement les credentials ;
- enregistrer seulement les métadonnées nécessaires ;
- ouvrir l’Accueil ;
- ne plus présenter l’onboarding à chaque démarrage ;
- permettre la modification ou suppression de la source dans Réglages.

#### À chaque ouverture ultérieure

- charger immédiatement le dernier cache valide ;
- afficher un état utile sans bloquer l’utilisateur ;
- valider la source ;
- actualiser les catalogues Live, Films et Séries selon 3.17 (cache d’abord, actualisation en arrière-plan, anti-rebond) ;
- restaurer le contexte précédent (3.16) ou, après une absence de 2 h ou plus, repartir de l’Accueil avec une actualisation forcée (3.19) ;
- conserver le cache si le réseau échoue ;
- afficher la date/état de dernière actualisation ;
- proposer Réessayer et Modifier la source.

Dédupliquer les refreshs concurrents. Ne pas lancer une boucle de retry infinie.

### 3.3 Navigation et structure des écrans (D2, D3, D11)

**Pas de menu latéral.** Le `ModalNavigationDrawer` actuel de `HomeScreen.kt` et les listes de catégories latérales (`CategoryList`) sont remplacés par des écrans plein cadre à grandes cartes.

Référence visuelle : `docs/design/board/tayef-design-board.png` (planche du propriétaire, inspirée d’Avatar et d’Alpha IPTV). Suivre sa composition et son identité ; ne pas embarquer ses images d’illustration (3.10). Le contrat D-pad du pack (`docs/design/tayef-pack-v2.0.0/spec/navigation_contract.yaml`) complète cette section (3.12).

Même parcours pour LIVE, SÉRIES et FILMS :

```text
Accueil (3 tuiles) → Catégories → Sous-catégories → Résultats → Fiche ou lecture
```

| Écran de l’exemple | Contenu | Détails |
|---|---|---|
| 01 Accueil | logo Tayef, signature en titre « Votre écran, votre univers. », trois grandes tuiles **LIVE · SÉRIES · FILMS** avec sous-titre, pied de page « Lecteur indépendant · Aucun contenu fourni » | tuile focalisée : contour turquoise lumineux et léger agrandissement |
| 02 Catégories | fil d’Ariane, titre « Vos catégories », sous-titre « Selon votre source et vos regroupements », grille de cartes sur 3 colonnes | carte = visuel + icône dossier + nom (ex. Films arabes, Films français, International, Collections, Documentaires, Animation) |
| 03 Sous-catégories | flèche retour et fil d’Ariane `Films › Films arabes`, titre « Sous-catégories », grille de cartes | ex. Nouveautés en premier, puis les sous-catégories de la source |
| 04 Résultats | fil d’Ariane `Films › Films arabes › Nouveautés`, titre = sous-catégorie, pastille « Ajouts récents ↓ », grille d’affiches 2:3 sur 4 colonnes | titre + date relative (« Aujourd’hui », « Hier », « Il y a 2 jours ») ; badge `ST AR` ; carte focalisée agrandie |

#### Barre supérieure

Présente sur tous les écrans sauf la lecture et la fiche immersive :

```text
[logo | fil d’Ariane]                          [Rechercher]  [Réglages]  [FR | العربية]
```

- à gauche : logo sur l’Accueil, puis fil d’Ariane (`Accueil › Films › Films arabes`, réduit à `Films › Films arabes › Nouveautés` s’il est trop long) ; informatif, non focalisable ;
- à droite, focalisables : **Rechercher** (3.7), **Réglages** (3.11) et la bascule **FR | العربية** (D11), qui applique la langue immédiatement et la mémorise ;
- ▲ depuis la première rangée d’une grille atteint la barre, ▼ en revient ;
- en arabe, toute la disposition est en miroir (RTL réel) ;
- ni menu latéral ni horloge permanente : l’état de la source (hors ligne, actualisation, échec) s’affiche dans un bandeau discret avec Réessayer et Modifier la source (3.2).

#### Accueil

- en haut à gauche : logo Tayef (« T » + nom `Tayef` en français, `طيف` en arabe) ; la signature « Votre écran, votre univers. » sert de titre d’Accueil ;
- sous-titres des tuiles : « Vos chaînes en direct », « Vos séries préférées », « Votre cinéma » (chaînes `tile_*_subtitle`) ; compteurs réels de la source possibles (ex. « 1 234 chaînes ») ; jamais de promesse de contenu (11.1) ; pied de page « Lecteur indépendant · Aucun contenu fourni » ;
- trois tuiles dans l’ordre de l’exemple : LIVE, SÉRIES, FILMS (en arabe : مباشر، مسلسلات، أفلام ; ordre en miroir) ; compteur réel sur chaque tuile, ou rien tant que la source n’est pas chargée ;
- focus initial : dernière section utilisée, sinon LIVE.

#### Catégories et sous-catégories (cartes)

- grille de **3 colonnes**, cartes larges (≈ 16:10), nom lisible à 3 m, icône à côté du nom ;
- focus : contour turquoise de 3 dp, halo et élévation, échelle de 1,06, jamais la couleur seule ; transitions de 140 à 180 ms (jamais plus de 220 ms), sans animer toute la grille ;
- visuel d’une carte : image fournie par **la source** pour les premiers contenus de la catégorie (image assombrie ou mosaïque), calculée depuis le cache local sans appel réseau par carte ; repli : dégradé + icône ; interdit : images de stock ou affiches d’œuvres embarquées dans l’app ;
- icône : dossier (`ic_tayef_category`) par défaut comme sur la planche ; icônes spécifiques par mots-clés (collections, documentaires…) en option ;
- cartes virtuelles en tête, affichées seulement si elles ne sont pas vides : **Reprendre**, **Favoris**, **Sous-titrés arabe** (3.5), **Nouveautés** ; ce sont des regroupements **locaux**, repérés « Local » (3.18) ;
- les catégories et leurs compteurs viennent du cache local (5.3) ; avec des centaines de catégories : liste paresseuse et filtre par saisie avec le clavier TV (3.9).

**Hiérarchie dérivée sans invention.** Les sources Xtream fournissent le plus souvent des catégories plates :

1. utiliser `parent_id` si la source le renseigne ;
2. sinon regrouper par préfixe du nom de catégorie (`AR | Action`, `FR - Comédie`, `ARABIC: Drame` ; séparateurs `|`, `-`, `:`, `/`, `>`) ;
3. sinon liste plate : le modèle contient un nœud synthétique **« Tout »** (contrat du pack) et, comme ce niveau n’offre qu’un seul choix, l’interface l’enchaîne sans écran intermédiaire.

Ne jamais créer une sous-catégorie absente de la source (« Classiques », « Thriller »…) ni classer un contenu par un genre supposé. Regroupements virtuels autorisés : Nouveautés (tri par date d’ajout), Tous, Favoris, Reprendre, Sous-titrés arabe. Tout regroupement construit localement (préfixes dérivés, nœud « Tout », cartes virtuelles) porte le repère discret **« Local »** (`local_group_badge`) ; les catégories fournies par le serveur n’en portent pas et gardent leur nom exact (3.18). Un niveau qui n’offre qu’un seul choix est enchaîné automatiquement ; le fil d’Ariane reste exact et Retour remonte au niveau réellement affiché.

#### Résultats

- titre = nom de la sous-catégorie, sous-titre facultatif (« 32 résultats », « Du plus récent au plus ancien ») ;
- pastille de tri **« Ajouts récents ↓ »** focalisable (chaîne `sort_pill` : « Tri : … ») : OK ouvre les tris disponibles (Ajouts récents, Nom A → Z, Note, Année) ; seuls les tris dont la donnée existe sont proposés ; le tri choisi est mémorisé par section ; la touche Menu ouvre aussi tri et filtres sans déplacer la sélection ;
- **tri par défaut** (comparateur unique, testé ; sources de date : 3.17) : timestamp d’ajout décroissant (secondes ou millisecondes Unix acceptées, jamais de tri lexicographique d’un timestamp brut) ; valeurs nulles ou invalides en dernier ; ordre de la source à égalité ; titre normalisé en dernier départage ; jamais la date de synchronisation à la place d’une date absente ; ordre stable entre deux refreshs ;
- affiches 2:3 sur 4 colonnes, titre et date relative issue de la date d’ajout (« Aujourd’hui », « Hier », « Il y a 2 jours ») ; année et note seulement si la source les fournit ; indicateur de visionnage discret (coche ou fine barre) sur les films et les épisodes (3.14) ;
- badge `ST AR` (sous-titres arabes annoncés par la source) selon 3.5 ; rien d’inventé ;
- LIVE : les résultats sont des lignes ou cartes de chaînes (numéro, logo, nom, programme en cours si l’EPG existe), voir 3.4 ;
- OK ouvre la fiche (FILMS, SÉRIES) ou lance la chaîne (LIVE).

#### Retour, profondeur, états

- Retour remonte d’un niveau ; sur l’Accueil (racine), Retour ouvre la fenêtre « Quitter Tayef ? » (3.15) ; la touche Home n’est jamais interceptée ;
- chaque écran restaure son focus et sa position au retour (4.1) et après un retour d’arrière-plan (3.16) ;
- viser le moins d’appuis possible : niveau sans choix enchaîné automatiquement, « Reprendre » et la recherche accessibles en 1 à 2 appuis ;
- chaque écran gère contenu, chargement, vide, erreur et hors ligne ; aucun bouton factice.

### 3.4 Direct

- catégories ;
- chaînes ;
- logo avec fallback ;
- programme/EPG uniquement si fourni par la source ;
- lecture rapide ;
- chaîne précédente/suivante ;
- erreurs de lecture ;
- favoris ou récents si déjà prévus par l’architecture ;
- aucun enregistrement/téléchargement non demandé.

Spécificités LIVE (même navigation que 3.3) :

- libellé d’interface **LIVE** (FR) et **مباشر** (AR) ; « Direct » désigne ici la fonction ;
- catégories → sous-catégories (hiérarchie dérivée, 3.3) → chaînes ; cartes virtuelles Reprendre, Favoris et Récents en tête si non vides, repérées « Local » (3.18) ;
- catégories classées par les règles centralisées de 3.18 : chaînes tunisiennes, beIN Sports, événements sportifs, puis les autres catégories du serveur ;
- aucune progression ni coche en LIVE (3.14) ;
- niveau Résultats en liste verticale de grandes lignes : numéro, logo avec repli, nom, programme en cours avec barre de progression, programme suivant si l’EPG est fourni ; panneau de détail du programme à côté de la liste ;
- aucun aperçu vidéo simultané (un seul player actif, section 10) ;
- touches 0–9 : saut à un numéro de chaîne depuis la liste (zapping numérique dans le lecteur : 3.8) ;
- OK lance la chaîne en plein écran ; appui long sur OK = menu contextuel (favori, Annuler : 3.21) ;
- chaîne sans logo ou sans EPG : repli propre, aucune donnée inventée.

### 3.5 Films

- catégories et grille ;
- affiche avec fallback ;
- fiche et métadonnées réellement disponibles ;
- lecture ;
- reprise de lecture et statut « regardé » (3.14) ;
- favoris ;
- aucun texte ou score inventé.

Navigation et affichage :

- niveaux Catégories → Sous-catégories → Résultats (3.3) ; affiches avec titre, date d’ajout relative, badge `ST AR` et indicateur de visionnage (3.14) ;
- fiche : visuel, synopsis, casting, durée, note, année (uniquement les données reçues) ; boutons Lire (contenu jamais commencé) ou « Reprendre à … » et « Recommencer depuis le début » (contenu commencé, 3.14), et Favori.

**Sous-titres arabes en premier (D4)** :

- détection par heuristique sur les **métadonnées de la source** (nom de catégorie et titre, après normalisation) : `مترجم`, `ترجمة عربية`, `sub ar`, `ar sub`, `arab sub`, `arabic sub`, `vostar`, `st ar`… ; liste unique, centralisée et testée (`ArabicSubtitleHints`), jamais dispersée dans l’UI ;
- carte virtuelle **« Sous-titrés arabe »** en tête des catégories et badge `ST AR` = « annoncé par la source » ;
- réglage « Prioriser les contenus sous-titrés en arabe » (activé par défaut) : les résultats sont alors partitionnés de façon stable, contenus `AR` d’abord puis les autres, chaque groupe suivant le tri choisi ; la ligne d’explication de l’écran Résultats l’indique ;
- à la lecture, la piste arabe réellement présente est activée automatiquement (3.8) ;
- interdit : affirmer qu’un contenu a des sous-titres arabes sans piste confirmée par le lecteur (le badge dit « annoncé ») ; générer ou télécharger des sous-titres tiers.

### 3.6 Séries

- catégories ;
- fiche ;
- saisons et épisodes ;
- données partielles tolérées ;
- lecture et reprise ;
- épisode suivant explicite ;
- favoris ;
- comportement correct si saison/numéro manque.

Navigation et affichage :

- même navigation, mêmes cartes et mêmes badges que les films (3.3, 3.5), priorité « sous-titrés arabe » incluse ;
- si la source fournit un genre fiable par série, il peut servir de sous-catégorie ; sinon appliquer la dérivation de 3.3 ;
- fiche : saisons en onglets, liste d’épisodes (numéro, titre, durée, indicateur de visionnage propre à chaque épisode), bouton « Reprendre S2 É5 » ; le statut global de la série est distinct de la progression de ses épisodes (3.14).

### 3.7 Recherche instantanée et approximative FR/AR (D5)

La recherche unifiée doit couvrir LIVE, Films et Séries. Elle doit fonctionner lorsque le nom n’est pas exact, et les résultats s’affichent pendant la frappe.

Pipeline recommandé, à adapter à l’existant :

- conserver le nom d’affichage original ;
- calculer un nom normalisé indexable ;
- normaliser casse, Unicode, espaces et ponctuation ;
- gérer accents français ;
- gérer harakat, tatweel et variantes arabes pertinentes ;
- classer : exact normalisé, préfixe, tokens, sous-chaîne, puis distance d’édition bornée ;
- limiter le fuzzy à un ensemble candidat pour protéger les performances ;
- utiliser un debounce court ;
- ne pas envoyer les recherches à un tiers.

Tester des exemples français, arabes, mixtes et légèrement fautifs.

Comportement :

- accessible depuis le bouton **Rechercher** de la barre supérieure de chaque écran ;
- clavier TV intégré (3.9) à gauche, résultats à droite ; en RTL la disposition est en miroir mais le clavier garde sa géométrie ;
- les résultats s’affichent **dès le premier caractère** et se mettent à jour à chaque touche (debounce de 150 à 250 ms, requête précédente annulée), sans valider ni connaître le nom exact ;
- segments Tout / LIVE / Films / Séries avec compteurs ; groupes limités avec « Voir tout » ;
- tolérance aux fautes, accents, harakat, tatweel et ordre des mots (exemple : `matrx` retrouve *Matrix* ; une saisie arabe sans harakat retrouve le titre vocalisé) ;
- départage : score, puis priorité « sous-titrés arabe » (3.5), puis nom ;
- OK ouvre la fiche ou lance la chaîne ; Retour efface d’abord le texte, puis quitte la recherche ;
- état vide utile (« Aucun résultat pour … ») ; historique local des dernières recherches, effaçable, si implémenté.

```text
┌────────────────────────────────────────────────────────────────────┐
│ Accueil › Recherche                    [Rechercher] [Réglages] [FR|AR] │
│ ┌──────────────────────────┐  [ Tout ] [ LIVE ] [ Films ] [ Séries ] │
│ │ mat▌                     │  Films (12)                            │
│ │ 1 2 3 4 5 6 7 8 9 0      │  [carte] [carte] [carte] [carte] …     │
│ │ a z e r t y u i o p      │  Séries (4)                            │
│ │ q s d f g h j k l m      │  [carte] [carte] [carte] …             │
│ │ ⇧ w x c v b n ⌫          │  LIVE (7)                              │
│ │ FR/AR  123  espace   OK  │  [chaîne] [chaîne] [chaîne] …          │
│ └──────────────────────────┘                                        │
└────────────────────────────────────────────────────────────────────┘
```

### 3.8 Lecture et sous-titres

Utiliser Media3/ExoPlayer ou conserver l’intégration Media3 existante si elle est saine.

Fonctions minimales :

- lecture/pause ;
- buffering visible ;
- retry ;
- seek pour VOD ;
- reprise et progression (3.14) ;
- piste audio ;
- piste de sous-titres ;
- désactivation des sous-titres ;
- erreurs compréhensibles ;
- cycle de vie correct ;
- libération des ressources ;
- commandes télécommande.

Politique arabe :

- lire les pistes réellement annoncées par Media3 ;
- détecter notamment `ar`, `ara` et les libellés arabes ;
- préférer une piste arabe lorsqu’elle existe ;
- respecter ensuite le choix persistant de l’utilisateur ;
- offrir un choix manuel ;
- ne jamais annoncer ou fabriquer un sous-titre absent.

Au démarrage d’une lecture, si une piste de sous-titres arabe existe, elle est activée (D4), sauf choix explicite mémorisé par l’utilisateur (par exemple « désactivés »). Sinon aucun sous-titre n’est affiché et le panneau Audio et sous-titres reste accessible.

#### Options de lecture (D7) et présentation minimaliste (D13)

Le lecteur actuel est minimal (bandeau, sauts, zapping, recadrage `FIT` seul, aucune sélection de pistes) : l’enrichir sans casser ce qui fonctionne. **D13 impose une présentation sobre (3.13)** : la barre ne porte que quatre contrôles et n’apparaît qu’à la demande ; les autres options du tableau ci-dessous vivent dans le panneau « Audio et sous-titres › Autres réglages ». Niveau **E** = essentiel pour la beta. Niveau **A** = avancé, à livrer seulement si Media3 le permet proprement ; sinon masquer l’entrée et le documenter, ne jamais la simuler.

```text
┌────────────────────────────────────────────────────────────────────┐
│ Titre · S2 É5                                                       │
│                                                                    │
│                        (vidéo plein écran)                         │
│                                                                    │
│ 00:34:12 ━━━━━━━●──────────────────────────────── −01:17:48         │
│          [−10 s]   [▶/❚❚]   [+30 s]   [Audio et sous-titres]       │
└────────────────────────────────────────────────────────────────────┘
```

- la barre (« bandeau » dans les tableaux ci-dessous) n’apparaît qu’à la demande et se masque après inactivité ; focus initial sur lecture/pause (règles : 3.13) ;
- les panneaux (audio et sous-titres, puis autres réglages : vitesse, format, style, épisodes, qualité) s’ouvrent au-dessus de la vidéo, se parcourent entièrement au D-pad et se ferment avec Retour ;
- buffering visible, titre et position toujours cohérents.

| Option | LIVE | Film / épisode | Niveau |
|---|---|---|---|
| Lecture / pause | oui | oui | E |
| Saut arrière / avant (défaut −10 s / +30 s, réglable) ; appui long = pas progressif | — | oui | E |
| Barre de progression, temps écoulé et restant, déplacement au D-pad (vignettes seulement si la source en fournit) | — | oui | E |
| Reprise : « Reprendre à … » ou « Recommencer depuis le début », proposée avant la lecture d’un contenu commencé (3.14) | — | oui | E |
| Épisode suivant / précédent ; carte « Épisode suivant » avec compte à rebours annulable ; lecture automatique réglable | — | séries | E |
| Panneau Épisodes (saison courante + sélecteur de saison) | — | séries | E |
| Panneau Audio et sous-titres à deux colonnes : pistes réelles, libellés localisés (« Arabe · AAC 5.1 »), « Désactivés », arabe en tête | oui | oui | E |
| Style des sous-titres : taille, couleur, fond, contour, position verticale, aperçu ; mémorisé | oui | oui | E |
| Décalage des sous-titres (± 100 ms) | — | oui | A |
| Vitesse 0,5× / 0,75× / 1× / 1,25× / 1,5× / 2× | — | oui | E |
| Format d’image : Auto, Remplir, Zoom, 16:9, 4:3 | oui | oui | E |
| Qualité vidéo : Auto + variantes HLS (seulement si plusieurs variantes existent) | oui | oui | A |
| Informations techniques : résolution, codec, débit, images perdues, tampon | oui | oui | A |
| Minuteur de sommeil (15, 30, 60, 90 min, fin de l’épisode) | oui | oui | A |
| Favori (étoile) | oui | oui | E |
| Fiche d’infos : synopsis, casting, durée, note (données reçues uniquement) ; en LIVE, programme en cours et suivant si l’EPG existe | oui | oui | E |
| Liste rapide des chaînes, saisie d’un numéro (0–9), retour à la dernière chaîne | oui | — | E |
| Erreurs : message clair + Réessayer + « Essayer l’autre format » (HLS ↔ MPEG-TS) ; causes distinctes (réseau, authentification, flux indisponible, format) | oui | oui | E |
| Écran maintenu allumé, focus audio géré, un seul player actif | oui | oui | E |
| Correspondance de fréquence d’images (réglage, désactivée par défaut) | oui | oui | A |
| Décodage matériel par défaut, repli logiciel en cas d’échec | oui | oui | A |

Emplacement des options : la barre ne porte que retour (saut arrière), lecture/pause, avance (saut avant) et audio et sous-titres ; tout le reste (vitesse, format, style des sous-titres, épisodes, favori, informations, minuteur) est dans le panneau « Audio et sous-titres › Autres réglages » (3.13).

Indisponible ou hors périmètre (ne pas afficher, ne pas simuler) : passer l’intro ou le résumé, chapitres, vignettes de survol sans données de la source, téléchargement, enregistrement, Picture-in-Picture, Cast, recherche vocale.

| Touche | LIVE | Film / épisode |
|---|---|---|
| ▲ ▼ ou CH+ CH− | chaîne suivante / précédente (bandeau masqué) | affiche le bandeau |
| ◀ | liste rapide des chaînes | saut arrière |
| ▶ | affiche le bandeau | saut avant |
| OK | ouvre la liste rapide des chaînes (le bandeau s'affiche avec ▶) | lecture / pause |
| 0–9 | numéro de chaîne (validation après environ 2 s ou OK) | — |
| Menu / Options (si la télécommande en possède une ; jamais indispensable) | panneau « Audio et sous-titres » | panneau « Audio et sous-titres » |
| Lecture/pause, avance et retour rapides | — | actions correspondantes |
| Retour | ferme le panneau, puis masque la barre, puis quitte le lecteur | idem, avec sauvegarde de la position (3.14) |

### 3.9 Claviers TV (D6)

Tous les champs de texte de l’app (source, recherche, filtre de catégories, réglages) utilisent un **clavier TV intégré** (composable `TvKeyboard`). Le clavier système n’est pas utilisé sur ces champs : celui de nombreux boîtiers n’a pas de ligne de chiffres et son comportement varie d’un appareil à l’autre.

**Règle absolue : la ligne `1 2 3 4 5 6 7 8 9 0` est présente en haut de TOUTES les dispositions**, pour tous les types de champ, y compris les champs numériques.

| Disposition | Usage | Contenu |
|---|---|---|
| FR (AZERTY) | recherche, noms | chiffres ; `a z e r t y u i o p` ; `q s d f g h j k l m` ; `⇧ w x c v b n ⌫` ; appui long : accents (é è ê ë à â ç î ï ô ù û ü œ) |
| AR | recherche arabe | chiffres ; `ض ص ث ق ف غ ع ه خ ح ج` ; `ش س ي ب ل ا ت ن م ك` ; `ئ ء ؤ ر لا ى ة و ز ظ` ; appui long : hamza (أ إ آ) ; chiffres occidentaux par défaut, chiffres arabes-indiens en option |
| URL et identifiants | serveur, utilisateur, mot de passe | chiffres ; lettres minuscules, sans majuscule automatique ni correction ; `: / . - _ @ ?` visibles sur la couche principale ; raccourcis `http://`, `https://`, `www.`, `.com` ; afficher/masquer le mot de passe |
| Symboles (`123`) | ponctuation | chiffres ; `@ # $ % & * ( ) _ -` ; `+ = / \ : ; " ' ! ?` |

Rangée du bas commune : bascule FR/AR, bascule `123`/`ABC`, espace, effacer (appui long : tout effacer), validation (Rechercher, Se connecter…).

Règles :

- navigation D-pad prévisible, sans piège de focus ; ▲ depuis la ligne des chiffres rejoint le champ ; Retour ferme le clavier sans effacer le texte ;
- les touches 0–9 de la télécommande saisissent directement les chiffres ; un clavier USB ou Bluetooth fonctionne aussi ;
- OK saisit ; appui long = variantes ; répétition au maintien sur l’effacement ;
- la géométrie du clavier reste LTR même en RTL ; le champ suit la direction du texte (bidi) ;
- mot de passe masqué par défaut, sans suggestions, sans remplissage automatique, sans presse-papiers ;
- pas de saisie vocale (microphone refusé par défaut, 6.3) ;
- touches d’au moins 56 dp, libellés lisibles à 3 m et libellés d’accessibilité FR/AR ;
- un seul composant, réutilisé par l’onboarding, la recherche, les filtres et les réglages ; état du texte dans le ViewModel.

### 3.10 Références UX et identité visuelle (D8)

Référence : `docs/design/board/tayef-design-board.png` (planche du propriétaire : 4 écrans et système visuel), complétée par les usages observés dans Alpha IPTV, Avatar IPTV, Netflix et Apple TV. Les valeurs chiffrées viennent du pack (`docs/design/tayef-pack-v2.0.0/spec/design_tokens.json`, voir 3.12).

À reprendre (composition) :

- accueil à trois grandes tuiles ; parcours catégorie → sous-catégorie → contenus identique pour LIVE, SÉRIES et FILMS ;
- fil d’Ariane, bascule de langue FR/AR, boutons Rechercher et Réglages en barre supérieure ;
- grandes cartes à visuel avec focus lumineux ; badge discret `ST AR` ; date d’ajout relative ;
- numéros de chaînes et zapping numérique ; EPG « maintenant / suivant » ; favoris ; panneaux d’options de lecture.

À ne pas reprendre ni embarquer : marques, logos, icônes, textes ou captures d’Alpha IPTV, d’Avatar, de Netflix ou d’Apple ; les images d’illustration de la planche (tuiles et affiches : paysages, personnages) tant que leurs droits ne sont pas établis ; l’ancien nom « SWIVA ». Ne pas utiliser la planche comme capture Store (11.1) ni la copier dans `res/`.

Identité Tayef (jetons du pack ; `values/colors.xml` et `Theme.kt` alignés) :

| Jeton | Valeur | Usage |
|---|---|---|
| Fond | `#07111F` | écran principal |
| Surface, surface relevée | `#101C2E`, `#17263D` | cartes et barres ; focus et superpositions |
| Accent | `#27E1C1` (pressé `#0FB9B1`) | focus, action principale |
| Spectre | violet `#8B5CF6`, corail `#FF6B81` | catégories, dégradés, détails |
| Texte, secondaire, contour | `#F7FAFC`, `#A9B4C5`, `#2A3B55` | texte, métadonnées, séparations |
| États | succès `#55D187`, avertissement `#FFC857`, erreur `#FF5C6C` | messages |

- le logo « T » (ruban turquoise vers bleu sur tige violette) est la marque de Tayef : ne pas le recolorer, l’étirer ni lui ajouter d’ombre permanente ; zone de respiration d’au moins 20 % de sa hauteur ; taille minimale 48 dp ; le wordmark bilingue `TAYEF` + `طيف` est réservé à l’Accueil, aux Réglages et à la communication ;
- le logo fourni est un tracé provisoire de la planche : le propriétaire doit fournir le fichier source (3.12) ;
- visuels des tuiles d’accueil : illustrations originales ou licenciées, sans contenu, diffuseur ni personne réelle identifiable ;
- lisibilité à 3 m sur 50 pouces, base 960 × 540 dp : marges de sécurité 48 dp × 27 dp, corps 16 sp, métadonnées 13 sp au minimum, titres de 20 à 32 sp, cible focusable d’au moins 48 dp, carte de catégorie 190 × 108 dp, affiche 120 × 180 dp, écart 16 dp ; valider la lisibilité sur la Xiaomi Box ;
- focus : contour 3 dp, échelle 1,06, élévation, un seul focus visible ; transitions de 140 à 180 ms ; respecter la réduction des animations du système.

### 3.11 Réglages

- Source : nom, serveur (sans secret), état, dernière actualisation ; Actualiser, Modifier, Supprimer (6.4) ;
- Langue : Français, العربية (même bascule que la barre supérieure), langue du système ;
- Sous-titres : prioriser l’arabe (3.5), langue préférée, style (3.8) ;
- Lecture : épisode suivant automatique, pas de saut, format d’image par défaut, correspondance de fréquence d’images, repli HLS ↔ MPEG-TS ; seuil « regardé » (défaut 92 %, de 80 % à 99 %, 3.14) ;
- Cache : taille, vider (le catalogue seulement : la progression, les favoris et les statuts « regardé » ne sont jamais effacés par cette action) ;
- Données de visionnage : effacer la progression et les statuts « regardé » de la source (confirmation explicite) ;
- Quitter l’application : ouvre la fenêtre « Quitter Tayef ? » (3.15) ;
- À propos : version, licences tierces, politique de confidentialité et conditions (FR/AR), mention « l’application ne fournit aucun contenu ».

### 3.12 Ressources graphiques Tayef (D12)

Index : `docs/design/README.md`.

| Élément | Emplacement | Statut |
|---|---|---|
| Planche du propriétaire | `docs/design/board/tayef-design-board.png` | référence visuelle |
| Pack Tayef v2.0.0 (intact, SHA-256 vérifiés) | `docs/design/tayef-pack-v2.0.0/` | jetons, contrat D-pad, chaînes, icônes, gabarits Compose, mission `COPILOT_TAYEF_INTEGRATION.md` |
| Sources de marque dérivées de la planche | `docs/design/brand/` | provisoires (logo « T » tracé) |
| Ressources Android intégrées | `app/src/main/res/` | thème `Theme.Tayef`, couleurs `tayef_*`, dimensions, chaînes FR/AR, 22 icônes `ic_tayef_*`, sélecteurs `bg_tayef_*`, icône adaptative, bannière `tayef_tv_banner`, placeholders `tayef_placeholder_*` ; palette Compose `AppColors` alignée |

Règles :

- les jetons du pack font foi (palette, dimensions, focus) ; en cas d’écart avec la planche (couleurs légèrement différentes), garder le pack ;
- la planche fait foi pour la **composition** (barre supérieure avec Rechercher, Réglages et FR | العربية ; cartes ; badge `ST AR`) ; les maquettes `references/` du pack montrent des onglets en haut et ne suivent pas D2, D3 et D11 : ne les suivre que pour le RTL et la carte de navigation ;
- le « T » remplace le logo à trois rubans du pack, qui reste archivé dans le pack ;
- le propriétaire fournit le fichier source du « T » (SVG ou PNG haute résolution) : le remplacer alors dans `ic_tayef_logo.xml`, `ic_launcher_foreground.xml`, les `mipmap-*` et `tayef_tv_banner.png`, puis régénérer `docs/design/brand/` ; l’identité reste « logo provisoire » dans le statut tant que ce n’est pas fait ;
- `ic_tayef_back` et `ic_tayef_chevron_right` se retournent en RTL (`autoMirrored`) ; les icônes de lecture, pause, audio et le logo ne se retournent pas ;
- les placeholders ne contiennent aucun texte (neutres en FR et en AR) ;
- les chaînes ajoutées d’après la planche (signature, titres d’écran, sous-titres de tuiles, badge `ST AR`, dates d’ajout) ont une traduction arabe proposée, à faire relire ;
- après le renommage du package (2.1), vérifier `android:theme`, `android:icon`, `android:roundIcon`, `android:banner` et le script de la source de test ;
- la mission `COPILOT_TAYEF_INTEGRATION.md` du pack complète ce fichier ; en cas de divergence, ce fichier l’emporte, sauf pour les jetons de design ; elle demande aussi `docs/tayef-baseline.md` (phases 0 et 1) et `docs/tayef-integration-report.md` (fin) : les produire en reprenant `IMPLEMENTATION_STATUS.md`, sans dupliquer les décisions ;
- ne jamais déclarer l’identité « finale » : logo provisoire, marque non vérifiée (2.1), traductions arabes à relire.

### 3.13 Lecteur minimaliste (D13)

Une expérience sobre, élégante et fluide, inspirée de la simplicité d’Apple TV et de Netflix, **sans copier leur identité visuelle** (3.10). L’identité Tayef est conservée : fond bleu nuit `#07111F`, accent turquoise `#27E1C1`, interface épurée, textes lisibles à distance (corps 16 sp minimum, métadonnées 13 sp), focus télécommande immédiatement identifiable (contour 3 dp, échelle 1,06).

**Contrôles masqués (état par défaut)** : l’image seule. Rien n’est affiché en permanence : ni titre, ni horloge, ni logo, ni débit, ni programme. Seuls des retours **transitoires** sont autorisés : saut (« +30 s »), changement de piste (« Sous-titres : Arabe »), buffering, erreur, et un petit symbole de pause tant que la lecture est en pause.

**Barre de contrôles** (une seule, en bas, sur dégradé sombre) :

```text
┌────────────────────────────────────────────────────────────────────┐
│ Titre · S2 É5                                                       │
│                                                                    │
│                        (vidéo plein écran)                         │
│                                                                    │
│ 00:34:12 ━━━━━━━●──────────────────────────────── −01:17:48         │
│          [−10 s]   [▶/❚❚]   [+30 s]   [Audio et sous-titres]       │
└────────────────────────────────────────────────────────────────────┘
```

| Élément de la barre | Film / épisode | LIVE |
|---|---|---|
| Retour (saut arrière, défaut −10 s) | oui | — |
| Lecture / pause | oui | oui si le flux le permet |
| Avance (saut avant, défaut +30 s) | oui | — |
| Audio et sous-titres | oui | oui |
| Barre de progression, temps écoulé et restant | oui | — |
| Titre (et saison / épisode) | oui, visible seulement avec la barre | nom et numéro de la chaîne, avec la barre |

**Masquage et réaffichage**

- délai d’inactivité unique et centralisé (`PlayerControlsPolicy.hideDelay`, défaut 5 s) ; chaque touche le relance ;
- la barre ne se masque pas tant qu’un panneau est ouvert ni pendant un déplacement sur la barre de progression ; à la fermeture du panneau, le délai repart ;
- toute touche directionnelle, OK ou Menu réaffiche la barre, avec le focus initial sur lecture/pause ; pour un film ou un épisode, ◀ et ▶ appliquent en plus le saut (retour visuel immédiat) ; en LIVE, ▲ ▼ zappent (3.8) ;
- les touches média (lecture/pause, avance et retour rapides) fonctionnent barre masquée ;
- Retour : ferme le panneau, puis masque la barre, puis quitte le lecteur avec sauvegarde de la progression (3.14).

**Panneau « Audio et sous-titres »** : deux colonnes (Audio | Sous-titres), pistes réelles uniquement, libellés localisés, « Désactivés », arabe en tête (D4). Une entrée **« Autres réglages »** ouvre vitesse, format d’image, style des sous-titres, épisodes (séries), favori, informations et minuteur de sommeil (niveau A si faisable, 3.8). La barre reste ainsi à quatre contrôles et tout reste accessible au D-pad sans touche Menu, absente de beaucoup de télécommandes.

**Sous-titres arabes** : priorité conservée (3.8) ; la piste arabe réellement annoncée par Media3 est activée au démarrage, sauf choix mémorisé ; aucun sous-titre fabriqué.

**RTL** : les icônes de lecture, pause et saut et la barre de progression ne sont pas retournées (convention média) ; titre, panneaux et libellés suivent la direction ; libellés d’accessibilité `player_*` en français et en arabe.

**Interdit** : information permanente sur l’image, overlay promotionnel, logo, icône, police, animation ou texte repris de Netflix ou d’Apple ; transitions plus longues que 180 ms ; ignorer la réduction des animations du système.

### 3.14 Progression, reprise et statut « regardé » (D14)

**Modèle** : un enregistrement de progression par film et par épisode (LIVE exclu), derrière une interface `ProgressRepository` testable (Room si elle est introduite, sinon DataStore derrière la même interface). Ce sont des **données utilisateur**, séparées du catalogue (5.3).

| Champ | Rôle |
|---|---|
| `sourceId` | identifiant interne stable de la source (UUID généré à sa création ; ni l’URL ni l’utilisateur) |
| `contentType` | `MOVIE` ou `EPISODE` |
| `contentId` | identifiant stable fourni par la source (`stream_id` d’un film, `id` d’un épisode) ; jamais le titre seul |
| `seriesId`, `season`, `episode` | pour un épisode : rattachement à la série et numéros reçus (« Reprendre S2 É5 », statut de la série) |
| `positionMs`, `durationMs` | dernière position et durée connue (durée du lecteur, à défaut celle de la source) |
| `completed` | vrai quand le seuil « regardé » est atteint |
| `updatedAt` | horodatage de la dernière écriture |

Clé : `(sourceId, contentType, contentId)`. Deux sources ne se mélangent jamais, même avec un `contentId` identique ; renommer un titre côté serveur ne fait pas perdre la progression ; si le serveur change l’identifiant, la progression est considérée absente (jamais rattachée par le titre).

**Seuils (un seul endroit : `WatchedPolicy`, valeurs documentées dans `ARCHITECTURE_DECISIONS.md`)**

- `watchedThreshold` : **92 %** de la durée, configurable entre 80 % et 99 % (Réglages › Lecture, 3.11) ; la fin de lecture (`STATE_ENDED`) vaut toujours « regardé » ;
- `startedMinPosition` : **30 s** ; en dessous, le contenu est considéré comme jamais commencé ;
- durée inconnue ou nulle : jamais « regardé » par le seuil ; la fin de lecture reste valable.

**États**, déduits de la dernière lecture :

| État | Condition |
|---|---|
| Jamais commencé | aucune entrée, ou position < 30 s et non terminé |
| Commencé | 30 s ≤ position < seuil, non terminé |
| Regardé | seuil atteint ou fin de lecture |

Une relecture en cours remplace la coche par la barre ; la coche revient au passage du seuil.

**Quand enregistrer** (ne jamais dépendre de la fermeture de l’app) :

1. périodiquement pendant la lecture effective (environ toutes les 10 s, hors thread principal, écritures regroupées) ;
2. à la pause ;
3. après un déplacement dans la vidéo une fois stabilisé ;
4. au changement ou à la fin d’un épisode ;
5. à la sortie du lecteur (Retour, erreur fatale), avant la libération du player ;
6. au passage en arrière-plan (`onStop`), le lecteur étant mis en pause ;
7. à la fin de la lecture.

L’écriture ne dépend pas d’un scope annulé par la sortie de l’écran (portée application ou `NonCancellable`). Aucune écriture si la lecture n’a jamais démarré (erreur de chargement) : une position valide n’est pas écrasée par 0.

**Reprendre ou recommencer**

- contenu jamais commencé ou regardé : lecture normale depuis le début, sans fenêtre ;
- contenu commencé : une fenêtre compacte propose **« Reprendre à 00:34:12 »** (focus initial) et **« Recommencer depuis le début »** ; Retour la ferme sans lancer la lecture ; sur la fiche, ces deux actions remplacent le bouton Lire ;
- même règle depuis les résultats, la fiche, la carte virtuelle « Reprendre », la recherche et la liste d’épisodes ;
- enchaînement automatique d’épisode : l’épisode suivant démarre à son début s’il est jamais commencé ou regardé, à sa position enregistrée s’il est commencé ;
- temps affiché `H:MM:SS` (ou `MM:SS` sous une heure), chiffres occidentaux (3.9).

**Indicateurs sur les miniatures** (films et épisodes) :

| État | Indicateur |
|---|---|
| Jamais regardé | aucun |
| Commencé | fine barre de progression (≈ 3 dp) au bas de la miniature, turquoise sur fond `#2A3B55`, remplie depuis le bord de départ (miroir en RTL) |
| Regardé | coche discrète (`ic_tayef_check`) dans un petit disque en coin côté fin, à l’opposé du badge `ST AR` |

Aucun texte sur la miniature ; descriptions d’accessibilité `watched_description` et `resume_available_description` ; l’état est lu par lot (un `Flow` pour les éléments visibles), sans requête par carte.

**Séries** : la progression est celle de **chaque épisode** (indicateurs de la liste d’épisodes). L’affiche d’une série ne porte pas de barre de progression ; elle porte au plus la coche « série terminée » lorsque la liste complète des épisodes est connue (fiche chargée) et que tous sont regardés ; une liste partielle ou inconnue n’autorise jamais cette coche. « Reprendre S2 É5 » désigne l’épisode commencé le plus récent, sinon l’épisode non regardé qui suit le dernier regardé.

### 3.15 Sortie de l’application (D15)

- **Retour remonte d’abord** dans la navigation : fermeture d’un panneau, d’un clavier ou d’une fenêtre, puis niveau précédent (3.3) ; dans le lecteur : panneau, barre, puis sortie du lecteur (3.13).
- **À la racine** (Accueil, rien à remonter) ou via l’action **« Quitter l’application »** (Réglages, 3.11), afficher la fenêtre de confirmation :

```text
┌──────────────────────────────┐
│  Quitter Tayef ?             │
│                              │
│  [ Annuler ]    [ Quitter ]  │
└──────────────────────────────┘
```

- titre « Quitter Tayef ? » (arabe : « الخروج من طيف؟ ») ; actions « Annuler » et « Quitter » (`exit_title`, `exit_cancel`, `exit_confirm`) ;
- **focus initial sur « Annuler »** ; Retour dans la fenêtre équivaut à Annuler ;
- **une seule fenêtre à la fois** : état unique (`exitDialogVisible`), aucun empilement même avec des appuis répétés ; les répétitions de touche maintenue (`repeatCount > 0`) sont ignorées à la racine ; Retour et OK sont ignorés pendant environ 400 ms après l’ouverture pour empêcher une sortie accidentelle ;
- « Quitter » : arrêt et libération du lecteur, sauvegarde de la progression (3.14), enregistrement de la **sortie confirmée** (3.16), puis fin de l’activité (`finishAndRemoveTask`) ; jamais `System.exit` ni `killProcess`.

**Home** : le bouton Home de la télécommande renvoie à l’accueil d’Android TV. L’app ne l’intercepte pas, ne le détourne pas, n’affiche aucune fenêtre et n’imite pas Home ; elle passe simplement en arrière-plan (3.16).

**Menu** : si la télécommande possède une touche Menu (`KEYCODE_MENU`), elle ouvre les options contextuelles de l’écran (tri et filtres en Résultats, panneau « Audio et sous-titres » en lecture). Elle ne quitte pas l’app, n’ouvre pas la fenêtre de sortie et ne se comporte jamais comme Home. L’app ne dépend jamais de cette touche.

### 3.16 Continuité de session (D16)

**Principe** : quand l’utilisateur quitte temporairement l’app (Home, autre application, TV en veille), il la retrouve là où il l’a laissée. Un **instantané de session** (`SessionSnapshot`) est enregistré à chaque `onStop` et à chaque changement de destination (anti-rebond ≈ 500 ms, hors thread principal) pour survivre à une mort du processus en arrière-plan.

| Donnée | Contenu |
|---|---|
| Section | LIVE, SÉRIES, FILMS, Recherche, Réglages |
| Chemin | identifiants (pas les libellés) de la catégorie et de la sous-catégorie, nœud « Tout » inclus, tri choisi |
| Défilement | index et décalage du premier élément visible de chaque niveau empilé |
| Focus | clé stable de l’élément focalisé (identifiant de catégorie ou de contenu), jamais un simple index |
| Contenu sélectionné | `(sourceId, type, contentId)` de la fiche ou du lecteur ouvert |
| Horodatage | `savedAt` en heure murale (règle des 2 h, 3.19) |
| Sortie confirmée | `exitConfirmed` (3.15) |
| Version | `schemaVersion` |

L’instantané ne contient aucun secret, aucune URL de flux, aucun identifiant de connexion (6.1). Les préférences **audio et sous-titres** (langue, activation, style, vitesse, format) sont des préférences persistantes distinctes : elles s’appliquent à la prochaine lecture sans passer par l’instantané. La progression de lecture est celle de 3.14.

**Trois situations distinguées**

| Situation | Détection | Comportement |
|---|---|---|
| Retour depuis l’arrière-plan (processus vivant) | `ON_START` sans recréation ; l’état en mémoire est intact | rien n’est reconstruit : écran, focus et défilement inchangés ; actualisation selon 3.17 |
| Redémarrage après destruction du processus | démarrage à froid avec un instantané valide et `exitConfirmed = false` | restauration depuis l’instantané : section, catégorie, sous-catégorie, défilement, focus, sélection |
| Sortie explicitement confirmée, ou premier lancement | `exitConfirmed = true` ou aucun instantané | démarrage sur l’Accueil ; instantané effacé |

La règle d’absence longue de 3.19 prime sur les deux premières lignes : 2 h ou plus hors de l’app ⇒ Accueil. Ne pas déduire la situation de la seule présence d’un `savedInstanceState`.

**Lecture** : ne jamais relancer automatiquement un film ou un épisode, ni produire du son au premier plan sans action de l’utilisateur. Si le lecteur était ouvert, restaurer son contexte (la fiche ou la liste d’où il a été lancé, contenu sélectionné et focalisé) et proposer la reprise (3.14), bouton « Reprendre à … » focalisé. En LIVE : restaurer la liste et la dernière chaîne focalisée, sans zapper.

**Contenu disparu ou invalide** : à la restauration, valider chaque niveau contre le catalogue local et revenir, **sans erreur ni écran vide**, au niveau valide le plus proche : contenu → liste de résultats → sous-catégorie → catégorie → section → Accueil. Une information discrète peut s’afficher (`content_unavailable`). Si le contenu focalisé disparaît pendant une actualisation (3.17), le focus passe au voisin le plus proche (clés stables).

**Focus et défilement** : restaurer après la première émission du cache du niveau concerné (jamais avant que la liste existe), puis ne plus déplacer le focus quand l’actualisation livre de nouvelles données. Toute la pile de navigation est restaurée : Retour remonte normalement.

Un seul composant porte cette logique (`SessionStateManager`) : `SavedStateHandle` pour la recréation de l’activité (rotation, changement de langue), instantané persistant pour le redémarrage du processus.

### 3.17 Actualisation des catalogues à chaque ouverture (D17)

À **chaque démarrage** et à **chaque retour au premier plan**, déclencher l’actualisation des catalogues **Live, Films et Séries** : récupérer les **métadonnées** et les nouveautés du serveur (catégories, chaînes, films, séries, dates d’ajout, EPG si utilisé), **jamais les fichiers vidéo**. Les images suivent le cache HTTP du chargeur d’images.

1. **Cache d’abord** : afficher immédiatement le cache local ; premier lancement sans cache : état « Chargement » localisé.
2. **Arrière-plan** : actualisation hors thread principal, section par section (Live, Films et Séries se mettent à jour indépendamment) ; chaque section applique son résultat en une transaction (5.3, gate 5) ; l’interface n’est jamais bloquée.
3. **Aucune perte** : progression, statuts « regardé », favoris, réglages, instantané de session et focus vivent hors du catalogue (3.14, 5.3) et ne sont jamais touchés par l’actualisation. Un favori ou une progression dont le contenu a disparu du serveur est conservé en base, non affiché tant que le contenu est absent.
4. **Pas de requêtes concurrentes ou répétées** : une seule actualisation en vol par source (une demande pendant qu’une autre est en cours s’y rattache) ; après un succès, pas de nouvelle actualisation de premier plan avant `RefreshPolicy.minForegroundInterval` (défaut 60 s). Sont **forcés** (anti-rebond ignoré) : le démarrage à froid, « Réessayer » ou « Actualiser » demandé par l’utilisateur, et la relance après une absence longue (3.19). Pas de boucle de retry infinie (3.2).
5. **Échec réseau** (hors ligne, DNS, timeout, 5xx) : conserver les données locales, afficher une information discrète (`sync_failed`, bandeau non bloquant qui ne prend pas le focus) avec **Réessayer** (`retry`) ; **ne pas renvoyer vers la connexion** pour une erreur temporaire. Seul un refus d’authentification explicite de la source propose « Modifier la source » (3.2).
6. **Indicateurs** : « Actualisation… » discret (`sync_in_progress`) pendant l’opération ; date de dernière actualisation réussie dans Réglages › Source (3.11).

**Tri par défaut des films et des séries : ajouts récents, du plus récent au plus ancien**, par le comparateur unique de 3.3 (Résultats), à partir des dates **fiables fournies par le serveur** :

| Contenu | Date utilisée | Notes |
|---|---|---|
| Films | `added` | timestamp Unix, secondes ou millisecondes |
| Séries | `added` si la source le fournit, sinon `last_modified` | `last_modified` = dernière mise à jour côté serveur, documenté comme repère d’ajouts récents ; le libellé de tri reste « Ajouts récents » |

Interdit : utiliser l’**année de sortie** (`year`, `releaseDate`) comme date d’ajout, ou la date de synchronisation. Une date nulle, `0`, négative, non numérique ou postérieure à l’heure courante (marge d’un jour) est traitée comme absente et classée en dernier. Les épisodes se trient par saison puis par numéro.

### 3.18 Ordre des catégories LIVE et regroupements locaux (D18)

**Ordre** : dans la section LIVE, les catégories du serveur sont présentées dans cet ordre fixe :

1. **Chaînes tunisiennes** (`TUNISIAN`) ;
2. **beIN Sports** (`BEIN`) ;
3. **Événements sportifs disponibles** (`SPORT_EVENT`), par exemple Coupe du monde ou Ligue des champions ;
4. **Autres catégories** du serveur (`OTHER`).

**Règles centralisées** (un seul composant `LiveCategoryRanking` et une table de règles de données `LiveCategoryRules` ; jamais de comparaison de noms dans l’UI) :

- la règle s’applique au **nom de la catégorie reçu du serveur**, après la normalisation de la recherche (3.7 : casse, accents, harakat, tatweel, ponctuation, espaces) ;
- motifs **français, arabes et anglais** par groupe, par exemple : Tunisie, Tunisia, Tunisian, تونس, تونسية ; beIN, bein sports, بي إن سبورت ; coupe du monde, world cup, كأس العالم ; ligue des champions, champions league, دوري أبطال أوروبا ; la table est extensible sans toucher à l’algorithme de tri ;
- correspondance par **jeton ou expression complète** : un motif court ou ambigu (« TN », « بين ») ne se déclenche pas comme simple sous-chaîne ;
- **premier groupe gagnant** dans l’ordre 1 → 4 : une catégorie n’a qu’un rang et n’apparaît qu’une fois (unicité par identifiant de catégorie) ;
- ordre à l’intérieur d’un groupe : groupes 1, 2 et 4 dans l’ordre du serveur (stable) ; groupe 3 dans l’ordre de la table de règles (Coupe du monde, Ligue des champions…), puis ordre du serveur ;
- les **noms et identifiants du serveur sont conservés** tels quels : pas de renommage, de fusion par nom ni de suppression ;
- **rien n’est inventé** : aucune chaîne, catégorie ou événement absent de la source n’est créé ; un groupe sans catégorie n’apparaît pas ;
- **aucune affirmation « en cours »** : sans donnée fiable de date ou de programme, aucun libellé « en cours », « ce soir » ou « en direct maintenant » n’est attaché à une catégorie d’événement ; le classement est **déterministe** (table de règles puis ordre du serveur) et indépendant de la date du jour ; si une source fournit un jour des dates d’événement exploitables, une règle documentée pourra les utiliser (hors périmètre actuel) ;
- le classement s’applique à chaque liste de catégories LIVE affichée. Hiérarchie fournie par la source (`parent_id`) : le parent prend le meilleur rang de ses descendants et ses enfants sont classés entre eux. Hiérarchie dérivée par préfixe (3.3) : les catégories de rang 1 à 3 restent au premier niveau sous leur nom serveur, et seules celles de rang 4 sont regroupées par préfixe.

**Regroupements locaux et catégories du serveur (3.3)** : tout regroupement construit localement (préfixes dérivés, nœud synthétique « Tout », cartes virtuelles Reprendre, Favoris, Récents, Nouveautés, Sous-titrés arabe) porte un repère discret **« Local »** (`local_group_badge`, description d’accessibilité incluse) ; les catégories fournies par le serveur n’en portent pas. Le fil d’Ariane reste exact et le nom d’une catégorie du serveur n’est jamais altéré pour l’afficher.

### 3.19 Absence longue : 2 h ou plus (D19)

**Règle** : si l’utilisateur a quitté l’application depuis **2 heures ou plus** (Home, autre application, TV éteinte ou en veille, processus détruit), la prochaine ouverture **relance l’application** : retour à l’**Accueil** et **retéléchargement forcé des catalogues** Live, Films et Séries (métadonnées uniquement, jamais les vidéos, 3.17).

**Mesure**

- seuil unique et centralisé : `SessionPolicy.longAbsence` (défaut **2 h**) ;
- référence : horodatage en heure murale du dernier passage en arrière-plan (`onStop`), enregistré dans l’instantané (3.16) pour survivre à la mort du processus ;
- l’évaluation a lieu à **chaque retour au premier plan** (`ON_START`) et à chaque démarrage à froid, pas seulement à la création de l’activité : un processus resté vivant 3 h en arrière-plan est concerné ;
- écart ≥ 2 h (2 h 00 min 00 s inclus) ⇒ absence longue ; horodatage absent, illisible ou postérieur à l’heure actuelle (horloge modifiée) ⇒ absence longue (choix prudent) ;
- horloge injectable dans le code (`Clock`) pour les tests.

| Absence | Navigation | Catalogues |
|---|---|---|
| Moins de 2 h | contexte restauré (3.16) | cache affiché, actualisation en arrière-plan avec anti-rebond (3.17) |
| 2 h ou plus | **Accueil** : instantané (chemin, défilement, focus, sélection) ignoré et effacé, état de navigation en mémoire réinitialisé ; seul le focus initial de l’Accueil (dernière section utilisée, 3.3, préférence distincte de l’instantané) est conservé | cache affiché, puis **actualisation forcée** sans anti-rebond ; « Actualisation… » discret |

**Conservé dans tous les cas** : progression, statuts « regardé », favoris, préférences audio et sous-titres, langue, source et réglages (stockages séparés du catalogue, 3.14 et 3.17). Le lecteur n’est jamais relancé automatiquement : un contenu commencé reste repris par « Reprendre à … » (3.14).

**Échec réseau pendant la relance** : mêmes règles qu’en 3.17 (données locales conservées, information discrète, Réessayer, pas de redirection vers la connexion).

**Sortie confirmée** (3.15) : démarrage à froid sur l’Accueil avec actualisation forcée, quelle que soit la durée d’absence.

### 3.20 Introduction de démarrage animée (D20)

Introduction courte (≈ 2 s, `SplashTimeline.TOTAL_MS`), jouée une seule fois par affichage : logo Tayef centré (ressource existante `ic_tayef_logo`, jamais recolorée), nom (`app_name` : Tayef / طيف), signature (`app_tagline` : « Votre écran, votre univers. ») et mention discrète en bas « Créé par Saif Souilmi » (`splash_credit`). Tous les textes viennent de `values/` et `values-ar/` (arabe à faire relire) ; fond bleu nuit, accent turquoise, légère touche de violet dans la lueur.

**Quand l’afficher (règle unique : `SplashPolicy`)**

| Affichée | Jamais affichée |
|---|---|
| nouveau démarrage sans état restaurable : premier lancement, sortie confirmée, état trop ancien (≥ 2 h) au démarrage à froid | retour d’arrière-plan (y compris absence de 2 h ou plus : Accueil et actualisation forcée, sans introduction) |
| rechargement complet explicite (Réglages › « Tout recharger ») | restauration de l’état, même après la mort du processus ; recréation de l’activité (langue, rotation) |
| | actualisation automatique, navigation, recomposition, nouvelle tentative réseau ordinaire (« Réessayer ») |

La restauration de l’état prime sur l’actualisation : un démarrage à froid dont l’actualisation est forcée n’affiche pas l’introduction s’il existe un état à restaurer. Le bouton Home n’est jamais intercepté : s’il interrompt l’introduction, le son est libéré aussitôt et elle n’est jamais rejouée au retour.

**Animation** (constantes uniques dans `SplashTimeline`, calcul pur testé en JVM) : apparition progressive du logo (0 à 0,5 s) ; reflet fin blanc et turquoise de gauche à droite (dans les deux langues, le logo n’étant jamais retourné), de 0,2 s à 0,9 s ; légère lueur qui retombe avant 1,1 s ; nom, puis phrase (0,9 s à 1,3 s), puis signature (1,1 s à 1,5 s) en fondu ; sortie douce de 1,75 s à 2 s et fondu de l’application (250 ms). Le reflet est dessiné en `SrcAtop` dans une couche hors écran : il est découpé dans la forme exacte du logo, jamais de rectangle lumineux. Aucun flash, aucune particule, aucune boucle. Si l’échelle des animations ou des transitions du système vaut 0, image finale fixe, sans reflet, lueur ni fondu.

**Son** : `R.raw.tayef_startup_v2` (`app/src/main/res/raw/tayef_startup_v2.wav`, ≈ 1,85 s, une seule copie ; ne jamais en générer un autre). Joué une seule fois par affichage, au premier instant visible, via `MediaPlayer` (le lecteur Media3 reste réservé aux contenus). Volume du système respecté ; focus audio « transitoire, atténuable » ; si une autre lecture audio est en cours ou si le focus est refusé, pas de son (rien n’est coupé ni couvert) ; perte de focus, fin de lecture, Home, recréation : arrêt, abandon du focus et libération immédiats. Fichier illisible ou son non prêt en 500 ms : démarrage sans son, animation inchangée. Réglage persistant « Son au démarrage » (Réglages › Compte, activé par défaut) ; désactivé, aucune ressource audio n’est ouverte.

**Écran système Android** : Android 12+ impose son propre écran de démarrage, qu’on ne peut pas supprimer. Il est harmonisé (`values-v31/themes.xml` : fond bleu nuit identique, icône vide) pour qu’il ne s’affiche que comme un aplat de la même couleur avant le fondu du logo ; avant Android 12, `windowBackground` joue ce rôle. Aucun double logo.

**Chargement** : l’initialisation locale (identifiants, état de session, préférence de son) et l’actualisation des catalogues se font en parallèle de l’introduction, jamais sur le thread principal, et ne la prolongent jamais ; aucun téléchargement du catalogue complet n’est attendu si le cache est exploitable. Rechargement complet (`FullReload`) : actualisation forcée de Live, Films et Séries (métadonnées), introduction jouée une seule fois ; si le chargement continue ensuite, indicateur sobre sans animation ni son ; échec : erreur avec « Réessayer » (ni introduction ni son rejoués) et « Continuer avec les données locales » ; la source et le cache ne sont jamais supprimés par une erreur réseau. Le contexte précédent est conservé (l’application reste en place sous la fenêtre modale).

**Navigation après l’introduction** : aucune source : connexion ; source sans état restaurable : Accueil ; état restaurable : reprise directe (3.16), sans lecture automatique ; rechargement complet : retour au contexte précédent s’il est encore valide, sinon niveau valide le plus proche (3.16).

Passer l’introduction : OK ou Retour, ignorés pendant 500 ms (le relâchement de la touche de lancement ne doit pas la passer).

### 3.21 Favoris, historique et menu d’appui long (D21)

**Périmètre.** Un appui long sur OK ouvre un **menu contextuel** sur toute carte ou ligne de contenu : Accueil (rangées « Continuer la lecture » et « Favoris »), résultats Films et Séries (y compris le regroupement local « Reprendre »), chaînes LIVE d’une catégorie, résultats de recherche et liste rapide des chaînes du lecteur LIVE. Un appui court garde son comportement (ouvrir la fiche, lancer la chaîne). Pendant la lecture LIVE, OK sur l’image ouvre toujours la liste des chaînes : le menu n’existe que sur une chaîne de cette liste. Aucune fiche de chaîne n’est créée.

**Historique.** Il n’y a pas de liste d’historique séparée : l’historique de visionnage est **dérivé de la progression** (`domain/history/WatchHistory`) et alimente à l’identique « Continuer la lecture » et « Reprendre » : films commencés et, par série, l’épisode commencé le plus récent (l’entrée ouvre la série). Menu d’une entrée d’historique : « Retirer de l’historique », « Ajouter aux favoris » ou « Retirer des favoris » selon l’état, « Annuler ».

- Retirer = mémoriser un instant de retrait par `(sourceId, type, contentId)` (`HistoryRepository`, clés `history_hidden_<sourceId>` du DataStore de progression). **Jamais** d’écriture dans la progression : position, statut « regardé », favoris, catalogue et autres épisodes d’une série restent intacts.
- Une entrée retirée reparaît si le contenu est regardé de nouveau (dernière lecture strictement postérieure au retrait), **jamais** à cause d’une synchronisation du catalogue (qui ne touche ni la progression ni ces marques). Annuler (information brève de 7 s « Retiré de l’historique · Annuler ») supprime la marque.
- Liste mise à jour aussitôt ; focus sur l’élément suivant, sinon précédent, sans revenir au début ; liste vide : état vide clair (`history_empty`), la liste « Reprendre » reste affichée vide au lieu de sauter vers une autre catégorie.
- Effacer la progression (Réglages) et supprimer la source effacent aussi ces marques.

**Favoris.** Identité `FavoriteKey(sourceId, type, id)`, jamais le titre. Une série est un favori à part entière, ses épisodes ne le deviennent pas. Écritures **idempotentes** (`FavoritesRepository` : ajouter un favori existant ou retirer un favori absent n’écrit rien : aucun doublon, aucune écriture répétée) ; favoris d’avant l’identification par source adoptés une fois par la source courante. Un seul état partagé (`AppContainer.favoriteKeys`) alimente Accueil, catalogue, recherche, chaînes, fiches et lecteur : affichage synchronisé aussitôt. Menu : « Ajouter aux favoris » ou « Retirer des favoris » et « Annuler ». Petite icône de cœur (`FavoriteBadge`) dans le coin « fin » de la miniature, jamais sur les indicateurs de visionnage (coche, barre) ni sur le repère `ST AR`. Fiches film et série : bouton « Ajouter aux favoris » (cœur vide) / « Retirer des favoris » (cœur plein) reflétant l’état réel.

**Télécommande.** Détection par `onLongClick` de tv-material (`repeatCount == 1`, **une fois par maintien**) ; l’appui court n’est pas déclenché au relâchement. Le menu s’ouvre dans sa propre fenêtre (focus piégé : rien n’est lancé derrière), une seule instance à la fois (`ContentMenuState.open` refuse un second menu) ; le focus initial est la première action ; `LongPressReleaseGuard` absorbe les répétitions et le relâchement de l’appui d’origine pour que la première action ne s’active pas au relâchement. Retour ferme sans modification. À la fermeture, le focus revient sur le contenu d’origine (`FocusTarget`), sauf si celui-ci vient de quitter la liste (voisin).

Interdit : stocker l’état « favori » dans un composant visuel ; identifier un contenu par son titre seul ; accès réseau pour ces actions ; modifier OK pendant la lecture LIVE.

---

## 4. Exigences Android TV

### 4.1 Télécommande et focus

Toute fonction essentielle doit être utilisable sans écran tactile.

Vérifier :

- D-pad haut/bas/gauche/droite ;
- OK/Entrée ;
- Retour ;
- lecture/pause et touches média lorsque disponibles ;
- focus initial ;
- focus toujours visible ;
- ordre déterministe ;
- restauration du focus au retour ;
- restauration de la position des grilles et listes ;
- comportement LTR et RTL ;
- appui long/répétition (menu contextuel : 3.21) ;
- aucun piège de focus.

Utiliser des cibles larges, un contraste lisible à distance et des textes brefs. Ne pas copier l’identité d’Alpha IPTV, Avatar ou d’une autre application (3.10).

Touches particulières : 0–9 pour la saisie (3.9) et le zapping (3.8) ; Menu/Options (si la télécommande en possède une, sans jamais en dépendre) pour les options contextuelles ; Home n’est jamais intercepté et reste distinct de Menu (3.15) ; Retour remonte d’un niveau puis, à la racine, ouvre la confirmation de sortie (3.3, 3.15) ; ▲ depuis la première rangée d’une grille atteint la barre supérieure.

### 4.2 Manifest et ressources TV

Vérifier sans dupliquer :

- catégorie `LEANBACK_LAUNCHER` ;
- fonctionnalité `leanback` ;
- `touchscreen` non requis ;
- bannière TV et icône Tayef (logo « T » provisoire, 3.12) ;
- orientation et comportement adaptés à la TV ;
- support RTL ;
- aucune permission inutile.

### 4.3 Français, arabe et bidi

- aucune chaîne UI importante codée en dur ;
- ressources françaises et arabes complètes ;
- arabe RTL réel ;
- noms et URL mixtes traités avec bidi approprié ;
- nombres et commandes de lecture vérifiés ;
- icônes directionnelles adaptées ;
- longueurs de texte testées ;
- polices/assets utilisés avec licence compatible ;
- bascule **FR | العربية** dans la barre supérieure (D11) : applique la langue et la direction sans redémarrage manuel et la mémorise ; mécanisme (locales par application ou contexte localisé) choisi et documenté par `i18n-rtl` ;
- fil d’Ariane, cartes, grilles, barre supérieure et clavier vérifiés en RTL.

---

## 5. Architecture et stack

### 5.1 Principe d’adoption

Commencer par la stack réellement présente. Si Claude a déjà installé une architecture cohérente, la conserver. Ne mettre à niveau une dépendance que pour corriger une incompatibilité, une vulnérabilité, un problème de build ou répondre à une exigence claire.

Stack cible si absente ou incomplète :

- Kotlin ;
- Jetpack Compose avec composants adaptés TV ;
- Media3 ExoPlayer ;
- Room ;
- Retrofit + OkHttp ;
- Coroutines + Flow/StateFlow ;
- Hilt ;
- DataStore ;
- Android Keystore ;
- chargeur d’images déjà présent ou Coil si absent ;
- tests unitaires et UI/instrumentation ;
- Baseline Profiles/Macrobenchmark après stabilisation.

Ne pas inventer des numéros de version. Résoudre les versions à partir du catalogue, du BOM, de la documentation installée et de la compatibilité AGP/Kotlin/JDK du dépôt.

### 5.2 Séparation recommandée

Préserver ou tendre vers :

```text
UI Compose -> ViewModel -> Use case -> Repository
                                         ├─ Network data source
                                         ├─ Room data source
                                         └─ Secure credential store
```

Exigences :

- pas de logique réseau/Room/secrets dans les composables ;
- DTO réseau distincts des entités Room et modèles domaine ;
- erreurs typées ;
- repositories testables ;
- état UI immuable ;
- source unique de vérité ;
- injection de dépendances ;
- interfaces aux frontières fragiles ;
- aucune URL avec credentials exposée à l’UI.

Ne force pas un découpage multi-module si le projet monomodule est propre et adapté. Ne fusionne pas non plus des modules existants sains sans bénéfice prouvé.

### 5.3 Données et refresh

- index Room sur les identifiants, catégories, types et noms normalisés ;
- mise à jour transactionnelle ;
- conservation du dernier cache valide ;
- parsing tolérant aux champs optionnels ;
- annulation correcte ;
- pas d’I/O sur le thread principal ;
- pagination/chunking si nécessaire ;
- aucune écriture de credentials dans le catalogue ;
- stratégie de migration explicite ;
- **données utilisateur séparées du catalogue** : progression, statuts « regardé », favoris, préférences et instantané de session vivent dans des tables ou stockages distincts, indexés par `(sourceId, type, contentId)` ; la transaction de refresh du catalogue ne les modifie jamais (3.14, 3.17) ;
- instantané de session (3.16) : aucun secret, écriture hors thread principal.

---

## 6. Sécurité et confidentialité

### 6.1 Credentials

Utiliser une clé protégée par Android Keystore et un chiffrement authentifié tel qu’AES-GCM. Ne jamais coder de clé en dur. Stocker uniquement ciphertext, IV et métadonnées nécessaires.

Examiner la solution déjà créée par Claude avant de la remplacer. La valider avec des tests :

- chiffrement/déchiffrement ;
- données altérées rejetées ;
- suppression ;
- absence du secret dans les logs ;
- gestion de clé indisponible/invalide ;
- comportement après restauration/sauvegarde.

### 6.2 Réseau

- HTTPS par défaut ;
- vérification TLS et hostname active ;
- délais bornés ;
- retry limité aux opérations appropriées ;
- redaction des headers/paramètres ;
- aucun logger `BODY` en release ;
- annulation lifecycle/coroutine ;
- messages distincts pour auth, DNS, TLS, timeout, serveur et format invalide.

Exception HTTP (D10) : les sources personnelles sont souvent en `http://`. Autorisé uniquement vers l’hôte de la source configurée, après l’avertissement « Connexion non chiffrée » et une confirmation explicite ; jamais vers un autre hôte ; jamais pour affaiblir la vérification TLS d’une URL `https://`.

La configuration réseau statique d’Android ne pouvant pas être dynamique, choisir et documenter dans `ARCHITECTURE_DECISIONS.md` : `network_security_config` permissive en debug et, en release, une garde applicative (intercepteur OkHttp) qui refuse tout trafic non chiffré hors de l’hôte de la source. Remplacer le `usesCleartextTraffic="true"` global actuel. HTTPS reste le schéma proposé par défaut dans l’onboarding. La politique HTTP de production reste à valider par le propriétaire avant publication (section 13).

### 6.3 Permissions et SDK

Refuser par défaut : contacts, localisation, microphone, caméra, stockage partagé et autres permissions non nécessaires. Auditer les SDK tiers, leur trafic et leurs collectes.

Ne pas ajouter analytics, publicité, crash reporting ou paiement sans décision explicite, mise à jour des textes, analyse Data Safety et mécanisme de consentement lorsque requis.

### 6.4 Suppression

La suppression de la source doit effacer :

- credentials ;
- cache associé ;
- historique, progression de lecture, statuts « regardé », favoris et instantané de session associés selon le choix produit (par défaut : supprimés avec la source, après confirmation explicite) ;
- préférences sensibles ;
- diagnostics persistants contenant des données de source.

---

## 7. Agents à créer ou réutiliser

### 7.1 Détection préalable

Inspecter d’abord :

- `.github/agents/` ;
- `.github/prompts/` ;
- `.github/copilot-instructions.md` ;
- `AGENTS.md` ;
- toute convention d’agents déjà créée par Claude.

Si des agents équivalents existent et sont corrects, les conserver et les compléter. Ne pas créer de doublons portant des noms différents mais les mêmes responsabilités.

### 7.2 Agents minimaux

Les 11 agents ci-dessous existent dans `.github/agents/` (créés le 2026-11-13). Syntaxe vérifiée dans la documentation GitHub : frontmatter `name`, `description` (obligatoire) et `tools` avec les alias `read`, `edit`, `search`, `execute`, `agent`, `web`, `todo` ; les propriétés propres à un IDE (`handoffs`, `argument-hint`) ne sont pas utilisées. Les réutiliser et les compléter ; ne pas créer de doublons.

| Fichier | Responsabilités |
|---|---|
| `orchestrator.agent.md` | inspecter, planifier, répartir par phase, tenir les gates ; renommage du package ; interdire les faux statuts ; maintenir `IMPLEMENTATION_STATUS.md` ; pour l’évolution D13 à D19 : auditer, mettre à jour documents et agents sans doublon, plan court puis implémentation sans validation supplémentaire. |
| `codebase-analyst.agent.md` | cartographier la base Claude ; repérer duplications, stubs, TODO, code mort et risques de régression ; recommander conserver/corriger/compléter/remplacer avec preuve. |
| `android-tv-ux.agent.md` | écrans à cartes (accueil, catégories, sous-catégories, résultats), barre supérieure et fil d’Ariane, focus D-pad, thème turquoise, accessibilité ; remplace le menu latéral ; indicateurs de visionnage, fenêtre « Quitter Tayef ? », restauration du focus et de l’état, repère « Local », introduction de démarrage (3.20). |
| `tv-keyboard.agent.md` | clavier TV intégré avec ligne de chiffres (FR, AR, URL, symboles), champs de saisie, intégration dans l’onboarding, la recherche et les filtres. |
| `source-data.agent.md` | source compatible, DTO, mappers, repositories, Room, refresh et cache, hiérarchie de catégories dérivée, pré-remplissage debug de la source de test ; progression et statuts, instantané de session, politique d’actualisation et d’absence longue (3.14, 3.16, 3.17, 3.19) ; rechargement complet de l’introduction (3.20) ; ne jamais lire de vrais credentials. |
| `search-catalog.agent.md` | recherche instantanée FR/AR, normalisation, index, fuzzy, tris, regroupements virtuels, priorité « sous-titrés arabe », tri par ajouts récents, classement des catégories LIVE (3.18). |
| `playback.agent.md` | Media3, lecteur minimaliste (barre à quatre contrôles, masquage automatique, panneau « Audio et sous-titres › Autres réglages », épisodes, zapping numérique), progression et reprise (sauvegardes périodique, pause, sortie, arrière-plan), politique de sous-titres arabes, erreurs, cycle de vie ; le son de démarrage (3.20) reste hors du player Media3. |
| `i18n-rtl.agent.md` | ressources FR/AR, extraction des chaînes codées en dur, bascule de langue, RTL et bidi, chaînes de sortie, reprise, lecteur et repère « Local », textes de l’introduction de démarrage. |
| `security-privacy.agent.md` | Keystore, TLS et politique HTTP, logs, permissions, suppression par source (progression et instantané inclus), secrets, source de test locale, préparation juridique. |
| `qa-release.agent.md` | tests, lint, build, performance, accessibilité, checklist appareil (dont la checklist manuelle Xiaomi Box) et gate de publication. |
| `independent-reviewer.agent.md` | revue finale en lecture seule ; chercher fonctions factices, fuites, régressions, placeholders et affirmations non prouvées. |

L’orchestrateur délègue par phase :

| Phase | Agents principaux |
|---|---|
| 0 | `codebase-analyst` |
| 1 | `qa-release` |
| 2 | `orchestrator`, `codebase-analyst` |
| 3 | `orchestrator`, `security-privacy`, `source-data` |
| 4 | `tv-keyboard`, `source-data`, `i18n-rtl` |
| 5 | `source-data` |
| 6 | `android-tv-ux`, `i18n-rtl`, `tv-keyboard` |
| 7 | `android-tv-ux`, `source-data`, `search-catalog` |
| 8 | `search-catalog`, `tv-keyboard` |
| 9 | `playback` |
| 10 | `qa-release` |
| 11 | `independent-reviewer` |
| 12 | `qa-release`, `security-privacy` |
| 13 | `orchestrator`, `playback`, `source-data`, `android-tv-ux`, `search-catalog`, `i18n-rtl`, `security-privacy`, `qa-release` |

Chaque agent doit recevoir :

- son périmètre ;
- ses entrées ;
- ses livrables ;
- ses interdictions ;
- ses tests ;
- sa condition de sortie.

Limiter les instructions à ce qui lui est propre ; ce fichier reste la source de vérité principale.

### 7.3 Fallback si custom agents indisponibles

Ne bloque pas le projet. L’agent principal doit jouer ces rôles successivement et inscrire chaque revue dans `IMPLEMENTATION_STATUS.md`.

Ne prétends pas avoir lancé des sous-agents si l’environnement ne le permet pas.

---

## 8. Workflow d’exécution obligatoire

### Phase 0 — Sauvegarde logique et inventaire

1. Lire toutes les instructions.
2. Capturer `git status` et les changements existants.
3. Inventorier l’arborescence avec une profondeur raisonnable.
4. Identifier JDK, Gradle wrapper, AGP, Kotlin, SDK et modules.
5. Rechercher TODO/FIXME/stubs/`NotImplementedError`/boutons sans action.
6. Rechercher packages, placeholders et noms exclus.
7. Rechercher secrets et mécanismes TLS dangereux sans afficher de valeur sensible.
8. Créer ou mettre à jour `IMPLEMENTATION_STATUS.md`.
9. Classer chaque zone en conserver/corriger/compléter/remplacer.
10. Inventorier ce que les décisions D1 à D19 remplacent ou complètent : menu latéral (`HomeScreen.kt`), listes de catégories latérales (`CategoryList`), champs de saisie reposant sur le clavier système (`TvTextField`), chaînes UI codées en dur, lecteur sans sélection de pistes ; relever ce que le pack Tayef a déjà intégré dans `app/src/main/res` et `Theme.kt` (3.12) ; relever aussi ce qui existe déjà pour D13 à D19 (progression de lecture, reprise, sortie, restauration d’état, actualisation, ordre des catégories Live).
11. Ne jamais ouvrir `%USERPROFILE%\.iptv-dev\dev-source.json` (2.2).

**Gate 0 : aucune réécriture structurelle avant ce diagnostic.**

### Phase 1 — Baseline reproductible

Si `gradlew` et `gradle/wrapper/gradle-wrapper.jar` sont absents, régénérer le wrapper avec la version de `gradle-wrapper.properties` (tâche `wrapper` ou IDE), sans modifier les versions du catalogue.

Exécuter avec le wrapper du dépôt, selon le système :

```shell
./gradlew tasks
./gradlew assembleDebug
./gradlew test
./gradlew lint
```

Sous Windows PowerShell :

```powershell
.\gradlew.bat tasks
.\gradlew.bat assembleDebug
.\gradlew.bat test
.\gradlew.bat lint
```

Adapter aux modules et variantes réellement présents. Enregistrer commandes, code de sortie et résumé. Distinguer erreurs préexistantes des régressions introduites.

**Gate 1 : le projet doit disposer d’une baseline documentée.** Si le build échoue, corriger d’abord les causes structurantes sans supprimer arbitrairement la base Claude.

### Phase 2 — Agents et plan de delta

1. Réutiliser ou créer les agents de la section 7.
2. Établir un backlog fondé uniquement sur les écarts constatés.
3. Ordonner les tâches par dépendances et risque.
4. Définir les tests associés à chaque tâche.
5. Ne pas créer de tâche « recréer l’application ».

**Gate 2 : le plan doit expliciter ce qui est conservé.**

### Phase 3 — Fondation et sécurité

Compléter seulement ce qui manque :

- configuration Gradle saine ;
- renommage vers `fr.swisaif.tayef` (2.1) ;
- architecture et DI ;
- credential store ;
- client réseau sûr et politique HTTP (6.2) ;
- source de test locale : lecture debug-only, `scripts/push-dev-source.ps1`, `dev-source.example.json` fictif (2.2) ;
- erreurs ;
- modèles et tests.

**Gate 3 : aucun flux fonctionnel ne doit exiger un secret en clair ou une source embarquée, et le build release ne contient pas le code de pré-remplissage de la source de test.**

### Phase 4 — Onboarding et démarrage

Finaliser verticalement :

- UI TV avec le clavier TV intégré et sa ligne de chiffres (3.9) ;
- validation ;
- connexion ;
- sauvegarde sécurisée ;
- navigation ;
- cache initial ;
- refresh de démarrage ;
- erreurs ;
- tests.

**Gate 4 : une source fictive simulée peut réussir ou échouer via fake ou mock ; aucune source réelle n’est nécessaire aux tests automatisés.**

### Phase 5 — Catalogue et cache

Finaliser :

- gateway ;
- parsing ;
- mappers ;
- Room ;
- catégories ;
- transaction de refresh ;
- cache dégradé ;
- date d’actualisation.

**Gate 5 : un échec de refresh ne détruit pas le dernier cache valide.**

### Phase 6 — Shell TV et langues

Finaliser :

- accueil à trois tuiles, barre supérieure, fil d’Ariane et bascule FR | العربية ; suppression du menu latéral (3.3) ;
- écrans Catégories, Sous-catégories et Résultats à cartes, avec hiérarchie dérivée, cartes virtuelles et niveaux sautés ;
- navigation Retour par niveau, focus et positions restaurés ;
- états (contenu, chargement, vide, erreur, hors ligne) ;
- extraction des chaînes en dur et ressources FR/AR ;
- RTL et bidi ;
- thème turquoise et accessibilité.

Tester les parcours au D-pad.

**Gate 6 : plus aucun menu latéral ; aucun écran essentiel ne dépend du tactile ; aucun piège de focus connu ne subsiste ; le parcours Accueil → catégorie → sous-catégorie → résultats → fiche fonctionne pour LIVE, SÉRIES et FILMS, en FR et en AR RTL.**

### Phase 7 — Direct, Films et Séries

Traiter chaque domaine comme une tranche verticale :

```text
Données → état → UI → détail → lecture → erreurs → tests
```

Réutiliser les composants existants corrects.

Spécificités : LIVE (hiérarchie dérivée, liste numérotée, EPG si fourni, zapping numérique) ; Films et Séries (affiches, tris, badge `ST AR`, priorité « sous-titrés arabe », fiches, reprise).

**Gate 7 : aucun bouton principal factice, aucun contenu inventé, hiérarchie de catégories dérivée sans invention et priorité « sous-titrés arabe » testée (3.3, 3.5).**

### Phase 8 — Recherche FR/AR

Finaliser :

- normalisation ;
- index ;
- score ;
- UI à résultats instantanés pendant la frappe ;
- clavier TV avec ligne de chiffres (3.9) ;
- tests de pertinence ;
- tests de performance.

**Gate 8 : les tests prouvent les correspondances exactes, préfixes, fragments et fautes simples en français et arabe, et les résultats s’affichent pendant la frappe sans nom exact.**

### Phase 9 — Player et sous-titres

Finaliser :

- Media3 ;
- lifecycle ;
- contrôles ;
- erreurs ;
- pistes ;
- préférence arabe ;
- choix utilisateur ;
- options du tableau 3.8 : niveau E d’abord, niveau A si faisable (panneaux, style des sous-titres, vitesse, format, épisodes, zapping numérique), avec la présentation minimaliste de 3.13 ; la reprise et la progression relèvent de la phase 13 (3.14).

**Gate 9 : absence de fuite de player, contrôle D-pad fonctionnel, comportement déterministe des sous-titres, toutes les options de niveau E fonctionnelles (hors reprise et progression, phase 13) ; les options de niveau A non faisables sont masquées et documentées.**

### Phase 10 — Qualité et performance

Exécuter et traiter :

- tests unitaires ;
- UI/instrumentation ciblée ;
- lint ;
- build debug ;
- build release non signé si pertinent ;
- inspection des permissions ;
- accessibilité ;
- grandes listes ;
- consommation mémoire ;
- erreurs/offline ;
- Baseline Profile/Macrobenchmark seulement si la base est stable.

Mesurer sur Xiaomi Box dès que l’appareil est disponible. Ne pas inventer de résultat matériel.

### Phase 11 — Revue indépendante

Faire exécuter ou jouer le rôle `independent-reviewer` :

- comparer exigences et code ;
- vérifier les chemins réels ;
- rechercher secret, source, logo, contenu ou marque tiers ;
- vérifier que l’APK release ne contient ni le code de pré-remplissage de la source de test, ni les noms abandonnés (« SWIVA », « Veillo », « Tayf »), ni URL ou identifiant réel ;
- rechercher trust-all et cleartext non maîtrisé ;
- rechercher stubs, TODO bloquants et fonctions simulées ;
- examiner tests trop faibles ou toujours verts ;
- vérifier que la documentation correspond au binaire ;
- vérifier que les affirmations du statut sont prouvées.

Corriger les défauts critiques ou élevés avant la clôture.

### Phase 12 — Préparation de publication

Préparer sans déclarer la publication prête :

- politique de confidentialité FR/AR ;
- conditions d’utilisation FR/AR ;
- politique de contenu ;
- licences tierces ;
- checklist Google Play/Android TV ;
- inventaire des placeholders ;
- besoins d’icône, bannière et captures détenues/licenciées.

La publication commerciale reste bloquée jusqu’à validation :

- du nom ;
- du package final ;
- de l’éditeur ;
- des contacts ;
- des URLs publiques ;
- des textes ;
- de Data Safety ;
- des règles Play actuelles ;
- de la signature de production ;
- des assets ;
- du test appareil ;
- de la revue juridique appropriée.

### Phase 13 — Évolution du lecteur et continuité de session (D13 à D19)

À exécuter sur une base où les phases 0 à 10 sont faites ou en cours ; la revue indépendante (phase 11) est rejouée sur ces changements. Réutiliser l’existant, ne compléter que ce qui manque.

1. **Auditer** : lire ce fichier, `.github/copilot-instructions.md`, les agents et les prompts (aucun skill de dépôt n’existe : ne pas en créer sans besoin) ; inspecter le code (`PlayerScreen.kt`, `SessionStore.kt`, `XtreamRepository.kt`, `AppNavHost.kt`, `MainActivity.kt`, écrans de résultats) et noter ce qui existe déjà pour D13 à D19.
2. **Mettre à jour** les documents, agents et prompts concernés, sans doublon ; présenter un plan court, puis implémenter sans attendre de validation supplémentaire, sauf blocage réel ou action destructive.
3. **Progression et « regardé » (3.14)** : `WatchedPolicy`, `ProgressRepository`, sauvegardes (périodique, pause, changement d’épisode, sortie du lecteur, arrière-plan), choix « Reprendre à … » / « Recommencer depuis le début », indicateurs sur les miniatures.
4. **Lecteur minimaliste (3.13)** : barre à quatre contrôles, masquage automatique, réaffichage à la télécommande, panneau « Audio et sous-titres › Autres réglages ».
5. **Sortie (3.15)** : Retour par niveau, fenêtre « Quitter Tayef ? » unique, Home non détourné, Menu distinct.
6. **Continuité (3.16) et absence longue (3.19)** : instantané de session, trois situations distinguées, repli sur le niveau valide, règle des 2 h avec horloge injectable.
7. **Actualisation (3.17)** : cache d’abord, une seule requête en vol, anti-rebond, forçage au démarrage à froid et après absence longue, échec réseau non bloquant, tri par ajouts récents.
8. **Ordre LIVE (3.18)** : `LiveCategoryRanking`, repère « Local ».
9. **Chaînes et RTL** : les chaînes de base existent dans `values/` et `values-ar/` (sortie, reprise, lecteur, actualisation, « Local ») ; compléter si besoin, arabe à faire relire.
10. **Vérifier** : tests (9.1, 9.2), compilation, lint ; rapport final (16) avec la checklist manuelle Xiaomi Box.
11. **Introduction de démarrage (3.20, D20)** : `SplashPolicy`, `StartupCoordinator`, `FullReload`, introduction, son et réglage « Son au démarrage » ; tests de la règle d’affichage, de l’audio (une seule lecture, libération) et du rechargement complet.

**Gate 13 : la progression survit à la fermeture, à l’arrière-plan et à la mort du processus ; « Reprendre à … » et « Recommencer depuis le début » sont proposés pour un contenu commencé ; les miniatures affichent coche ou barre ; la fenêtre « Quitter Tayef ? » est unique, avec « Annuler » en focus initial, et Home n’est pas détourné ; le contexte est restauré sans lecture automatique ; l’actualisation ne perd ni progression ni favoris ; une absence de 2 h ou plus relance l’Accueil avec actualisation forcée ; l’ordre LIVE est testé ; FR et AR RTL sont couverts ; l’introduction de démarrage (3.20) n’est jouée que pour un nouveau démarrage sans état restaurable ou un rechargement complet explicite, son son une seule fois et libéré à l’interruption ; aucune validation Xiaomi Box n’est annoncée sans appareil.**

---

## 9. Stratégie de tests

### 9.1 Tests unitaires minimaux

- normalisation URL ;
- mapping DTO → domaine → Room ;
- champs absents/malformés ;
- erreurs réseau ;
- refresh transactionnel ;
- déduplication/annulation ;
- chiffrement et suppression ;
- redaction ;
- normalisation française ;
- normalisation arabe ;
- classement fuzzy ;
- sélection de piste arabe ;
- repositories avec fakes ;
- reprise/favoris si implémentés ;
- détection et tri « sous-titrés arabe » (`ArabicSubtitleHints`), partition stable avec tri choisi ;
- hiérarchie de catégories dérivée (`parent_id`, préfixes, liste plate) sans sous-catégorie inventée ;
- date d’ajout relative et comparateur de tri récent (secondes, millisecondes, vide, non numérique, égalité) ;
- logique du clavier TV : dispositions, ligne de chiffres, variantes d’appui long, masquage du mot de passe ;
- recherche instantanée : debounce, annulation, tolérance aux fautes ;
- préférences de lecture et de sous-titres (style, vitesse, format) ;
- lecture du fichier de pré-remplissage de la source de test, avec fixtures `.invalid` uniquement ;
- `WatchedPolicy` : seuil (juste en dessous, égal, au-dessus), minimum de démarrage, durée inconnue ou nulle, fin de lecture, bornes de configuration ;
- `ProgressRepository` : clé `(sourceId, type, contentId)` (deux sources avec le même identifiant ne se mélangent pas ; un titre renommé garde sa progression), pas d’écriture si la lecture n’a pas démarré, écritures à la pause, à la sortie du lecteur, au changement d’épisode et à l’arrière-plan ;
- choix de reprise : jamais commencé → lecture directe ; commencé → « Reprendre à … » / « Recommencer depuis le début » ; regardé → depuis le début ; statut de la série distinct de la progression de ses épisodes (liste complète ou partielle) ;
- politique de sortie : Retour par niveau puis fenêtre unique à la racine, appuis répétés, focus initial « Annuler », Home non intercepté, Menu distinct ;
- `SessionSnapshot` : sérialisation sans secret, restauration après destruction du processus, sortie confirmée → Accueil, contenu disparu → niveau valide le plus proche ;
- `SessionPolicy` (horloge injectable) : 1 h 59 min 59 s → contexte restauré ; 2 h 00 min 00 s → Accueil et actualisation forcée ; horloge reculée ; horodatage absent ; processus détruit puis rouvert après 2 h ;
- politique d’actualisation : une seule requête en vol, anti-rebond de 60 s, forçage (démarrage à froid, Réessayer, absence longue), échec réseau sans perte du cache ni redirection vers la connexion, progression, favoris et statuts intacts après synchronisation ;
- `LiveCategoryRanking` : quatre groupes dans l’ordre, variantes FR / AR / EN, premier groupe gagnant, aucun doublon, noms et identifiants conservés, aucune catégorie inventée, motifs courts ambigus (« TN », « بين ») non déclenchés à tort, classement indépendant de la date ;
- comparateur « ajouts récents » : films (`added`) et séries (`added` puis `last_modified`), année de sortie ignorée, dates invalides ou futures en dernier ;
- introduction de démarrage (D20) : `SplashPolicy` (premier lancement, nouveau démarrage sans état, retour d’arrière-plan, restauration après destruction du processus, rechargement complet, actualisation automatique, nouvelle tentative réseau, recréation), `SplashTimeline` (reflet de 0,2 s à 0,9 s, aucune boucle, animations désactivées), `StartupCoordinator` (une seule lecture du son, libération à l’interruption par Home, aucune double navigation, son désactivé ou ressource absente), `FullReload` (absence de réseau, Réessayer, indicateur sobre), ressource `tayef_startup_v2.wav` unique dans `res/raw` et son énergie synchronisée avec le reflet, chaînes FR / AR et RTL.

### 9.2 Tests UI/instrumentation ciblés

- onboarding à la télécommande ;
- succès/échec de connexion simulé ;
- onboarding masqué après succès ;
- démarrage avec cache ;
- navigation principale ;
- focus initial/visible/restauré ;
- LTR/RTL ;
- états loading/vide/erreur/offline ;
- recherche ;
- commandes player ;
- accueil à trois tuiles sans menu latéral, barre supérieure, fil d’Ariane, bascule FR | العربية ;
- parcours catégorie → sous-catégorie → résultats, niveaux sautés, tri par pastille ;
- clavier TV : ligne de chiffres présente dans chaque disposition et chaque type de champ ;
- recherche : résultats pendant la frappe ;
- panneaux du lecteur (audio et sous-titres, vitesse, format, épisodes) et zapping numérique ;
- lecteur minimaliste : barre masquée par défaut, masquage après inactivité (horloge virtuelle), réaffichage par touche, aucune barre masquée tant qu’un panneau est ouvert ;
- reprise : fenêtre à deux actions, focus initial sur « Reprendre à … », Retour sans lancer la lecture ;
- miniatures : coche, fine barre, aucun indicateur ; rendu en RTL ;
- fenêtre « Quitter Tayef ? » : focus initial « Annuler », Retour, double appui ;
- restauration du focus et du défilement après retour d’arrière-plan et recréation de l’activité (`ActivityScenario.recreate()`) ; destruction du processus simulée par script (`adb shell am kill`) ou documentée comme manuelle ;
- français, arabe et RTL : nouveaux écrans, fenêtres et indicateurs, chaînes complètes ;
- suppression de la source.

### 9.3 Fixtures

Toutes les fixtures doivent être fictives. Utiliser des noms génériques et domaines `.invalid`.

Ne jamais recopier une capture utilisateur contenant des données sensibles dans les tests ou ressources.

### 9.4 Preuve

Un test « écrit » n’est pas un test « réussi ». Pour chaque suite, noter :

- commande ;
- environnement ;
- code de sortie ;
- nombre/résumé si disponible ;
- échecs restants ;
- vérifications manuelles non exécutées.

---

## 10. Performance et qualité TV

Analyser avant d’optimiser.

Cibles à mesurer, pas à inventer :

- temps de démarrage à froid ;
- temps vers premier contenu depuis cache ;
- temps vers première image vidéo ;
- fluidité de navigation de grands catalogues ;
- recompositions inutiles ;
- mémoire pendant lecture/zapping ;
- dropped frames ;
- chargement d’images ;
- taille du cache ;
- retour du player et restauration du focus.

Utiliser :

- listes paresseuses ;
- clés stables ;
- images dimensionnées ;
- pagination/chunking ;
- travail hors thread principal ;
- cache borné.

Éviter plusieurs instances de player actives sans justification.

---

## 11. Exigences légales et Store

Ce fichier ne constitue pas un avis juridique. Préparer les éléments, puis signaler les validations humaines nécessaires.

### 11.1 Règles produit et marketing

- vendre ou présenter le lecteur, jamais un accès à des contenus ;
- ne pas promettre des chaînes, films ou services tiers ;
- ne pas afficher de logos de diffuseurs dans les assets Store ;
- ne pas suggérer une affiliation ;
- n’utiliser que des captures fictives ou licenciées ;
- conserver les notices des bibliothèques, polices, icônes et assets.

### 11.2 Données

Les textes doivent refléter le comportement réel :

- stockage local ;
- réseau vers la source choisie ;
- SDK présents ;
- analytics éventuels ;
- conservation ;
- suppression.

Ne pas déclarer « aucune donnée collectée » sans audit du binaire, des SDK et du trafic.

### 11.3 Usage personnel

Le sideload sur Xiaomi Box simplifie la distribution mais n’annule pas :

- le droit d’auteur ;
- les conditions du fournisseur ;
- les bonnes pratiques de sécurité.

---

## 12. Fichiers de pilotage à maintenir

Réutiliser les fichiers existants équivalents. Créer seulement s’ils manquent :

```text
IMPLEMENTATION_STATUS.md
ARCHITECTURE_DECISIONS.md
TEST_REPORT.md
SECURITY_REVIEW.md
RELEASE_CHECKLIST.md
docs/tayef-baseline.md
docs/tayef-integration-report.md
```

`IMPLEMENTATION_STATUS.md` doit contenir :

- résumé exécutif ;
- état initial de la base Claude ;
- éléments conservés ;
- éléments corrigés ;
- éléments ajoutés ;
- commandes et codes de sortie ;
- tests réussis/échoués/non exécutés ;
- vérifications appareil ;
- risques connus ;
- placeholders ;
- blocages de publication ;
- prochaine action concrète.

Ne coche jamais une tâche uniquement parce qu’un fichier a été créé.

---

## 13. Conditions d’arrêt et questions humaines

Continuer de manière autonome pour les choix réversibles et techniquement déductibles.

Demander une décision seulement si elle change matériellement le produit et ne peut pas être résolue par l’inspection, par exemple :

- confirmation juridique du nom Tayef / طيف (disponibilité, marque, domaine, confusion avec l’app « Tayf - طيف للتبرعات العينية ») ; aucun nom de repli n’est défini ;
- politique de compatibilité HTTP en production ;
- analytics/publicité/paiement ;
- comportement de conservation d’historique lors de la suppression ;
- choix nécessitant de vrais accès privés ;
- signature et compte Store ;
- arbitrage entre deux comportements produit incompatibles.

Ne demander aucun vrai credential pour compiler ou tester. Construire des fakes/mocks et laisser la validation réelle à l’utilisateur sur son appareil.

Si un blocage externe apparaît, terminer toutes les tâches indépendantes puis le documenter précisément.

---

## 14. Critères de sortie technique

La beta privée est considérée techniquement prête seulement si les preuves disponibles confirment :

- build debug réussi ;
- tests unitaires réussis ;
- lint traité ou écarts justifiés ;
- aucune régression évidente de la base Claude ;
- onboarding sécurisé fonctionnel ;
- refresh à chaque cold start ;
- cache conservé en cas d’échec ;
- Direct, Films et Séries non factices ;
- recherche FR/AR approximative testée ;
- UI française/arabe RTL ;
- navigation D-pad complète ;
- aucun menu latéral : accueil à trois tuiles, barre supérieure, fil d’Ariane, bascule FR | العربية ;
- claviers TV avec ligne de chiffres sur toutes les dispositions ;
- recherche instantanée sans nom exact ;
- priorité « sous-titrés arabe » testée ;
- options de lecture de niveau E opérationnelles ;
- lecteur minimaliste : contrôles masqués après inactivité, réaffichés à la télécommande, barre à quatre contrôles ;
- progression durable (périodique, pause, sortie, arrière-plan), « Reprendre à … » / « Recommencer depuis le début », indicateurs sur les miniatures, seuil « regardé » documenté ;
- fenêtre « Quitter Tayef ? » (Annuler par défaut), Home non détourné ;
- contexte restauré après arrière-plan et destruction du processus, sans lecture automatique avec du son ;
- actualisation non bloquante à chaque ouverture, sans perte de progression ni de favoris ; absence de 2 h ou plus → Accueil et actualisation forcée ;
- ordre des catégories LIVE testé (3.18) ;
- code de pré-remplissage de la source de test absent du build release ;
- Media3 et sous-titres arabes disponibles correctement gérés ;
- suppression des données ;
- absence de vrais credentials et source embarquée ;
- absence de bypass TLS/DRM ;
- statut et rapport de tests à jour.

Les éléments suivants restent des contrôles manuels à déclarer comme tels s’ils ne sont pas réalisés :

- installation Xiaomi Box ;
- lisibilité sur écran 50 pouces ;
- navigation avec télécommande réelle ;
- lecture avec une source légalement autorisée ;
- formats vidéo/audio/sous-titres réels ;
- performance et stabilité longue durée ;
- checklist Xiaomi Box de la phase 13 (reprise, sortie, retour d’arrière-plan, absence de 2 h, lisibilité 50 pouces).

---

## 15. Critères de sortie commerciale

Ne jamais annoncer « prêt à publier » tant que l’un des éléments suivants manque :

- nom commercial **Tayef** / **طيف** validé juridiquement, sans similarité gênante avec des marques ou apps existantes, et différent des noms exclus ;
- namespace final `fr.swisaif.tayef` ;
- marque/similarités vérifiées dans les territoires visés ;
- identité de l’éditeur et contact ;
- politiques publiques relues ;
- Data Safety cohérente ;
- exigences Google Play actuelles vérifiées au moment de soumission ;
- signature de production ;
- AAB testé sur pistes internes/fermées ;
- icône, bannière et captures détenues/licenciées ;
- licences tierces complètes ;
- test matériel ;
- revue sécurité et juridique appropriée.

---

## 16. Rapport final attendu de Copilot

À la fin de chaque session substantielle, répondre avec ce format :

````markdown
# Résultat de la session

## Diagnostic de l’existant
- Éléments Claude conservés : ...
- Problèmes confirmés : ...

## Modifications réalisées
- ...

## Fonctionnalités implémentées
- ...

## Documents, agents et skills mis à jour
- `chemin` — raison

## Fichiers principaux modifiés
- `chemin` — raison

## Vérifications exécutées
| Commande | Code | Résultat |
|---|---:|---|

## Tests non exécutés
- ... — raison

## Risques et blocages
- ...

## Checklist manuelle Xiaomi Box
- [ ] ... (à cocher seulement après essai sur l’appareil)

## Prochaine étape exacte
- ...
````

Ne pas utiliser « terminé », « sécurisé », « conforme », « testé » ou « prêt » sans preuve correspondante.

---

## 17. Instruction de démarrage immédiat

Commence maintenant, sans réinitialiser le dépôt :

1. lis toutes les instructions et l’arborescence ;
2. inspecte la base préparée par Claude ;
3. capture la baseline Git/Gradle/tests ;
4. crée ou complète `IMPLEMENTATION_STATUS.md` ;
5. réutilise les agents de `.github/agents/` (section 7) sans doublons ;
6. établis un plan de delta qui cite explicitement les éléments conservés ;
7. exécute les phases dans l’ordre avec leurs gates ;
8. compile, teste, corrige et documente ;
9. termine par une revue indépendante et un rapport factuel ;
10. ne demande jamais de vrais identifiants Xtream et n’ouvre jamais le fichier de la source de test locale (2.2).

Évolution du lecteur et de la continuité de session (D13 à D19) : même démarche, avec la phase 13 (section 8) et le prompt `.github/prompts/evolution.prompt.md`.

**Rappel final : la mission est de terminer proprement l’application existante, pas de recommencer le projet.**
