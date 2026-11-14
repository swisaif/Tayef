# Checklist de validation à la télécommande — Xiaomi Box (focus et touches)

Périmètre : correctifs « télécommande et focus » (lecteur Direct, Films et Séries, Recherche).
À exécuter sur la Xiaomi Box avec une source autorisée de l'utilisateur ; ne rien noter ici de la source (ni URL, ni identifiant, ni nom de fournisseur).

Légende : ☐ à faire · ✅ conforme · ❌ non conforme (noter le cas exact : écran, touche, résultat observé).
Chaque ligne se joue en **français puis en arabe (RTL)** : bascule FR | العربية dans la barre supérieure.

> État au moment de l'écriture : **aucune ligne n'a été exécutée sur l'appareil** (appareil non accessible depuis le poste de développement). Les tests automatisés JVM ne remplacent pas cette checklist : ils ne couvrent ni le rendu, ni le timing réel de la télécommande, ni la touche Home.

## 0. Préparation

| ☐ | Étape |
|---|---|
| ☐ | Installer le build `debug` à jour (`adb connect <IP_TV>:5555`, puis Run depuis Android Studio). |
| ☐ | Vérifier que la télécommande n'est pas en mode souris/pointeur (D-pad, OK, Retour, Home, volume). |
| ☐ | Noter : modèle de télécommande, version Android, build de l'application. |

## 1. Direct — OK ouvre toujours la liste des chaînes

| ☐ | Cas | Attendu |
|---|---|---|
| ☐ | Ouvrir une chaîne depuis une sous-catégorie. Image seule affichée. Appuyer sur OK. | La liste des chaînes **de la sous-catégorie en cours** s'ouvre ; la lecture continue derrière. Le focus est sur la chaîne regardée. |
| ☐ | Appuyer sur ▶ (la bannière apparaît), puis sur OK. | La liste s'ouvre (la bannière ne retient pas OK). |
| ☐ | Dans la bannière, chercher un bouton lecture, pause ou arrêt. | **Aucun** : seulement le titre et un rappel des gestes. |
| ☐ | Liste ouverte : ▼ ▲. | Le focus parcourt les chaînes, sans changer la chaîne qui joue. |
| ☐ | Liste ouverte : OK sur une autre chaîne. | La chaîne se lance, la liste se ferme, **une seule** action (la liste ne se rouvre pas). |
| ☐ | Maintenir OK 2 s sur une chaîne de la liste. | Une seule sélection, la liste ne se rouvre pas. |
| ☐ | Image seule : maintenir OK 2 s. | La liste s'ouvre une seule fois, aucune chaîne n'est sélectionnée par le relâchement. |
| ☐ | Liste ouverte : Retour. | Seule la liste se ferme ; le lecteur reste ouvert ; OK la rouvre. |
| ☐ | Image seule : Retour. | Le lecteur se ferme (retour à la liste des chaînes de la catégorie). |
| ☐ | Image seule : ▲ ▼ (et CH+ CH− si présents). | Zapping de chaîne, sans ouvrir la liste. |
| ☐ | Image seule : ▶ puis ▶. | 1ʳᵉ fois : bannière ; 2ᵉ fois : « Audio et sous-titres ». |
| ☐ | Saisie d'un numéro (0–9) puis OK. | Le numéro est validé (la liste ne s'ouvre pas pendant la saisie). |
| ☐ | Aller sur Home, revenir dans l'application, appuyer sur OK. | Le direct reste en pause (jamais de lecture automatique) ; OK ouvre la liste ; choisir la chaîne en cours **reprend** la lecture. |

## 2. Films et Séries — paramètres vidéo

