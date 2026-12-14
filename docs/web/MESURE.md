# Tayef web — mesure sur le VPS (ticket #175)

À faire **le jour où le VPS est livré**, avant d'installer quoi que ce soit d'autre et avant de s'engager sur une longue
durée. La question la plus importante : **le fournisseur IPTV accepte-t-il l'adresse du VPS ?** Certains fournisseurs
refusent les adresses des hébergeurs. Si c'est le cas, le relais vidéo ne peut pas fonctionner depuis ce VPS, et il faut
le savoir tout de suite.

## Étape 1 — script de mesure (propriétaire, environ 2 minutes)

1. **Arrêter toute lecture** sur la box et ailleurs : l'abonnement limite souvent les connexions simultanées.
2. Copier le script sur le VPS (le dépôt est privé), au choix :
   - depuis le PC où se trouve le dépôt :

     ```bash
     scp deploy/measure.sh UTILISATEUR@ADRESSE_DU_VPS:
     ```

   - ou sur GitHub : ouvrir `deploy/measure.sh`, bouton « Raw », tout copier ; sur le VPS, `nano measure.sh`, coller,
     puis Ctrl+O, Entrée, Ctrl+X.
3. Sur le VPS :

   ```bash
   bash measure.sh
   ```

4. Saisir l'adresse du serveur IPTV, l'utilisateur et le mot de passe **comme dans la box**. Les saisies restent
   cachées, chacune est demandée **deux fois** (une faute de frappe ressemblerait sinon à un refus du fournisseur) ;
   rien n'est écrit sur le disque ni dans l'historique.
