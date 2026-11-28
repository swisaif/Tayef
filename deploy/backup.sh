#!/usr/bin/env bash
# Sauvegarde chiffrée de la base de Tayef web (ticket #174). Mode d'emploi : docs/web/DEPLOIEMENT.md.
#
#     bash deploy/backup.sh          (sur le VPS, chaque nuit par cron, sans sudo)
#
# - Copie complète de la base (pg_dump, format personnalisé), chiffrée **avec une clé publique age** : le VPS sait
#   chiffrer, mais pas déchiffrer. La clé privée reste chez le propriétaire, hors du VPS ; une fuite du VPS ne donne pas
#   les anciennes sauvegardes.
# - Rotation : 7 sauvegardes quotidiennes, et celle du dimanche gardée 4 semaines.
# - Rien n'est affiché de secret ; le fichier n'apparaît qu'une fois complet (aucune sauvegarde à moitié écrite).
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
env_file="${TAYEF_ENV_FILE:-$here/.env}"
[ -f "$env_file" ] || { echo "Fichier introuvable : deploy/.env (modèle : deploy/.env.example)" >&2; exit 1; }

# Lecture de deux valeurs seulement, sans exécuter .env.
value() { grep -E "^$1=" "$env_file" | tail -n 1 | cut -d= -f2- | tr -d '\r' || true; }
recipient="$(value TAYEF_BACKUP_AGE_RECIPIENT)"
dir="$(value TAYEF_BACKUP_DIR)"
dir="${dir:-$HOME/sauvegardes-tayef}"

[[ "$recipient" == age1* ]] || { echo "TAYEF_BACKUP_AGE_RECIPIENT (clé publique age1…) manque dans deploy/.env" >&2; exit 1; }
command -v age >/dev/null || { echo "age est introuvable : sudo apt install -y age" >&2; exit 1; }

umask 077
mkdir -p "$dir/jours" "$dir/semaines"
name="tayef-$(date -u +%Y-%m-%d_%H%M).dump.age"
partial="$dir/jours/.$name.partiel"
trap 'rm -f "$partial"' EXIT
trap 'echo "Sauvegarde ratée : rien n'"'"'a été gardé." >&2' ERR

# Commande de copie de la base (remplaçable pour les essais : deploy/test/test_backup.sh).
if [ -n "${TAYEF_PG_DUMP:-}" ]; then
    read -r -a dump <<<"$TAYEF_PG_DUMP"
else
    dump=(docker compose -f "$here/docker-compose.yml" exec -T db pg_dump -U tayef -d tayef)
fi
"${dump[@]}" --format=custom | age -r "$recipient" >"$partial"

[ -s "$partial" ] || { echo "Sauvegarde vide : abandon." >&2; exit 1; }
mv "$partial" "$dir/jours/$name"
if [ "$(date -u +%u)" = 7 ]; then cp "$dir/jours/$name" "$dir/semaines/$name"; fi

find "$dir/jours" -name 'tayef-*.dump.age' -mtime +7 -delete
find "$dir/semaines" -name 'tayef-*.dump.age' -mtime +28 -delete
echo "Sauvegarde faite : $dir/jours/$name ($(du -h "$dir/jours/$name" | cut -f1))"