| ☐ | Cas | Attendu |
|---|---|---|
| ☐ | Lecture d'un film, contrôles masqués : OK. | Les contrôles apparaissent, focus sur **lecture/pause** ; le film n'est pas mis en pause par ce même appui. |
| ☐ | Contrôles visibles : OK sur lecture/pause. | Pause / reprise, une seule fois. |
| ☐ | ◀ ▶ depuis lecture/pause. | Le focus atteint les quatre contrôles : −10 s, lecture/pause, +30 s, Audio et sous-titres. |
| ☐ | Sur « Audio et sous-titres » : OK. | Le panneau s'ouvre **une seule fois** ; le focus est sur l'option active (ou la première disponible). |
| ☐ | Dans le panneau : Retour. | Le panneau se ferme ; le focus revient sur le bouton « Audio et sous-titres ». Répéter 5 fois de suite. |
| ☐ | Panneau › « Autres réglages » › Qualité vidéo (si la source annonce ≥ 2 hauteurs) › Retour › Retour. | Retour à la liste des réglages avec le focus sur la ligne « Qualité vidéo », puis fermeture et focus sur le bouton d'origine. Répéter 5 fois. |
| ☐ | Laisser un panneau ouvert 10 s sans toucher la télécommande. | Les contrôles ne se masquent pas, le panneau reste ouvert. |
| ☐ | Fermer le panneau, attendre 5 s. | Les contrôles se masquent ; ▲ ▼ ou OK les réaffichent ; plus aucun élément invisible ne réagit. |
| ☐ | Contrôles masqués puis réaffichés, puis ouvrir les paramètres. | Mêmes résultats que ci-dessus (focus, une seule ouverture). |
| ☐ | Série : « Épisode suivant » (carte) : OK / Retour. | La carte garde ses touches ; Retour l'annule et réaffiche les contrôles. |
| ☐ | Retour depuis l'arrière-plan (Home puis retour). | Contrôles affichés, en pause, focus sur le même bouton ; aucun son automatique. |

## 3. Recherche

| ☐ | Cas | Attendu |
|---|---|---|
| ☐ | Ouvrir Rechercher, saisir 2 lettres. | Le champ a le focus à l'ouverture ; les résultats arrivent pendant la frappe. |
| ☐ | Clavier système fermé (Retour), le focus étant sur le champ : ▼ puis ▲. | ▼ descend dans les résultats, ▲ remonte sur le champ : le champ ne retient jamais la télécommande. Même contrôle sur les champs de l'écran de connexion. |
| ☐ | Descendre dans les résultats, OK sur un film. | Un seul écran s'ouvre ; le focus est sur son bouton principal ; le clavier ne reste pas affiché derrière. |
| ☐ | Appuyer deux fois vite sur OK sur un résultat. | Un seul écran de fiche (Retour revient directement à la recherche). |
| ☐ | Retour. | Requête, résultats et défilement identiques ; focus **sur le résultat ouvert** (pas sur le champ) ; pas de clavier. |
| ☐ | ◀ ▶ ▲ ▼ OK Retour juste après le retour. | Tout répond immédiatement (aucun blocage). |
| ☐ | Ouvrir un autre résultat (film, série, chaîne). | Même comportement ; une chaîne lance la lecture. |
| ☐ | Laisser la fiche ouverte plus de 10 s, puis Retour. | Les résultats ne sont pas rechargés ni vidés ; le focus est restauré. |
| ☐ | Pendant la frappe, descendre vite dans les résultats. | Le focus ne saute pas ; la navigation n'est pas bloquée par les mises à jour. |

## 4. Touches système et robustesse

