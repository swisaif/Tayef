#!/usr/bin/env bash
# Restauration de la base de Tayef web (ticket #174). Mode d'emploi : docs/web/DEPLOIEMENT.md.
#
# La sauvegarde arrive **déjà déchiffrée** sur l'entrée standard : la clé privée age ne vient jamais sur le VPS.
# Depuis le PC du propriétaire (où se trouvent la sauvegarde et la clé privée) :
#
#     age -d -i cle-sauvegarde.txt tayef-AAAA-MM-JJ_HHMM.dump.age | ssh UTILISATEUR@ADRESSE_DU_VPS 'bash tayef/deploy/restore.sh --remplacer'
#
# REMPLACE toute la base (comptes, abonnements chiffrés, reprise) par la sauvegarde :
# 1. le serveur est arrêté ;
# 2. la sauvegarde est restaurée dans une base **neuve** (`tayef_restauration`) : une sauvegarde plus ancienne que le
#    code (avant une migration) se restaure donc sans conflit, et le serveur la remet à niveau au démarrage ;
# 3. seulement si tout a marché, les bases sont échangées : l'actuelle est gardée sous le nom `tayef_ancienne` (jusqu'à
#    la restauration suivante), la neuve prend le nom `tayef` ;
# 4. le serveur redémarre. En cas d'erreur, la base actuelle n'a pas été touchée.
set -euo pipefail

if [ "${1:-}" != "--remplacer" ]; then
    echo "Cette commande REMPLACE toute la base de Tayef par la sauvegarde reçue sur l'entrée standard." >&2
    echo "Pour confirmer, relancer avec : --remplacer" >&2
    exit 2
fi
if [ -t 0 ]; then
    echo "Aucune sauvegarde reçue : envoyer la sauvegarde déchiffrée sur l'entrée standard (voir l'en-tête du script)." >&2
    exit 2
fi

here="$(cd "$(dirname "$0")" && pwd)"
compose=(docker compose -f "$here/docker-compose.yml")
# psql ne doit jamais lire l'entrée standard (c'est la sauvegarde, réservée à pg_restore) : </dev/null partout.
sql() { "${compose[@]}" exec -T -e PGOPTIONS='-c client_min_messages=warning' db psql -U tayef -d postgres -v ON_ERROR_STOP=1 -q "$@" </dev/null; }

"${compose[@]}" stop serveur </dev/null
trap '"${compose[@]}" start serveur </dev/null' EXIT

sql -c "DROP DATABASE IF EXISTS tayef_restauration"
sql -c "CREATE DATABASE tayef_restauration OWNER tayef"
if ! "${compose[@]}" exec -T db pg_restore -U tayef -d tayef_restauration --no-owner --single-transaction --exit-on-error; then
    sql -c "DROP DATABASE IF EXISTS tayef_restauration" || true
    echo "Restauration ratée : la base actuelle n'a pas été modifiée." >&2
    exit 1
fi

sql -c "DROP DATABASE IF EXISTS tayef_ancienne"
sql -c "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = 'tayef' AND pid <> pg_backend_pid()" >/dev/null
sql -1 -c "ALTER DATABASE tayef RENAME TO tayef_ancienne" -c "ALTER DATABASE tayef_restauration RENAME TO tayef"
echo "Restauration faite. L'ancienne base est gardée sous le nom tayef_ancienne jusqu'à la prochaine restauration."