5. Copier le bloc « RÉSUMÉ » dans un commentaire du ticket #175, et ajouter à la main l'hébergeur, la ville du VPS et
   l'offre (vCPU, mémoire, débit annoncé). Le résumé ne contient ni adresse ni identifiant ; **ne rien ajouter d'autre**
   (ni adresse du VPS, ni adresse IPTV, ni capture de l'écran de saisie).

**Un « NON » ne compte qu'après une deuxième mesure.** Pour savoir si c'est le VPS qui est refusé, lancer le même script
depuis un ordinateur à la maison (Linux, macOS, ou Windows avec WSL) : **OUI à la maison et NON sur le VPS** = le
fournisseur refuse ce VPS. La ligne « Conclusion » du résumé distingue les cas : adresse mal saisie (nom introuvable),
pas de réponse, refus (page HTML, 401/403), identifiants refusés.

Serveur déjà installé (dépôt dans `~/tayef`, passé sur la branche `version-web` : `DEPLOIEMENT.md`, étape 7) : relancer
la mesure avec la dernière version du script, sans rien copier :

```bash
git -C ~/tayef pull && bash ~/tayef/deploy/measure.sh
```

Le script n'installe rien (il utilise `python3`, présent sur Ubuntu), se connecte **directement** (sans proxy) et vérifie
les certificats https normalement. Il prend la même identité que la box auprès du fournisseur.

### Ce que mesure le script

| Ligne du résumé | Ce que ça décide |
|---|---|
| Abonnement accepté depuis le VPS (auth) | **NON** sur le VPS (deux fois) mais **OUI** depuis la maison → le fournisseur refuse ce VPS : le relais est impossible depuis cet hébergeur (changer d'hébergeur avant d'aller plus loin). |
| Réponse du fournisseur : page HTML | Souvent un blocage (pare-feu du fournisseur), même conclusion. |
| Connexions simultanées | À 1 : la box et le web ne pourront pas lire en même temps avec cet abonnement. |
| Formats de sortie autorisés | Formats de Direct permis par l'abonnement (`m3u8`, `ts`) : sans `ts`, seul le HLS lira (#236). |
| https | **OUI** → une lecture directe par le navigateur serait possible en plus du relais ; **NON** → relais obligatoire (cas prévu). |
| Catalogue (nombre, taille, durée) | Dimensionne la synchronisation du catalogue (#164, #165). |
| Film : avance rapide (Range) | **OUI** → avancer et reculer dans un film relayé fonctionnera (#169). Jusqu'à 3 films sont essayés (le plus récent, puis deux autres). |
| Film : débit vers le VPS | À comparer au débit mesuré sur la box (« Infos du flux ») : le VPS ne doit pas être le point lent. |
| Direct : .ts et HLS .m3u8 | Jusqu'à 10 chaînes réparties dans la liste sont essayées, chacune en `.ts` puis en `.m3u8` (format par défaut de la box). Les navigateurs lisent le Direct en HLS ; adresses de segments « absolues » ou « vers un autre serveur » → le relais doit réécrire les listes (#169). « Liste de qualités » → choix de qualité possible (#180). |
| Film / Direct : motif du premier refus | Code, redirection, serveur qui répond et court extrait du message du fournisseur, **nettoyé** (ni adresse IP, ni adresse, ni identifiant). Aide à distinguer un film absent (404 isolé) d'un refus du VPS (même refus partout, message « IP », « pays », « VPN »…). |
| Conclusion lecture | Apparaît quand l'abonnement est accepté mais qu'**aucun** film ni **aucune** chaîne ne lit. Essayer alors des films et des chaînes **sur la box, à la maison** : si la box lit, le fournisseur refuse la lecture depuis ce VPS → relais impossible depuis cet hébergeur, même si le catalogue se charge (changer d'hébergeur ou de pays ; ne jamais contourner). |

Essais du script (sans fournisseur réel, avec un faux serveur Xtream local) : `bash deploy/test/test_measure.sh`.

## Étape 2 — lecture dans les navigateurs (serveur installé)

Une fois le serveur installé (`docs/web/DEPLOIEMENT.md`, administrateur créé), ouvrir sur chaque appareil :

```
https://VOTRE_DOMAINE/test/lecture
```

1. **Se connecter** avec l'adresse e-mail et le mot de passe de l'administrateur (page réservée à l'administrateur).
2. La première fois, **enregistrer l'abonnement IPTV** dans le formulaire : le serveur le vérifie chez le fournisseur, le
   chiffre, puis copie le catalogue (quelques minutes) ; la page se recharge toute seule à la fin.
3. Pour chaque ligne de la grille, toucher un contenu :
   - **Films** : jusqu'à deux par format (MP4, MKV…) ; quand l'image apparaît, toucher « Avancer au milieu » ;
   - **Direct** : d'abord « lecteur du navigateur », puis « mpegts.js » (bibliothèque de lecture chargée à la demande depuis
     jsDelivr, vérifiée par son empreinte) ;
   - **Épisodes** : seulement quand l'ouverture des séries existera sur le web (#167) ; un film suffit (même transport).
4. Toucher **« Copier le résultat »** et coller le texte dans un commentaire du ticket #175 (il contient le navigateur et
   les résultats, jamais d'adresse ni d'identifiant). Ajouter le lieu (France, Tunisie) et le réseau (Wi-Fi, 4G).

La page dit pour chaque essai : « lit » (et le temps jusqu'à la première image), une erreur, ou « pas de lecture en
20 s ». Tout passe par le relais du serveur : le navigateur ne voit jamais l'adresse du fournisseur.

Ce qui a été vérifié avant (Chromium, faux fournisseur local, `TAYEF_BROWSER=1 bash ./gradlew -p server test --tests
"*BrowserPlaybackTest*"`) : connexion, refus et enregistrement de l'abonnement, film relayé et avance, Direct par
mpegts.js, résumé sans adresse ni identifiant. Pas encore : Firefox, Safari, téléphones, vrai fournisseur.

Une case = **lit / ne lit pas / saccades**, à remplir par le propriétaire (aucun résultat inventé).

| Appareil | Lieu | Direct (natif) | Direct (mpegts.js) | Film MP4 | Film MKV | Avance rapide |
|---|---|---|---|---|---|---|
| PC — Chrome | France | | | | | |
| PC — Firefox | France | | | | | |
| Android — Chrome | France | | | | | |
| iPhone — Safari | France | | | | | |
| Android — Chrome | Tunisie | | | | | |
| iPhone — Safari | Tunisie | | | | | |

**Ce que ça décide** (#176, technologie de l'interface web) : si le Direct ne lit qu'avec mpegts.js et pas sur iPhone, il
faudra réécrire les listes HLS dans le relais (ADR-169-01) ; si les films MKV ne lisent pas sur un appareil, la page
l'indiquera à l'utilisateur.

## Résultats

À reporter dans le ticket #175 (commentaires), puis résumés ici par la PR qui ferme le ticket.
