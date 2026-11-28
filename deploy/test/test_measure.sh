#!/usr/bin/env bash
# Essais de deploy/measure.sh (ticket #175) contre un faux serveur Xtream local (deploy/test/fake_xtream.py).
# Aucun vrai fournisseur ni identifiant : fixture_user / fixture_password_not_real sur 127.0.0.1.
#
#     bash deploy/test/test_measure.sh        → code 0 si tout passe (environ 2 minutes)
#
# Le filtre de masquage du script est désactivé pendant les essais (TAYEF_MEASURE_NO_REDACT=1) : on vérifie que le
# script n'affiche **par construction** ni l'adresse ni les identifiants.
set -uo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
script="$here/../measure.sh"
work="$(mktemp -d)"
pids=()
cleanup() { for p in "${pids[@]}"; do kill "$p" 2>/dev/null; done; rm -rf "$work"; }
trap cleanup EXIT

free_port() { python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()'; }
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj "/CN=autre-nom.example.invalid" \
    -keyout "$work/k.pem" -out "$work/c.pem" >/dev/null 2>&1 || { echo "openssl introuvable"; exit 1; }

start_fake() { # mode → port HTTP dans FAKE_PORT (pas de $(…) : le serveur en arrière-plan la bloquerait)
    local tls
    FAKE_PORT="$(free_port)"; tls="$(free_port)"
    python3 "$here/fake_xtream.py" --port "$FAKE_PORT" --tls-port "$tls" --cert "$work/c.pem" --key "$work/k.pem" \
        --mode "$1" >"$work/fake-$1.log" 2>&1 &
    pids+=($!)
    for _ in $(seq 50); do (exec 3<>"/dev/tcp/127.0.0.1/$FAKE_PORT") 2>/dev/null && return 0; sleep 0.1; done
    echo "faux serveur non démarré"; exit 1
}

failures=0
check() { # nom, fichier, motif attendu
    if grep -qF -- "$3" "$2"; then echo "  ok      $1"; else echo "  ÉCHEC   $1 (attendu : $3)"; failures=$((failures + 1)); fi
}
no_leak() { # fichier, port
    local leaked=""
    for secret in "127.0.0.1" "fixture_user" "fixture_password_not_real" "fixture_password" ":$2" "/movie/" "/live/" "player_api"; do
        grep -qF -- "$secret" "$1" && leaked="$leaked $secret"
    done
    if [ -z "$leaked" ]; then echo "  ok      aucune adresse ni identifiant affiché"; else echo "  ÉCHEC   affiché :$leaked"; failures=$((failures + 1)); fi
}
run() { # adresse, utilisateur, mot de passe, sortie
    printf '%s\n%s\n%s\n' "$1" "$2" "$3" | TAYEF_MEASURE_NO_REDACT=1 bash "$script" >"$4" 2>&1
    echo "$?" >"$4.code"
}

echo "1. Abonnement accepté (faux serveur complet)"
start_fake ok; port="$FAKE_PORT"
run "http://127.0.0.1:$port/" fixture_user fixture_password_not_real "$work/ok.txt"
if [ "$(cat "$work/ok.txt.code")" = 0 ]; then echo "  ok      code de sortie 0"; else echo "  ÉCHEC   code de sortie $(cat "$work/ok.txt.code")"; failures=$((failures + 1)); fi
check "abonnement accepté" "$work/ok.txt" "Abonnement accepté depuis le VPS (auth) : OUI"
check "connexions annoncées" "$work/ok.txt" "Connexions simultanées (permises / en cours) : 1 / 0"
check "https : certificat refusé, jamais contourné" "$work/ok.txt" "https : NON (certificat refusé"
check "catalogue chaînes" "$work/ok.txt" "Catalogue Chaînes : 39 éléments"
check "catalogue films" "$work/ok.txt" "Catalogue Films : 499 éléments"
check "catalogue séries" "$work/ok.txt" "Catalogue Séries : 79 éléments"
check "conclusion acceptée" "$work/ok.txt" "Conclusion : le fournisseur accepte cet abonnement depuis le VPS"
check "film le plus récent hors service : un autre est essayé" "$work/ok.txt" "Film : essais sans réponse avant : HTTP 404"
check "film : format" "$work/ok.txt" "Film essayé : format : mkv"
check "film : début en Range, redirection comptée" "$work/ok.txt" "Film : début (Range) : HTTP 206, type video/x-matroska"
check "film : redirection" "$work/ok.txt" "redirections : 1, même serveur"
check "film : avance rapide" "$work/ok.txt" "Film : avance rapide (Range au milieu) : OUI"
check "film : débit" "$work/ok.txt" "Film : débit vers le VPS :"
check "direct : chaîne hors service puis réponse vide, ignorées" "$work/ok.txt" "Direct : essais sans réponse avant : HTTP 404, réponse vide (HTTP 200, type video/mp2t)"
check "direct : chaînes réparties dans la liste" "$work/ok.txt" "Direct : chaîne qui lit : essai n°3 sur 10"
check "direct : .ts" "$work/ok.txt" "Direct .ts : HTTP 200, type video/mp2t"
check "direct : HLS" "$work/ok.txt" "Direct HLS .m3u8 : OUI, liste de segments, adresses relatives"
check "direct : segment HLS" "$work/ok.txt" "Direct : premier segment HLS : HTTP 200, type video/mp2t, 1.0 Mo"
no_leak "$work/ok.txt" "$port"

echo "2. Mauvais mot de passe"
run "http://127.0.0.1:$port" fixture_user mauvais_mot_de_passe_essai "$work/bad.txt"
check "abonnement refusé" "$work/bad.txt" "Abonnement accepté depuis le VPS (auth) : NON"
check "conclusion : identifiants refusés, à confirmer" "$work/bad.txt" "Conclusion : identifiants refusés : vérifier la saisie"
check "conseil : comparer avec la maison" "$work/bad.txt" "depuis un ordinateur à la maison"
grep -qF "2/5" "$work/bad.txt" && { echo "  ÉCHEC   la mesure continue après un refus"; failures=$((failures + 1)); } || echo "  ok      la mesure s'arrête après un refus"
no_leak "$work/bad.txt" "$port"
grep -qF "mauvais_mot_de_passe_essai" "$work/bad.txt" && { echo "  ÉCHEC   mot de passe affiché"; failures=$((failures + 1)); }

echo "3. Fournisseur qui bloque (page HTML 403)"
start_fake blocked; blocked="$FAKE_PORT"
run "127.0.0.1:$blocked/player_api.php" fixture_user fixture_password_not_real "$work/blocked.txt"
check "blocage reconnu" "$work/blocked.txt" "Réponse du fournisseur : HTTP 403, page HTML au lieu de JSON"
check "conclusion : refus probable" "$work/blocked.txt" "Conclusion : refus probable du VPS"
no_leak "$work/blocked.txt" "$blocked"

echo "4. Fournisseur injoignable"
closed="$(free_port)"
run "http://127.0.0.1:$closed" fixture_user fixture_password_not_real "$work/down.txt"
check "connexion refusée" "$work/down.txt" "Fournisseur joignable depuis le VPS : NON (connexion refusée)"
check "conclusion : pas de réponse, à relancer" "$work/down.txt" "Conclusion : pas de réponse : à relancer"

echo "4 bis. Adresse mal saisie (nom introuvable) : pas une conclusion de blocage"
run "http://serveur.example.invalid:8080" fixture_user fixture_password_not_real "$work/dns.txt"
check "conclusion : faute de frappe probable" "$work/dns.txt" "Conclusion : adresse introuvable, probablement mal saisie"
grep -qF "refuse ce VPS" "$work/dns.txt" && { echo "  ÉCHEC   conclut à un blocage du VPS"; failures=$((failures + 1)); } || echo "  ok      ne conclut pas à un blocage du VPS"
no_leak "$work/dns.txt" "8080"
no_leak "$work/down.txt" "$closed"

echo "5. Adresse illisible"
run "ftp://127.0.0.1:$closed" fixture_user fixture_password_not_real "$work/ftp.txt"
check "refus" "$work/ftp.txt" "Adresse illisible"

echo "6. Filtre de masquage (filet de sécurité), actif par défaut"
code="$(sed -n '/^IFS= read/,/^PY$/p' "$script" | sed '1d;$d' | sed '/^try:$/,$d')"
python3 -I -B -c "$code
SECRETS.extend(['http://127.0.0.1:1', 'fixture_password_not_real'])
out('fuite volontaire : http://127.0.0.1:1 fixture_password_not_real')" >"$work/redact.txt" 2>&1
check "fuite masquée par le filtre" "$work/redact.txt" "fuite volontaire : ••• •••"

echo
if [ "$failures" -eq 0 ]; then echo "Tous les essais passent."; exit 0; fi
for p in "${pids[@]}"; do kill "$p" 2>/dev/null; done
trap - EXIT
echo "$failures essai(s) en échec. Sorties gardées dans : $work"
exit 1
