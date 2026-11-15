# Décisions figées du propriétaire (résumé)

Une ligne par décision. Détail historique : `docs/archive/COPILOT_MASTER_ANDROID_TV.md` (section indiquée) et `ARCHITECTURE_DECISIONS.md`.

| # | Décision |
|---|---|
| D1 | Nom **Tayef** / **طيف**, signature « Votre écran, votre univers. », package `fr.swisaif.tayef` (marque non vérifiée juridiquement). |
| D2 | Pas de menu latéral : écrans plein cadre à grandes cartes. |
| D3 | ~~Catégorie → sous-catégorie → contenus~~ — **remplacée par D22**. |
| D4 | Sous-titres arabes en premier (contenus annoncés ST AR en tête, piste arabe activée si elle existe). |
| D5 | Recherche instantanée et tolérante, locale. |
| D6 | Tous les claviers ont la ligne des chiffres (clavier TV intégré FR / AR / URL). |
| D7 | Lecteur complet (audio, sous-titres, vitesse, format, épisodes, zapping), présenté selon D13. |
| D8 | Composition inspirée de la planche du propriétaire, rien copié d'Alpha IPTV / Avatar. |
| D9 | Source de test réelle hors dépôt, pré-remplissage en debug seulement. |
| D10 | Source de test en `http://` tolérée avec avertissement ; politique de production à valider. |
| D11 | Bascule **FR \| العربية** dans la barre supérieure, sans redémarrage, RTL réel. |
| D12 | Ressources graphiques Tayef (pack v2/v3) dans `docs/design/` et `res/`. |
| D13 | Lecteur minimaliste : image seule, barre masquée après 5 s (ou par ▲, #62) : progression, −10 s, lecture/pause, +30 s, audio et sous-titres ; série : épisode précédent / suivant s'ils existent (#65). |
| D14 | Progression par film/épisode, « Reprendre à … », coche / barre, seuil `WatchedPolicy` 92 %. |
| D15 | Sortie confirmée « Quitter Tayef ? » (Annuler par défaut), Home jamais intercepté. |
| D16 | Continuité de session (section, catégorie, défilement, focus), jamais de lecture auto avec son. |
| D17 | Room d'abord : catalogue local affiché, retéléchargé seulement au-delà de 2 h (ou « Réessayer » / rechargement), une requête en vol ; tri par ajouts récents. (#54) |
| D18 | Ordre LIVE : tunisiennes, beIN Sports, événements, autres ; regroupements locaux marqués « Local ». |
| D19 | Absence ≥ 2 h : retour Accueil + actualisation forcée ; données utilisateur conservées. |
| D20 | Introduction animée ≈ 2 s + son `tayef_startup_v2`, seulement au nouveau démarrage ou « Tout recharger ». |
| D21 | Appui long OK = menu contextuel (favoris, retrait d'historique, Annuler). |
| D22 | Navigation par grands groupes + filtres (Paging 3, FTS4) ; subdivisions = filtres, jamais des niveaux. |
| D23 | Favoris des fiches dès l'ouverture, 6 recherches récentes, « Continuer la lecture » par série, Watch Next `tayef://resume/<jeton>`. |

Évolutions en cours : `docs/TAYEF_EVOLUTIONS.md` (suivi : ticket GitHub #16).
