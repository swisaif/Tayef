# Spécification d'interface Tayef v3 — mesures extraites des maquettes (canevas 1920 × 1080)

Sources : `docs/design/tayef-pack-v3.0.0/references/*.png` (8 maquettes 1080p), planche du propriétaire `docs/design/tayef-pack-v3.0.0/Designer (2).png` (10 écrans, 1536 × 1024), jetons `design-tokens/tayef_tokens.json`, `docs/DESIGN_SYSTEM.md`, `docs/STATE_AND_PLAYER_CONTRACT.md`.
Méthode : OCR Windows local et sondes de pixels (`scripts/design/analyze-reference.ps1`, `scripts/design/probe-reference.ps1`), sans réseau. Les fichiers `*.analysis.txt` de ce dossier contiennent les textes (mot@x,y,largeur×hauteur) et les rectangles bruts. Tous les nombres ci-dessous sont des pixels du canevas 1920 × 1080 de la maquette. La maquette ne se lit qu'en image : cette spécification est la lecture chiffrée de ces images, à confirmer par capture d'écran sur l'appareil (§ 8).

## 1. Règle d'échelle (décisive)

La maquette est dessinée à **1 px = 1 dp = 1 sp** sur 1920 × 1080 (marge latérale 64, corps 20, petits textes 18, titres 32–46 : ce sont exactement les jetons v3 « en dp »). La Xiaomi Box (3840 × 2160 physique, taille forcée 1920 × 1080, densité 320) affiche en réalité 960 × 540 dp : sans correction, tout serait deux fois trop grand par rapport à la maquette.

Décision : **un canevas de conception** `TayefDesignCanvas` (thème) fournit `LocalDensity` avec `density = largeurÉcranPx / 1920` (1,0 en 1080p ; 0,667 en 720p ; 2,0 en 4K natif), en conservant le `fontScale` système. Chaque écran refait selon la maquette est enveloppé dans ce canevas ; les écrans non refaits gardent la densité système tant qu'ils ne sont pas migrés (jamais de mélange d'échelles à l'intérieur d'un même écran). Les valeurs ci-dessous s'écrivent alors directement en `dp` / `sp`.
Règle de lisibilité : les micro-textes de la maquette (≈ 11 px) sont portés au minimum du jeton (`label` 18 sp) ; aucun texte courant sous 18 sp.

## 2. Jetons v3 (à appliquer en remplacement de la palette v2)

| Rôle | Valeur | Usage mesuré |
|---|---|---|
| Fond | `#090F1D`, dégradé diagonal vers `#0D1628` (haut-gauche → bas-droite, la moitié droite et le bas sont plus clairs) | arrière-plan de tous les écrans (`tayef_bg_gradient`) |
| Surface | `#172238` | tuiles, cartes de sous-catégorie, puces, panneaux, boîtes de dialogue |
| Surface relevée | `#202E49` | bouton secondaire, ligne sélectionnée d'une liste |
| Zone de texte de carte | `#111A2A` / `#0C1324` | bas des cartes de contenu |
| Bordure de repos | `#33445E`, 2 px (puces, cartes de sous-catégorie) | |
| Texte principal | `#F4F7FB` | titres, noms |
| Texte secondaire | `#B8C4D6` | sous-titres, méta |
| Texte discret | `#93A4BC` | fil d'Ariane, indications |
| Piste de progression | `#405067`, remplissage `#37E2CF`, 6 px de haut | cartes de contenu |
| Turquoise (focus, action) | `#37E2CF` ; doux `#8AF5E9` | focus, bouton primaire, LIVE |
| Violet | `#9580FF` ; profond `#6C4DFF` | SÉRIES |
| Vert (succès) | `#5BE7A9` | **FILMS** (bordure et icône de la tuile) |
| Corail / ambre | `#FF6B7A` / `#FFC766` | danger / avertissement, jamais comme couleur de section |
| Voile | `#B3090F1D` | lecteur, fenêtres modales |

