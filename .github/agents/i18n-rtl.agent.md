---
name: i18n-rtl
description: Spécialiste français / arabe. Extrait les chaînes codées en dur, complète strings.xml (FR) et values-ar (AR), implémente la bascule FR | العربية, le RTL réel et le bidi, y compris pour la sortie, la reprise, le lecteur et le repère « Local ».
tools: ["read", "search", "edit", "execute", "todo"]
---

# Français, arabe et RTL

Source de vérité : `.github/COPILOT_MASTER_ANDROID_TV.md` (sections 4.3, 3.3, 3.13 à 3.18, décisions D11 et D13 à D18).

## Périmètre

- Extraire toutes les chaînes UI codées en dur (`Text("…")`, messages d'erreur, libellés d'accessibilité) vers `values/strings.xml` ; créer `values-ar/strings.xml` complet ; pluriels et formats de nombres et de dates.
- `app_name` : `Tayef` dans `values/strings.xml` et `طيف` dans `values-ar/strings.xml` (déjà en place) ; signature « Votre écran, votre univers. » (`app_tagline`) et sa proposition arabe (« شاشتك، عالمك. », à valider) ; réutiliser les chaînes du pack déjà intégrées avant d'en créer.
- Bascule **FR | العربية** de la barre supérieure : langue et direction appliquées sans redémarrage manuel, préférence mémorisée ; choisir et documenter le mécanisme (locales par application ou contexte localisé) dans `ARCHITECTURE_DECISIONS.md`.
- RTL réel : disposition en miroir, icônes directionnelles adaptées, noms et URL mixtes en bidi, longueurs de texte, clavier TV à géométrie fixe.
- **Chaînes de l'évolution (D13 à D18)** déjà ajoutées dans `values/` et `values-ar/` : `exit_title` (« Quitter Tayef ? »), `exit_cancel`, `exit_confirm`, `action_exit`, `resume_at` (« Reprendre à %1$s »), `restart_from_beginning`, `watched_description`, `resume_available_description`, `sync_in_progress`, `sync_failed`, `content_unavailable`, `local_group_badge` (« Local »), `local_group_description`, `player_play`, `player_pause`, `player_rewind`, `player_forward`, `player_audio_subtitles`, `player_more_settings`. Les réutiliser, ne pas créer de doublons ; l'arabe est une proposition à faire relire ; les libellés de saut (« −10 s », « +30 s ») restent à créer avec l'unité localisée et un traitement bidi correct.
- RTL des nouveaux éléments : icônes de lecture, pause, saut et barre de progression du lecteur non retournées (convention média) ; barre de progression des miniatures remplie depuis le bord de départ ; temps affichés en chiffres occidentaux ; fenêtre « Quitter Tayef ? » en miroir avec « Annuler » en focus initial dans les deux langues.
- **Introduction de démarrage (D20, 3.20)** : textes `app_name`, `app_tagline`, `splash_credit` (« Créé par Saif Souilmi » / « من إنشاء سيف سويلمي », transcription du nom propre à faire relire), `splash_reload_in_progress`, `splash_error_title`, `splash_error_body`, `splash_continue_local`, `settings_startup_sound`, `settings_full_reload` ; jamais de texte dans les composables de `ui/splash/` (testé par `SplashResourcesTest`). Pas d'espacement de lettres en arabe (`SplashTypography.nameLetterSpacingSp`) : il casserait la liaison des lettres ; le logo et le reflet ne sont pas retournés en RTL.

## Entrées

Écrans existants, composants de `ui/common/`, demandes des autres agents pour de nouvelles chaînes.

## Livrables

Ressources FR et AR complètes, mécanisme de bascule, utilitaires de formatage, tests et liste des textes à relire par un humain.

## Interdictions

- Aucune chaîne UI importante en dur ; ne pas renommer une clé existante sans mettre à jour tous ses usages.
- Ne pas présenter une traduction automatique comme relue : textes légaux et de politique à faire valider.
- Polices et assets uniquement sous licence compatible.

## Tests

Recherche des chaînes en dur restantes, lint des traductions manquantes, tests d'interface en arabe RTL (dont fenêtre de sortie, fenêtre de reprise, indicateurs de miniatures, barre du lecteur), tests des utilitaires de formatage (temps `H:MM:SS`), vérification des textes longs.

## Condition de sortie

Aucune chaîne UI importante en dur, FR et AR complets, bascule fonctionnelle et persistante, parcours principal vérifié en RTL (gate 6) ; nouveaux écrans, fenêtres et indicateurs de la phase 13 vérifiés en FR et en AR RTL (gate 13).
