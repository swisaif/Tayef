#!/usr/bin/env bash
# Restauration de la base de Tayef web (ticket #174). Mode d'emploi : docs/web/DEPLOIEMENT.md.
#
# La sauvegarde arrive **déjà déchiffrée** sur l'entrée standard : la clé privée age ne vient jamais sur le VPS.
# Depuis le PC du propriétaire (où se trouvent la sauvegarde et la clé privée) :
#
#     age -d -i cle-sauvegarde.txt tayef-AAAA-MM-JJ_HHMM.dump.age | ssh UTILISATEUR@ADRESSE_DU_VPS 'bash tayef/deploy/restore.sh --remplacer'
#
# REMPLACE toute la base (comptes, abonnements chiffrés, reprise) par la sauvegarde. Le serveur est arrêté pendant la
# restauration puis redémarré. Tout ou rien : en cas d'erreur, la base reste comme avant.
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

# Commande remplaçable pour les essais (deploy/test/test_backup.sh).
if [ -n "${TAYEF_PG_RESTORE:-}" ]; then
    read -r -a restore <<<"$TAYEF_PG_RESTORE"
else
    restore=("${compose[@]}" exec -T db pg_restore -U tayef -d tayef)
fi
stop_server() { if [ -z "${TAYEF_PG_RESTORE:-}" ]; then "${compose[@]}" stop serveur; fi; }
start_server() { if [ -z "${TAYEF_PG_RESTORE:-}" ]; then "${compose[@]}" start serveur; fi; }

stop_server
trap start_server EXIT
"${restore[@]}" --clean --if-exists --no-owner --single-transaction --exit-on-error
echo "Restauration faite."