| ☐ | Cas | Attendu |
|---|---|---|
| ☐ | Home pendant un panneau ouvert, pendant la liste des chaînes, pendant la recherche. | Home n'est jamais intercepté. |
| ☐ | Volume + / − / muet dans tous les écrans ci-dessus. | Le volume système réagit toujours. |
| ☐ | Appui prolongé sur ▲ ▼ ◀ ▶ dans le lecteur et dans les listes. | Une seule action par appui dans le lecteur ; défilement continu normal dans les listes. |
| ☐ | Fenêtre « Quitter Tayef ? » (Retour depuis l'Accueil). | « Annuler » est focalisé ; les touches du lecteur ne la traversent pas. |

## 5. Favoris et historique — menu d'appui long (D21)

À dérouler en FR puis en AR (RTL). Les tests JVM n'utilisent que des événements synthétiques : **aucune ligne ci-dessous n'est prouvée tant qu'elle n'est pas cochée sur la Xiaomi Box**.

| ☐ | Cas | Attendu |
|---|---|---|
| ☐ | Accueil › « Continuer la lecture » : appui long sur OK sur une carte, sans relâcher. | Un seul menu compact « Retirer de l'historique » / « Ajouter aux favoris » (ou « Retirer des favoris ») / « Annuler » ; la première action a le focus ; la fiche ne s'ouvre pas, aucune lecture ne démarre. |
| ☐ | Maintenir OK 3 s, puis relâcher. | Un seul menu ; **aucune action activée au relâchement**. |
| ☐ | Fermer par « Annuler », puis par Retour. | Aucune modification ; le focus revient sur la carte d'origine ; **le premier appui court suivant sur OK ouvre la fiche** (aucun appui perdu : point à surveiller, ADR-18-01). |
| ☐ | « Retirer de l'historique » sur une carte au milieu de la rangée. | La carte disparaît aussitôt ; le focus passe à la carte **suivante** (pas au début) ; information « Retiré de l'historique · Annuler » pendant ~7 s. |
| ☐ | Dans les 7 s : ▼ jusqu'à « Annuler », OK. | L'entrée reparaît à sa place et reprend le focus. |
| ☐ | Rouvrir le film retiré. | « Reprendre à … » et la coche / barre sont intactes (progression et statut « regardé » conservés). |
| ☐ | Retirer la dernière carte de « Continuer la lecture ». | La rangée disparaît ; le focus retombe sur une tuile LIVE / SÉRIES / FILMS. |
| ☐ | Films › Reprendre : retirer toutes les entrées une à une. | « Votre historique est vide… » ; la liste reste « Reprendre » ; le focus est sur « Annuler » de l'information, sinon sur une puce de tri. |
| ☐ | Séries › Reprendre : retirer une série. | Seule l'entrée disparaît ; ouvrir la série : les épisodes gardent leurs indicateurs. |
| ☐ | Regarder 1 min d'un film retiré, revenir. | Il réapparaît dans l'historique. |
| ☐ | Retour au premier plan après 70 s (actualisation du catalogue). | Une entrée retirée ne réapparaît **pas** ; les favoris sont conservés. |
| ☐ | Films / Séries › résultats : appui long sur une affiche. | Menu « Ajouter aux favoris » ou « Retirer des favoris » / « Annuler » ; OK court ouvre la fiche ; le cœur apparaît sans masquer la coche, la barre ni `ST AR`. |
| ☐ | LIVE › chaînes d'une catégorie : OK court, appui long. | OK lance la chaîne ; l'appui long ouvre le menu (favori / Annuler). |
| ☐ | Lecteur LIVE : OK sur l'image. | La liste des chaînes s'ouvre **comme avant** (OK inchangé) ; appui long sur une chaîne de la liste : menu, la lecture continue derrière, aucune chaîne n'est lancée ; menu fermé : focus sur la chaîne d'origine. |
| ☐ | Recherche : appui long sur une chaîne, un film, une série. | Menu ; OK court inchangé ; le clavier ne revient pas ; focus restauré sur le résultat. |
| ☐ | Fiches film et série. | « Ajouter aux favoris » (cœur vide) ↔ « Retirer des favoris » (cœur plein) aussitôt ; la liste d'origine est à jour au retour. |
| ☐ | Série : mettre la série en favori puis ouvrir un épisode. | Seule la série est favorite ; les épisodes n'ont pas de cœur. |
| ☐ | Quitter l'application (« Quitter Tayef ? ») puis la rouvrir. | Favoris et retraits d'historique conservés. |
| ☐ | Réglages › « Effacer la progression ». | L'historique est vide ; les favoris sont conservés. |
| ☐ | Arabe (RTL) : menu, information « Annuler », état vide. | Textes arabes (à faire relire) ; le cœur est dans le coin de fin (à gauche) ; ordre des actions lisible. |

## 6. Navigation par grands groupes, recherche locale, thème (D22) — **non exécutée sur la Xiaomi Box**

À dérouler en FR puis en AR (RTL), idéalement avec le build `optimized` (R8) **et** `debug` pour comparer. Les tests JVM ne prouvent ni le rendu, ni le timing de la télécommande, ni les mesures ci-dessous.

| ☐ | Cas | Attendu |
|---|---|---|
| ☐ | Premier lancement après mise à jour (base v1 déjà remplie). | L'application s'ouvre sans nouvelle connexion ; le catalogue existant est lisible tout de suite (migration 1 → 2) ; aucune perte de favoris, d'historique, de progression. |
| ☐ | Accueil › tuile **SÉRIES**, puis **FILMS**. | SÉRIES : raccourci « Séries » sélectionné ; FILMS : « Aflem 3arabi / أفلام عربية » sélectionné (à défaut « Autres catégories ») ; les trois raccourcis côte à côte, dans cet ordre ; contenus affichés directement (aucun dossier). |
| ☐ | Accueil › tuile **SÉRIES** (puis **FILMS**, puis **DIRECT**), sans toucher à la télécommande. | Le curseur est sur la **carte centrale du carrousel** (contour turquoise), jamais sur « Rechercher » / « Réglages » (#47). |
| ☐ | Carrousel › ◀ ▶ puis OK sur une carte **autre** que celle affichée à l'ouverture, sans rien toucher ensuite. | Le curseur est sur la **première affiche** (ou chaîne) du groupe dès qu'elle est affichée, jamais sur « Rechercher » ; groupe vide : sur « Filtres ». Appuyer sur ▲ pendant le chargement : le curseur reste là où on l'a mis (#47). |
| ☐ | Contenus › Retour. | Le carrousel reprend le curseur, sur la même carte (#47). |
| ☐ | ◀ ▶ entre les raccourcis, OK. | Le groupe change sans nouvel écran, sans écran de chargement du catalogue entier ; le focus reste sur le raccourci ; ▼ descend vers la barre puis la grille. |
| ☐ | Séries › Filtres : langue « Anglais / International », plateforme « Netflix ». | Les deux filtres se combinent ; la pastille indique « Filtres (2) » ; les filtres actifs sont visibles ; « Réinitialiser » les efface ; **aucun téléchargement** (le bandeau d'actualisation n'apparaît pas). |
| ☐ | Autres catégories › Filtres › liste des catégories. | Liste recherchable (nom d'origine + effectif) ; choisir une catégorie filtre la grille ; Retour ferme le panneau et le focus revient sur « Filtres ». |
| ☐ | Défiler une grande grille (≥ 5 000 contenus) rapidement. | Fluide, pas de saut de focus, emplacements gris pour les pages en cours de chargement ; noter la fluidité (images/s ressentie). |
| ☐ | Ouvrir une fiche, Retour. | Même groupe, mêmes filtres, **même défilement et même affiche focalisée**. |
| ☐ | Kill du processus (`am kill`) puis relance. | Même groupe et mêmes filtres restaurés (moins de 2 h) ; aucun splash personnalisé ; aucune lecture. |
| ☐ | Direct : groupes dans l'ordre Tunisie / Maghreb, beIN Sports, Sport et événements, Actualités et généralistes, Cinéma et divertissement, Documentaires et jeunesse, Toutes les chaînes. | Seuls les groupes non vides sont affichés ; « Toutes les chaînes » contient aussi les non classées ; chaînes tunisiennes en premier dans le premier groupe. |
| ☐ | Direct › une chaîne avec « N versions » : ▶ puis OK, choisir une version. | La liste des versions affiche les noms d'origine ; OK lance la version choisie ; une chaîne sans version n'a pas de bouton. |
| ☐ | Direct › OK sur une chaîne, puis zapping dans le lecteur. | La liste du lecteur contient les chaînes déjà chargées de la liste affichée (≤ 400) ; la chaîne lancée devient « Récentes ». |
| ☐ | Barre : **Rechercher** depuis un groupe, saisir « inter » (ou un mot arabe). | Résultats sans attendre le réseau ; périmètre « Dans : <groupe> » ou « Tout le catalogue » au choix, affiché ; message discret si le catalogue local est incomplet ; une saisie d'une lettre ne lance rien. |
| ☐ | Saisir très vite, effacer, ressaisir. | Aucune ancienne réponse ne remplace la recherche courante ; pas de blocage. |
| ☐ | Ouvrir un résultat, Retour. | Requête, périmètre, défilement et focus restaurés ; le clavier ne capture plus les touches. |
| ☐ | Mode avion au démarrage, puis ouvrir Films, Séries, Direct. | Le cache s'affiche ; l'échec d'une section n'empêche pas les autres ; bandeau d'échec discret + « Réessayer » ne relançant **que** la section concernée. |
| ☐ | Lisibilité à 3 m, FR puis AR : titres, métadonnées, filtres, panneau, dialogues. | **Aucun texte noir sur fond bleu sombre** ; texte principal blanc cassé, secondaire gris-bleu ; texte sombre seulement sur les boutons turquoise ; focus = contour turquoise visible sur chaque élément. |
| ☐ | Mesures (noter) : délai entre l'ouverture et la première interaction ; premier affichage d'un groupe ; mémoire (`adb shell dumpsys meminfo fr.swisaif.tayef` après avoir parcouru Films) ; fluidité du défilement. | Valeurs à reporter dans `TEST_REPORT.md` (« Mesures sur Xiaomi Box ») ; **aucune valeur n'est écrite avant d'être relevée**. |

## 7. Fiches, recherches récentes, séries en cours et Watch Next (D23) — **non exécutée sur la Xiaomi Box**

À faire en français puis en arabe (RTL). Rien ici n'a été vu sur un appareil ni sur un lanceur réel.

| ☐ | Cas | Attendu |
|---|---|---|
| ☐ | Rechercher un film, OK sur un résultat (fiche), **mode avion activé avant l'ouverture**. | La fiche s'affiche tout de suite avec « Ajouter aux favoris » (cœur vide) ; le focus est sur « Lire le film » (extension connue) ou sur « Ajouter aux favoris » ; le message « Fiche détaillée indisponible… » apparaît discrètement. |
| ☐ | OK sur « Ajouter aux favoris » (hors connexion), Retour, retrouver ce film par la recherche, le catalogue, Accueil › Favoris. | Le libellé devient « Retirer des favoris » (cœur plein) sur la fiche ; la carte porte le cœur partout ; une seule entrée dans Favoris. |
| ☐ | Même essai sur une **série** ouverte depuis la recherche, réseau coupé. | La fiche et l'action Favoris sont là ; la zone des épisodes affiche l'erreur et « Réessayer » ; Favoris reste utilisable. |
| ☐ | Recherche : saisir « mat », ne rien valider, Retour, rouvrir la recherche, champ vide. | **Aucune** recherche récente n'a été enregistrée par la frappe seule. |
| ☐ | Saisir « matrix », touche « Rechercher » du clavier (ou OK sur un résultat), revenir, champ vide. | « Recherches récentes » liste « matrix » en tête ; au plus 6 lignes, la plus récente d'abord ; un doublon (« MATRIX ») remonte en tête. |
| ☐ | Champ vide : ▼ sur la première ligne, OK. | La recherche est relancée (le champ reprend le texte, les résultats arrivent). |
| ☐ | ▶ sur une ligne puis OK sur ✕ ; puis « Effacer l'historique ». | La ligne disparaît et le focus passe à la voisine ; « Effacer » vide la liste et le focus revient au champ. En arabe : ✕ à gauche, ◀ remplace ▶. |
| ☐ | Fermer l'application (Quitter), la relancer, ouvrir la recherche. | Les recherches récentes sont toujours là ; après « supprimer la source », elles ont disparu. |
| ☐ | Série : regarder un épisode plus de 30 s, **quitter le lecteur**, retourner à l'Accueil. | La carte « Continuer la lecture » existe, avec « S1 É3 · Reprendre à … » ; une seule carte pour la série. |
| ☐ | Laisser un épisode se terminer (ou aller à la fin) avec le suivant en lecture automatique, quitter dans les 30 premières secondes de l'épisode suivant. | La carte indique « S1 É4 · Épisode suivant » (sans barre ni coche) ; la fiche série propose « Reprendre S1 É4 ». |
| ☐ | Dernier épisode de la série terminé. | La série quitte « Continuer la lecture » (aucun épisode suivant inventé). |
| ☐ | Retirer la carte par appui long › « Retirer de l'historique », revenir de la lecture sans regarder de nouveau. | La carte ne revient pas ; elle reparaît seulement après une nouvelle lecture. |
| ☐ | **Watch Next** : lire un film 10 min puis Home (touche Accueil de la télécommande). | Une carte Tayef (film, barre de progression) apparaît dans « Continuer à regarder » de l'accueil Android TV (peut demander quelques secondes) ; **noter si elle apparaît et sa position** : l'affichage dépend du lanceur. |
| ☐ | Série : mêmes actions avec un épisode commencé, puis terminé. | La carte indique l'épisode (saison, épisode) ; après la fin, la carte « Suivant » remplace la précédente ; une seule carte par série, jamais de doublon. |
| ☐ | Sélectionner la carte Watch Next, **application fermée** (démarrage à froid). | Aucune introduction animée ; le film ou l'épisode démarre à la dernière position ; Retour mène à l'Accueil de Tayef. |
| ☐ | Sélectionner la carte, **application ouverte** sur une autre section. | Pas de second exemplaire ni de second lecteur ; la lecture démarre à la bonne position ; Retour revient à l'écran précédent. |
| ☐ | Retirer la carte depuis le lanceur (menu de la carte), puis ouvrir et fermer Tayef sans rien lire. | La carte ne revient pas ; elle revient après une lecture ultérieure. **Noter le comportement observé** (limite connue : seul le cas « ligne supprimée » est géré). |
| ☐ | Terminer le film. | Sa carte disparaît de l'accueil système. |
| ☐ | Supprimer la source (Réglages), regarder l'accueil système. | Plus aucune carte Tayef ; une ancienne carte encore affichée ouvre un message « Contenu indisponible ». |
| ☐ | Carte Watch Next sélectionnée alors que la source est déconnectée (connexion demandée). | L'écran de connexion s'ouvre avec le message ; après connexion à la même source, le contenu demandé démarre. |
| ☐ | Vérifier qu'aucune carte ne contient d'identifiant (appui long sur la carte › infos du lanceur si disponible) et lancer `adb shell dumpsys content` / `adb shell content query --uri content://android.media.tv/watch_next_program` (poste de développement). | Seuls titre, affiche, durée, position, lien `tayef://resume/<32 caractères hexadécimaux>` ; **ni utilisateur, ni mot de passe, ni URL de flux**. |
| ☐ | `adb shell dumpsys package fr.swisaif.tayef \| findstr WRITE_EPG_DATA`, et noter si une fenêtre de permission est apparue au premier lancement avec une source. | **Noter** si la permission est accordée (à l'installation ou après la fenêtre, demandée une seule fois) : sinon la publication reste inactive, sans plantage ni message. |

## 8. Résultat

| Champ | Valeur |
|---|---|
| Date et appareil | |
| Build | |
| Lignes ✅ / ❌ | |
| Anomalies (écran, touche, observé) | |