Typographie (sans-serif système, Inter / Noto Sans Arabic seulement si les fontes OFL sont déjà dans le dépôt ; jamais d'espacement de lettres en arabe) : display 46/54 semi-gras, headline 32/40, title 24/32, body 20/28, label 18/24. Mesures : titre d'écran « Ajouts récents » ≈ 46 ; titre de tuile (LIVE, SÉRIES, FILMS) capitale de 29 px ⇒ ≈ 40 ; titre de rangée (« Continuer la lecture ») ≈ 32 semi-gras ; nom de carte ≈ 20 semi-gras ; sous-titres et méta 18–20.
Rayons : petit 8, moyen 14, grand 20, pastille 999. Espacements : grille de 8.
Zone sûre : 64 horizontal, 40 vertical.
Focus (jetons) : contour turquoise 3, échelle 1,055, halo 24 %, 140 ms ; **focus, sélection et média actif sont trois états distincts**. Dans la maquette, l'élément focalisé a un contour turquoise de 5 px dans les mêmes limites (tuile 541 × 236, carte 247 × 371 identiques focalisées ou non) : conserver le contour de 3 (+ halo) et l'échelle 1,055 des jetons.

## 3. Composants mesurés

**Barre supérieure** (identique sur tous les écrans de navigation) : logo hexagonal v3 (`tayef_logo_symbol`) 46 × 52 à x = 64–70, y ≈ 50–102 ; nom « Tayef » (semi-gras ≈ 36, blanc cassé) à x = 140, ligne de base ≈ y 100 ; à droite, **deux actions texte** « Recherche » (x ≈ 1590, y 72, 20 sp, `#B8C4D6`, icône loupe à gauche) et « Réglages » (x ≈ 1721, y 71, icône engrenage), sans pastille ni bordure au repos. Sur les écrans profonds, le fil d'Ariane (`Films / Science-fiction`, 20 sp, `#93A4BC`, séparateur « / ») est à y ≈ 164, x = 64. La bascule FR | العربية vient s'ajouter à droite des deux actions (décision D11) ; l'horloge de la planche n'est pas reprise (pas d'horloge permanente).

**Tuile d'accueil** : 541 × 236 (bordure comprise), rayon ≈ 20, fond `#172238`, bordure de 2 px dans la couleur de la section au repos (LIVE `#37E2CF`, SÉRIES `#9580FF`, FILMS `#5BE7A9`) ; focalisée : bordure turquoise de 5 px. Titre à x = tuile + 39, y = 344 (ligne haute) ; sous-titre à y = 395 (`#B8C4D6`, ≈ 22) ; **icône de section 71 × 71** dans la couleur de la section, en haut à droite (x ≈ 495–566, y 300–370). Pas de barre d'accent latérale. Tuiles aux x = 64, 654, 1244 (pas 590, intervalle 50), y = 245.

**Carte de contenu** (rangées « Continuer la lecture », « Ajouts récents », résultats) : 247 × 371 (y 390–761 sur la maquette « catalogue »), pas horizontal 285 (intervalle 38). Haut : visuel de la source (repli : `tayef_placeholder_poster`) sur ≈ 316 de haut ; bas (≈ 55) : titre (≈ 20 semi-gras, y +53) puis méta « 2026 • 4K » (18, `#B8C4D6`) puis barre de progression 6 px (`#405067`, remplie `#37E2CF`) pour un contenu commencé ; coche `ic_tayef_watched` pour un contenu vu. Pas de visuels de la maquette (formes abstraites) dans l'application.

**Puce** (filtre) : pastille hauteur 47–51, bordure 3 `#33445E`, fond `#172238`, texte 20 ; **sélectionnée : fond turquoise `#37E2CF`, texte `#090F1D`** (x = 64, w = 93 pour « Tous »), intervalle 15.

**Carte de sous-catégorie** : 391 × 126 (bordure 2 `#33445E` comprise), fond `#172238`, titre `#F4F7FB` ≈ 24 à x + 24, icône à gauche ; x = 64, 494, 924, 1354 (pas 430), y = 880. Titre de section « Sous-catégories » (32 semi-gras) à y ≈ 829.

**Bouton primaire** : fond `#37E2CF`, texte `#090F1D`, hauteur 82–86 ; **secondaire** : fond `#202E49`, texte `#F4F7FB` ; coins 14–20.

**Panneau / boîte de dialogue** : fond `#172238`, rayon ≈ 24, centrée sur l'écran.

**Ligne de liste de chaînes** : 624 × 107, fond `#172238` ; la chaîne en cours a bord turquoise ; la ligne focalisée est en surface relevée `#202E49` avec contour turquoise ; logo de chaîne 60 × 60 à gauche, nom (≈ 24 semi-gras) et état (« En cours » / « Direct », 18, `#B8C4D6`) à x = 153.

## 4. Écrans

### 01 Splash (`01_splash`)
Fond `#090F1D` (dégradé), logo hexagonal 216 × 260 centré (x ≈ 852–1068, y ≈ 260–520) avec reflet blanc/turquoise masqué par la forme ; « Tayef » (74 px de haut de texte, ≈ 72 sp) à y = 579 centré ; signature « Votre écran, votre univers. » (≈ 24) à y = 768 ; crédit « Créé par Saif Souilmi » (≈ 18, `#93A4BC`) à y = 1006 centré. Déjà couvert par D20 (`SplashScreen`) : ajuster couleurs et logo, ne pas changer la logique.

### 02 Accueil FR / 03 Accueil AR RTL
Barre supérieure (§ 3). Titre = signature « Votre écran, votre univers. » : x = 64, y ≈ 190, ≈ 40 semi-gras, `#F4F7FB`. Trois tuiles (§ 3) y = 245 : **LIVE** (« En direct »), **SÉRIES** (« Épisodes récents »), **FILMS** (« Nouveautés ») ; focus initial = dernière section utilisée, sinon LIVE. Rangée **« Continuer la lecture »** : titre x = 64, y = 575 ; cartes de contenu 247 × 371 à partir de y = 630, pas 285, avec barre de progression ; affichée seulement si des contenus sont commencés ; elle se remplit **au fur et à mesure** (jamais de blocage de l'écran). En RTL : tout est en miroir (tuiles aux x = 138, 728, 1318 ; LIVE à droite ; textes alignés à droite) ; le logo n'est jamais retourné.
Les sous-titres de tuile de cette maquette (« En direct », « Épisodes récents », « Nouveautés ») remplacent ceux de la planche (« Vos chaînes en direct »…). Aucun compteur ni contenu inventé.

### 04 Catalogue / résultats (`04_catalog_categories_results`)
Barre supérieure ; fil d'Ariane `Films / Science-fiction` (y 164) ; titre « Ajouts récents » (46 semi-gras, x = 64, y 220) ; rangée de puces (y 285 : Tous · Nouveautés · Action · Drame · Famille, la première sélectionnée) ; rangée de cartes de contenu (y 390 → 761, 6 visibles, focus sur la deuxième dans la maquette) ; titre « Sous-catégories » (y 829) puis 4 cartes de sous-catégorie (y 880). Le parcours produit reste Accueil → Catégories → Sous-catégories (si la source en expose, jamais inventées) → Résultats triés par ajouts récents (date absente en fin, puis titre normalisé, puis identifiant stable). Les écrans « Catégories » et « Sous-catégories » prennent la forme de **grandes cartes plein cadre sur 3 colonnes** de la planche (« 04 Films · Catégories », « 05 Films arabes · Sous-catégories ») avec les composants de § 3 ; l'écran « Résultats » suit la maquette 04. **Aucune liste latérale** ; **aucun menu latéral**.

### 05 Live — panneau de chaînes (`05_live_player_channel_panel`)
Plein écran vidéo ; panneau gauche 624 de large (x 41), titre « Chaînes — Actualités » (24 semi-gras) à y = 74, lignes 624 × 107 au pas de 135 (y = 136, 271, 406, 541, 676, 811), chaîne en cours (« Tayef News — En cours ») et chaîne focalisée distinctes ; aide en bas à droite « OK  Liste des chaînes » (x = 1649, y = 1008, 18, `#B8C4D6`). OK ouvre les chaînes de la sous-catégorie active ; OK sur une autre chaîne commute et ferme ; Retour ferme seulement le panneau.

### 06 Lecteur VOD + qualité (`06_vod_player_quality`)
Voile dégradé sur les 360 px du bas ; titre du contenu (≈ 32 semi-gras) à x = 65, y = 781 ; piste de lecture turquoise à y ≈ 860 ; **quatre boutons** 149 × 74 (x = 65, 235, 405, 574 ; y = 931) : Pause (icône + libellé), Audio, Sous-titres (CC), Qualité (4K) ; le bouton focalisé est plein turquoise. Panneau « Qualité » à droite (x ≈ 1339, largeur 483, titre « Qualité » 28 à y = 209) : « Automatique — Recommandé » (ligne sélectionnée `#20364A`, 479 × 63, y = 258), puis 2160p, 1080p, 720p « Disponible » (lignes 483 × 67 au pas de 88). **Uniquement les qualités réellement annoncées** ; flux unique : « Qualité unique » ; changement sans perdre position, pause/lecture ni pistes compatibles.

### 07 Reprise (`07_resume_dialog`)
Fenêtre 936 × ≈ 580 centrée (x ≈ 492, y ≈ 260), fond `#172238`. Titre « Reprendre la lecture ? » (≈ 40, x = 712, y = 334) ; titre du contenu et méta (≈ 22, y = 411) ; **bouton primaire** « ▶ Reprendre à 42:18 » 701 × 81 à x = 610, y = 515, focus initial ; **bouton secondaire** « Recommencer depuis le début » 697 × 77 à x = 612, y = 627.

### 08 Sortie (`08_exit_confirmation`)
Fond voilé ; fenêtre 897 × 437 à x = 512, y = 322 ; titre « Quitter Tayef ? » (≈ 40, y = 394) centré ; message « Votre navigation et votre progression seront conservées. » (≈ 22, y = 467) centré ; boutons : **Annuler** (primaire turquoise 331 × 86, x = 610, y = 590, **focus initial**) et **Quitter** (secondaire 327 × 82, x = 982, y = 592). Retour = Annuler.

## 5. Textes (FR / AR) du pack (`android-resource-overlay/.../strings.xml`)
`app_name` Tayef / طيف ; `brand_bilingual` ; `splash_tagline` « Votre écran, votre univers. » / « شاشتك، عالمك. » ; `created_by` « Créé par Saif Souilmi » / « من إنشاء سيف السويلمي » ; `nav_live/series/movies` ; `recent_additions` « Ajouts récents » / « أضيف حديثًا » ; `categories` ; `subcategories` ; `continue_watching` « Continuer la lecture » / « متابعة المشاهدة » ; `resume_at` ; `restart_from_beginning` ; `watched` « Vu » ; `in_progress` « En cours » ; `player_quality` ; `quality_auto` ; `quality_single` « Qualité unique » ; `audio` ; `subtitles` ; `live_channels` « Chaînes — %1$s » ; `current_channel` ; `startup_sound` ; `exit_title` ; `exit_message` ; `cancel` ; `exit` ; `retry` ; `search` ; `settings` ; `favorites`. Les chaînes déjà présentes dans l'application avec la même clé ne sont pas écrasées ; les nouvelles clés sont ajoutées en FR et en AR (arabe à faire relire).

## 6. Écarts constatés et décisions

| Sujet | Constat | Décision |
|---|---|---|
| Logo | le pack v3 apporte le symbole hexagonal (`tayef_logo_symbol`) ; l'application porte le « T » provisoire (D12) | adopter le symbole v3 (icône du lanceur, bannière, splash, barre supérieure) ; conserver l'ancien « T » hors du build |
| Palette | v3 (`#090F1D` / `#37E2CF` / `#9580FF`) ≠ v2 (`#07111F` / `#27E1C1` / `#8B5CF6`) | v3 retenue (c'est la palette de la planche du propriétaire) |
| Échelle | maquette 1 px = 1 dp ; appareil 2 px = 1 dp | `TayefDesignCanvas` (§ 1) |
| Focus | maquette : contour 5 px sans échelle ; jetons : 3 + échelle 1,055 | jetons |
| Son de démarrage | le `tayef_startup_v2.wav` du pack (326 384 octets, 1,85 s) diffère de celui de l'application (355 244 octets, D20, déjà synchronisé et testé) | ne pas écraser le fichier fonctionnel ; consigner la différence (empreintes) et laisser le choix au propriétaire |
| Menu latéral | la planche n'en contient aucun ; l'application a un `ModalNavigationDrawer` et des listes latérales (`CategoryList`) | supprimés (D2/D3) |
| Titre d'accueil | v2 « Que voulez-vous regarder ? », planche « Que souhaitez-vous regarder ? », v3 signature | v3 (signature) ; ne pas mélanger |
| Horloge | présente sur la planche, absente des maquettes v3 | non reprise |

## 7. Ce qui n'est pas dans les maquettes
Recherche, Réglages, Favoris, fiches film/série, connexion, clavier TV : aucune maquette. Les construire avec les composants et jetons ci-dessus (même canevas), sans inventer de nouvelle identité.

## 8. Vérification (sans prétendre à l'exactitude pixel)
1. Capturer l'écran de l'appareil : `adb -s <appareil> exec-out screencap -p > capture.png` (jamais l'écran de connexion ni Compte ; supprimer la capture après analyse ; ne rien committer).
2. `scripts/design/analyze-reference.ps1 -Path capture.png` puis comparer textes, positions (tolérance ±8 px à 1080p) et rectangles avec les fichiers `*.analysis.txt` de la maquette correspondante.
3. Comparer aussi à 1280 × 720 (`adb shell wm size 1280x720`, puis `wm size reset` **immédiatement après**) : les proportions doivent rester identiques (canevas).
4. Écarts relevés et justifiés dans `IMPLEMENTATION_STATUS.md` ; ce qui n'a pas pu être capturé est déclaré « non exécuté ».

