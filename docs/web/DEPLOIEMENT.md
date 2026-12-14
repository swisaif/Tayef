# Tayef web — installer le serveur sur le VPS (ticket #174)

Guide pour le propriétaire. Toutes les commandes se lancent **sur le VPS** (connexion SSH), sauf mention « sur le PC ».
Dans ce guide, `UTILISATEUR`, `ADRESSE_DU_VPS` et `ADRESSE_EMAIL` sont à remplacer par les vôtres : **ne jamais les écrire
dans un ticket, une PR ou un fichier du dépôt**.

Ce qui tourne sur le VPS (fichier `deploy/docker-compose.yml`) :

- **db** : PostgreSQL 18, accessible seulement depuis le serveur ;
- **serveur** : Tayef (Kotlin), accessible seulement depuis Caddy ;
- **caddy** : la seule porte d'entrée (ports 80 et 443), certificat HTTPS automatique pour votre domaine.

## 0. Avant de commencer

- **Faire la mesure d'abord** (`docs/web/MESURE.md`, ticket #175) : si le fournisseur IPTV refuse le VPS, inutile d'aller
  plus loin avec cet hébergeur.
- Un VPS **Ubuntu 24.04 LTS** en Europe, livré avec votre clé SSH.
- Un **nom de domaine** dont l'enregistrement DNS `A` (et `AAAA` si le VPS a une adresse IPv6) pointe vers le VPS.
  Sans cela, Caddy ne peut pas obtenir le certificat HTTPS.

## 1. Sécuriser le VPS (une seule fois)

**SSH par clé seulement.** Vérifier d'abord, dans un **second** terminal, que la connexion par clé marche. Puis :

```bash
echo 'PasswordAuthentication no' | sudo tee /etc/ssh/sshd_config.d/00-tayef.conf
```

```bash
sudo systemctl restart ssh
```

(Le nom `00-…` compte : le premier réglage lu l'emporte, avant celui que l'hébergeur a pu mettre dans `50-cloud-init.conf`.)

**Pare-feu** : SSH, HTTP et HTTPS seulement.

```bash
sudo ufw allow OpenSSH && sudo ufw allow 80/tcp && sudo ufw allow 443/tcp && sudo ufw allow 443/udp
```

```bash
sudo ufw enable
```

Attention : un port publié par Docker (`ports:` dans `docker-compose.yml`) est ouvert sur Internet **même si ufw le
bloque**. Seul Caddy publie des ports ; ne jamais en ajouter à `db` ni à `serveur`.

**Mises à jour de sécurité automatiques** :

```bash
sudo apt update && sudo apt install -y unattended-upgrades && sudo dpkg-reconfigure -plow unattended-upgrades
```

## 2. Installer Docker, Git et age

```bash
sudo apt install -y docker.io docker-compose-v2 git age
```

```bash
sudo usermod -aG docker "$USER"
```

Se déconnecter puis se reconnecter (le groupe `docker` donne les mêmes droits que `root` : ne l'accorder qu'à vous).

## 3. Récupérer le code (dépôt privé)

Créer une **clé de déploiement** en lecture seule, propre au VPS :

```bash
ssh-keygen -t ed25519 -N "" -f ~/.ssh/tayef_deploy && cat ~/.ssh/tayef_deploy.pub
```

Sur GitHub : dépôt → *Settings* → *Deploy keys* → *Add deploy key*, coller la ligne affichée, **sans** cocher
« Allow write access ». Puis :

```bash
GIT_SSH_COMMAND='ssh -i ~/.ssh/tayef_deploy' git clone --branch version-web git@github.com:swisaif/Tayef.git ~/tayef
```

```bash
git -C ~/tayef config core.sshCommand 'ssh -i ~/.ssh/tayef_deploy'
```

## 4. Configurer les secrets

```bash
cd ~/tayef/deploy && cp .env.example .env && chmod 600 .env
```

Générer les valeurs, puis les coller dans `.env` (`nano .env`) :

| Variable | Valeur |
|---|---|
| `TAYEF_DOMAIN` | votre domaine, en minuscules, sans `https://` |
| `TAYEF_DB_PASSWORD` | `openssl rand -base64 24` |
| `TAYEF_CREDENTIALS_KEY` | `openssl rand -base64 32` — **à copier aussi dans votre gestionnaire de mots de passe** : sans elle, les abonnements enregistrés (et ceux des sauvegardes) sont illisibles |
| `TAYEF_BACKUP_AGE_RECIPIENT` | clé publique des sauvegardes, voir ci-dessous |
| `TAYEF_CATALOG_REFRESH_HOURS` | facultatif : heures entre deux synchronisations du catalogue (1 à 168, 12 par défaut) |
| `TAYEF_IMAGE_CACHE_MB` | facultatif : taille maximale du cache des affiches réduites, en Mio (512 par défaut) ; prévoir cet espace sur le disque du VPS |

**Clé des sauvegardes** (age) : le VPS chiffre avec la clé publique ; seule la clé privée déchiffre, et elle ne reste
**pas** sur le VPS.

```bash
age-keygen -o /tmp/cle-sauvegarde.txt && cat /tmp/cle-sauvegarde.txt
```

1. Copier la ligne `# public key: age1…` : la partie `age1…` va dans `TAYEF_BACKUP_AGE_RECIPIENT`.
2. Copier la ligne `AGE-SECRET-KEY-1…` dans votre gestionnaire de mots de passe (c'est la clé privée).
3. Effacer le fichier du VPS :

```bash
shred -u /tmp/cle-sauvegarde.txt
```

`deploy/.env` n'est jamais mis dans Git (`.gitignore`). Ne jamais le copier dans un ticket ni une conversation.

## 5. Démarrer

```bash
cd ~/tayef/deploy && docker compose up -d --build
```

La première construction prend plusieurs minutes (téléchargement de Gradle et des bibliothèques). Ensuite :

```bash
docker compose ps
```

`serveur` doit être « healthy ». Dans un navigateur : `https://VOTRE_DOMAINE/api/health` répond `{"status":"ok",…}` avec
un cadenas valide. Journal du serveur : `docker compose logs -f serveur` (Ctrl+C pour quitter).

## 6. Créer le premier administrateur

```bash
cd ~/tayef/deploy && docker compose exec serveur /opt/tayef/bin/tayef-server create-admin ADRESSE_EMAIL
```

Le mot de passe (10 à 128 caractères) est demandé au clavier, caché. Il n'apparaît ni dans l'historique ni dans le
journal.

## 7. Mettre à jour

La version web est sur la branche `version-web` : la branche `main` ne contient plus que la box (#240).
Pour un serveur installé **avant le 14/12/2026**, passer une seule fois sur `version-web` **avant tout `git pull`**.
Les conteneurs continuent de tourner, et `deploy/.env` n'est pas touché :

```bash
git -C ~/tayef remote set-branches --add origin version-web && git -C ~/tayef fetch origin && git -C ~/tayef switch version-web
```

Faire une sauvegarde (étape 8), puis :

```bash
cd ~/tayef && git pull && cd deploy && docker compose up -d --build
```

Les migrations de la base s'appliquent toutes seules au démarrage du serveur.

## 8. Sauvegardes

À la main :

```bash
bash ~/tayef/deploy/backup.sh
```

Chaque nuit, à 3 h 17 (ajouter la ligne avec `crontab -e`, **sans** sudo) :

```
17 3 * * * /usr/bin/bash $HOME/tayef/deploy/backup.sh >> $HOME/sauvegardes-tayef.log 2>&1
```

- Fichiers chiffrés dans `~/sauvegardes-tayef/jours` (7 jours) et `~/sauvegardes-tayef/semaines` (celle du dimanche,
  4 semaines).
- **Copie hors du VPS**, par exemple chaque semaine, **sur le PC** (si le VPS disparaît, ses sauvegardes aussi) :

```bash
scp -r UTILISATEUR@ADRESSE_DU_VPS:sauvegardes-tayef .
```

## 9. Restaurer

Remplace **toute** la base par une sauvegarde. Le serveur est arrêté pendant l'opération ; la sauvegarde est restaurée
dans une base neuve, échangée avec l'actuelle **seulement si tout a marché** (l'actuelle est gardée sous le nom
`tayef_ancienne` jusqu'à la restauration suivante). Une sauvegarde plus ancienne qu'une mise à jour se restaure aussi :
le serveur la remet à niveau au démarrage. Garder la même `TAYEF_CREDENTIALS_KEY` dans `.env`, sinon les abonnements
restaurés sont illisibles.

**Depuis le PC** (recommandé : la clé privée ne va jamais sur le VPS ; il faut `age` et `ssh` sur le PC). Sous Windows,
lancer la commande dans **Git Bash, WSL ou l'invite de commandes `cmd`**, pas dans PowerShell (qui peut abîmer les
données binaires passées d'une commande à l'autre). Mettre la clé privée dans un fichier `cle-sauvegarde.txt`, puis :

```bash
age -d -i cle-sauvegarde.txt tayef-AAAA-MM-JJ_HHMM.dump.age | ssh UTILISATEUR@ADRESSE_DU_VPS 'bash tayef/deploy/restore.sh --remplacer'
```

**Sur le VPS** (si le PC n'a pas `age`) — coller la clé privée dans un fichier temporaire, restaurer, effacer la clé :

```bash
nano /tmp/cle.txt
```

```bash
age -d -i /tmp/cle.txt ~/sauvegardes-tayef/jours/tayef-AAAA-MM-JJ_HHMM.dump.age | bash ~/tayef/deploy/restore.sh --remplacer
```

```bash
shred -u /tmp/cle.txt
```

Après une perte complète du VPS : refaire les étapes 1 à 5 sur le nouveau VPS (avec la **même** `TAYEF_CREDENTIALS_KEY`),
puis restaurer. Pas besoin de recréer l'administrateur : il est dans la sauvegarde.

## Ce qu'il ne faut jamais faire

- Mettre `deploy/.env`, une clé, un mot de passe, l'adresse du VPS ou du serveur IPTV dans Git, un ticket ou une PR.
- Ajouter `ports:` à `db` ou à `serveur`.
- Laisser la clé privée des sauvegardes sur le VPS.
- Supprimer les volumes (`docker compose down -v`) : cela efface la base.
