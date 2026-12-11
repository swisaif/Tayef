#!/usr/bin/env bash
# Tayef web — mesure sur le VPS (ticket #175, étape 1). Mode d'emploi : docs/web/MESURE.md.
#
# À lancer par le propriétaire, sur le VPS, le jour de sa livraison :   bash measure.sh
#
# Question principale : le fournisseur IPTV accepte-t-il l'adresse du VPS ? Puis : répond-il en https ? les films
# acceptent-ils l'avance rapide (requêtes Range) ? le Direct existe-t-il en HLS ? débit vers le VPS ; taille du catalogue.
#
# - Adresse, utilisateur et mot de passe saisis au clavier, **cachés**, gardés en mémoire seulement : rien n'est écrit sur
#   le disque, rien n'apparaît dans l'historique du terminal ni dans la liste des processus.
# - Le résumé affiché ne contient ni adresse, ni utilisateur, ni mot de passe : il se copie tel quel dans le ticket #175.
# - Connexion directe (aucun proxy), certificats https vérifiés normalement (jamais contournés).
# - Rien à installer : python3, présent sur Ubuntu.
set -euo pipefail

if ! command -v python3 >/dev/null 2>&1; then
    echo "python3 est introuvable. Installer : sudo apt install -y python3" >&2
    exit 2
fi

IFS= read -r -d '' TAYEF_MEASURE_PY <<'PY' || true
import getpass, http.client, json, os, re, socket, ssl, sys, time, urllib.error, urllib.parse, urllib.request

UA = "Tayef/1.0 (Linux; Android TV)"   # même identité que la box (AppContainer.USER_AGENT)
SECRETS = []                             # valeurs à ne jamais afficher (filet de sécurité de out())
REDACT = os.environ.get("TAYEF_MEASURE_NO_REDACT") != "1"   # désactivé seulement par les essais (deploy/test)
SUMMARY = []


def out(text=""):
    for s in SECRETS if REDACT else []:
        if len(s) >= 4:
            text = text.replace(s, "•••")
    print(text, flush=True)


def ask(prompt):
    """Saisie cachée, tapée deux fois (une faute de frappe ressemblerait sinon à un refus du fournisseur)."""
    if not sys.stdin.isatty():
        print(prompt, flush=True)      # essais automatiques (entrée redirigée)
        return sys.stdin.readline().rstrip("\n")
    for _ in range(3):
        first = getpass.getpass(prompt)
        if getpass.getpass("  Encore une fois, pour vérifier : ") == first:
            return first
        print("  Les deux saisies diffèrent, recommencez.", flush=True)
    raise SystemExit("Trois fois des saisies différentes : mesure abandonnée.")


def note(label, value):
    SUMMARY.append(f"{label} : {value}")


class Redirects(urllib.request.HTTPRedirectHandler):
    def __init__(self, origin_host, origin_scheme):
        super().__init__()
        self.origin_host = origin_host
        self.origin_scheme = origin_scheme
        self.count = 0
        self.other_host = False
        self.to_http = False

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        self.count += 1
        target = urllib.parse.urlsplit(urllib.parse.urljoin(req.full_url, newurl))
        if (target.hostname or "").lower() != self.origin_host:
            self.other_host = True
        if self.origin_scheme == "https" and target.scheme == "http":
            self.to_http = True
        return super().redirect_request(req, fp, code, msg, headers, newurl)


class Fetch:
    """Une requête : code, type, délais, octets lus ; **jamais** l'adresse ni le message d'erreur d'origine."""

    def __init__(self):
        self.code = None
        self.ctype = ""
        self.ttfb = None
        self.seconds = 0.0
        self.size = 0
        self.body = b""
        self.headers = {}
        self.error = None
        self.redirects = None
        self.final_url = None


def category(e):
    if isinstance(e, urllib.error.HTTPError):
        return f"HTTP {e.code}"
    r = getattr(e, "reason", e)
    if isinstance(r, ssl.SSLCertVerificationError):
        return "certificat refusé"
    if isinstance(r, ssl.SSLError):
        return "erreur TLS"
    if isinstance(r, socket.gaierror):
        return "nom introuvable (DNS)"
    if isinstance(r, ConnectionRefusedError):
        return "connexion refusée"
    if isinstance(r, ConnectionResetError):
        return "connexion coupée par le serveur"
    if isinstance(r, (socket.timeout, TimeoutError)):
        return "délai dépassé"
    if isinstance(e, http.client.HTTPException):
        return "réponse HTTP illisible"
    if isinstance(r, OSError):
        return "erreur réseau"
    return "erreur inattendue"


def fetch(url, origin_host, headers=None, keep=0, max_bytes=None, max_seconds=None, timeout=15):
    f = Fetch()
    f.redirects = Redirects(origin_host, urllib.parse.urlsplit(url).scheme.lower())
    opener = urllib.request.build_opener(
        urllib.request.ProxyHandler({}),                       # mesure directe depuis le VPS
        urllib.request.HTTPSHandler(context=ssl.create_default_context()),
        f.redirects,
    )
    req = urllib.request.Request(url, headers={"User-Agent": UA, **(headers or {})})
    start = time.monotonic()
    read_start = None
    chunks = []
    try:
        with opener.open(req, timeout=timeout) as resp:
            f.ttfb = time.monotonic() - start
            f.code = resp.status
            f.ctype = (resp.headers.get("Content-Type") or "").split(";")[0].strip().lower()[:40]
            f.headers = {k.lower(): v for k, v in resp.headers.items()}
            f.final_url = resp.geturl()
            kept = 0
            read_start = time.monotonic()
            while True:
                if max_seconds is not None and time.monotonic() - read_start >= max_seconds:
                    break
                if max_bytes is not None and f.size >= max_bytes:
                    break
                chunk = resp.read(65536)
                if not chunk:
                    break
                f.size += len(chunk)
                if kept < keep:
                    chunks.append(chunk)
                    kept += len(chunk)
    except Exception as e:  # noqa: BLE001 — catégorie seulement, jamais le message (il contiendrait l'adresse)
        f.error = category(e)
        if isinstance(e, urllib.error.HTTPError):
            f.code = e.code
            refusal_headers = e.headers or {}
            f.ctype = (refusal_headers.get("Content-Type") or "").split(";")[0].strip().lower()[:40]
            f.headers = {k.lower(): v for k, v in refusal_headers.items()}
            try:
                chunks = [e.read(min(keep, 65536))] if keep else []
            except Exception:  # noqa: BLE001
                chunks = []
        f.ttfb = f.ttfb if f.ttfb is not None else time.monotonic() - start
    finally:
        if read_start is not None:     # même coupée en cours de lecture, la mesure garde sa durée
            f.seconds = time.monotonic() - read_start
        f.body = b"".join(chunks)[:keep] if keep else b""
    return f


def mbit(f):
    return (f.size * 8 / 1e6 / f.seconds) if f.seconds > 0 else 0.0


def ms(seconds):
    return f"{seconds * 1000:.0f} ms" if seconds is not None else "?"


def describe(f):
    if f.error:
        return f.error
    return f"HTTP {f.code}" + (f", type {f.ctype}" if f.ctype else "")


def redirect_text(f):
    r = f.redirects
    if not r or r.count == 0:
        return "aucune"
    text = f"{r.count}" + (", vers un autre serveur" if r.other_host else ", même serveur")
    return text + (" (passe de https à http)" if r.to_http else "")


def clean_text(raw, limit=80):
    """Court extrait d'un texte du fournisseur, nettoyé **par construction** (le filtre de out() n'est qu'un filet) :
    ni identifiant, ni adresse du serveur, ni URL, ni nom de domaine, ni e-mail, ni adresse IP (celle du VPS y figure
    parfois). Vide si ce n'est pas du texte (vidéo, binaire)."""
    text = raw.decode("utf-8", "replace") if isinstance(raw, bytes) else str(raw or "")
    if not text or sum(c.isprintable() or c in "\r\n\t" for c in text) < 0.9 * len(text):
        return ""
    text = re.sub(r"(?is)<(script|style)\b.*?</\1\s*>", " ", text)
    text = re.sub(r"<[^>]*>?", " ", text)
    for secret in sorted((s for s in SECRETS if s), key=len, reverse=True):
        text = text.replace(secret, " ")
    text = re.sub(r"(?i)\b[a-z][a-z0-9+.-]*://\S*", " ", text)                  # URL
    text = re.sub(r"\S*@\S*", " ", text)                                          # e-mail, identifiants
    text = re.sub(r"\d{1,3}(?:[.-]\d{1,3}){3}", " ", text)                        # IPv4
    text = re.sub(r"(?i)[0-9a-f]*(?::[0-9a-f]*){2,}", " ", text)                  # IPv6
    text = re.sub(r"(?i)\b(?:[a-z0-9-]+\.)+[a-z][a-z0-9-]+\b", " ", text)         # noms de domaine
    text = re.sub(r"[^A-Za-zÀ-ÖØ-öø-ÿ0-9 .,;'!?()-]", " ", text)
    return re.sub(r"\s+", " ", text).strip()[:limit].strip()


def refusal(f):
    """Motif d'un refus de lecture : code, redirection, serveur qui répond, extrait nettoyé du message."""
    parts = [describe(f), f"redirections : {redirect_text(f)}"]
    server = clean_text(f.headers.get("server", ""), 30)
    if server:
        parts.append(f"serveur : {server}")
    message = clean_text(f.body)
    parts.append(f"message : « {message} »" if message else "sans message")
    return ", ".join(parts)


def normalize(raw):
    s = raw.strip()
    if "://" in s and not re.match(r"(?i)^https?://", s):
        return None
    if not re.match(r"(?i)^https?://", s):
        s = "http://" + s
    s = s.rstrip("/")
    for suffix in ("/player_api.php", "/get.php"):
        if s.endswith(suffix):
            s = s[: -len(suffix)]
    s = s.rstrip("/")
    parts = urllib.parse.urlsplit(s)
    if parts.scheme.lower() not in ("http", "https") or not parts.hostname or parts.username or parts.query:
        return None
    return s


def as_int(value):
    try:
        return int(str(value).strip())
    except (TypeError, ValueError):
        return None


FLAT_OBJECT = re.compile(rb"\{[^{}]*\}")


def items(f, key, limit=None):
    """Éléments d'une liste JSON lus objet par objet (mémoire bornée même pour un très gros catalogue) ; None si ce
    n'est pas une liste."""
    head = f.body.lstrip()[:1]
    if head != b"[":
        return [] if f.body.strip() in (b"", b"{}", b"null") else None
    found = []
    for match in FLAT_OBJECT.finditer(f.body):
        if key.encode() not in match.group(0):
            continue
        try:
            obj = json.loads(match.group(0).decode("utf-8", "replace"))
        except ValueError:
            continue
        if isinstance(obj, dict) and as_int(obj.get(key)):
            found.append({k: obj.get(k) for k in (key, "added", "container_extension")})
            if limit and len(found) >= limit:
                break
    return found


def main():
    out("Tayef — mesure du VPS (ticket #175). Les saisies restent cachées et ne sont jamais affichées.")
    out("Pendant la mesure, arrêtez toute lecture sur la box ou ailleurs (limite de connexions de l'abonnement).")
    out()
    server = normalize(ask("Adresse du serveur IPTV (comme dans la box) : "))
    if server is None:
        out("Adresse illisible : attendu http://… ou https://… (sans identifiants ni paramètres).")
        return 1
    user = ask("Utilisateur : ")
    password = ask("Mot de passe : ")
    host = (urllib.parse.urlsplit(server).hostname or "").lower()
    q_user = urllib.parse.quote(user, safe="!*'()")
    q_pass = urllib.parse.quote(password, safe="!*'()")
    SECRETS.extend([server, host, user, password, q_user, q_pass])
    scheme = urllib.parse.urlsplit(server).scheme.lower()
    out(f"Reçu : adresse ({scheme}), utilisateur et mot de passe.")
    out()
    api_query = urllib.parse.urlencode({"username": user, "password": password})

    def api(action=None, base=None, **kw):
        url = f"{base or server}/player_api.php?{api_query}" + (f"&action={action}" if action else "")
        return fetch(url, host, **kw)

    note("Date (UTC)", time.strftime("%Y-%m-%d %H:%M", time.gmtime()))
    note("Adresse du serveur IPTV", scheme)

    # 1. Le fournisseur accepte-t-il le VPS ?
    out("1/5 Connexion au fournisseur…")
    f = api(keep=1_000_000, timeout=20)
    accepted = False
    https_port = None
    max_conn = None
    cause = None
    if f.error and f.code is None:
        note("Fournisseur joignable depuis le VPS", f"NON ({f.error})")
        cause = "dns" if f.error.startswith("nom introuvable") else "network"
    else:
        try:
            data = json.loads(f.body.decode("utf-8", "replace"))
        except ValueError:
            data = None
        if not isinstance(data, dict):
            looks_html = f.body.lstrip()[:15].lower().startswith((b"<!doctype", b"<html"))
            note("Réponse du fournisseur", describe(f) + (", page HTML au lieu de JSON (souvent un blocage)" if looks_html else ", pas du JSON"))
            cause = "refused" if looks_html or f.code in (401, 403) else "unexpected"
        else:
            info = data.get("user_info") or {}
            server_info = data.get("server_info") or {}
            accepted = str(info.get("auth")) == "1"
            cause = None if accepted else "credentials"
            status = re.sub(r"[^A-Za-z ]", "", str(info.get("status") or ""))[:20] or "non indiqué"
            max_conn = as_int(info.get("max_connections"))
            active = as_int(info.get("active_cons"))
            exp = as_int(info.get("exp_date"))
            https_port = as_int(server_info.get("https_port"))
            note("Réponse du fournisseur", f"{describe(f)}, en {ms(f.ttfb)}")
            note("Abonnement accepté depuis le VPS (auth)", "OUI" if accepted else "NON")
            note("État annoncé", status)
            if exp:
                note("Expiration annoncée", f"dans {max(0, (exp - time.time()) / 86400):.0f} jours")
            note("Connexions simultanées (permises / en cours)",
                 f"{max_conn if max_conn is not None else '?'} / {active if active is not None else '?'}")
            note("Port https annoncé", str(https_port) if https_port else "aucun")
            formats = info.get("allowed_output_formats")
            formats = [re.sub(r"[^A-Za-z0-9]", "", str(x))[:10] for x in formats] if isinstance(formats, list) else []
            note("Formats de sortie autorisés", ", ".join(x for x in formats[:6] if x) or "non indiqués")
            if active is not None and max_conn is not None and active >= max_conn:
                out("  Attention : toutes les connexions de l'abonnement sont occupées ; les essais de lecture risquent d'échouer.")
    note("Redirections (connexion)", redirect_text(f))
    if not accepted:
        explanation, conclusion = {
            "dns": ("Adresse introuvable (DNS) : probablement une faute de frappe dans l'adresse. Relancez le script.",
                    "adresse introuvable, probablement mal saisie : à relancer (ce n'est pas un blocage)"),
            "network": ("Le serveur IPTV ne répond pas depuis le VPS : port mal saisi, serveur en panne, ou blocage des "
                        "adresses d'hébergeurs.",
                        "pas de réponse : à relancer, puis à comparer avec une mesure depuis la maison"),
            "refused": ("Le fournisseur renvoie un refus : souvent un blocage des adresses d'hébergeurs.",
                        "refus probable du VPS : à confirmer par une mesure depuis la maison"),
            "unexpected": ("Réponse inattendue : adresse ou port peut-être faux.",
                           "réponse inattendue : vérifier l'adresse et relancer"),
            "credentials": ("Identifiants refusés : faute de frappe, ou blocage du VPS (certains fournisseurs répondent ainsi).",
                            "identifiants refusés : vérifier la saisie, puis confirmer par une mesure depuis la maison"),
        }[cause or "unexpected"]
        note("Conclusion", conclusion)
        out()
        out(explanation)
        if cause == "dns":
            return finish()
        out("Un NON ne compte qu'après une deuxième mesure. Pour savoir si c'est le VPS qui est refusé, lancez ce même script")
        out("depuis un ordinateur à la maison (Linux, macOS, ou Windows avec WSL) : OUI à la maison et NON sur le VPS = le")
        out("fournisseur refuse ce VPS (le relais ne pourra pas fonctionner depuis cet hébergeur).")
        return finish()
    note("Conclusion", "le fournisseur accepte cet abonnement depuis le VPS")

    # 2. https
    out("2/5 Le serveur IPTV répond-il en https ?")
    if scheme == "https":
        note("https", "OUI (adresse déjà en https)")
    else:
        port = https_port if https_port and 0 < https_port < 65536 else 443
        netloc = f"[{host}]" if ":" in host else host
        h = api(base=f"https://{netloc}:{port}", keep=200_000, timeout=10)
        if h.error and h.code is None:
            note("https", f"NON ({h.error}, port {'annoncé' if port == https_port else '443'})")
        else:
            ok = False
            try:
                ok = str((json.loads(h.body.decode("utf-8", "replace")).get("user_info") or {}).get("auth")) == "1"
            except (ValueError, AttributeError):
                ok = False
            note("https", ("OUI, certificat valide" if ok else f"répond ({describe(h)}) mais pas l'API attendue"))

    # 3. Catalogue
    out("3/5 Taille du catalogue (peut prendre une minute)…")
    lists = {}
    for action, label, key in (("get_live_streams", "Chaînes", "stream_id"), ("get_vod_streams", "Films", "stream_id"),
                               ("get_series", "Séries", "series_id")):
        c = api(action, keep=300_000_000, timeout=60)
        found = items(c, key) if not c.error else None
        lists[action] = found or []
        if found is None:
            note(f"Catalogue {label}", describe(c))
        else:
            note(f"Catalogue {label}", f"{len(found)} éléments, {c.size / 1e6:.1f} Mo en {c.ttfb + c.seconds:.1f} s")
        c.body = b""

    # 4. Film : avance rapide (Range) et débit
    out("4/5 Film : avance rapide et débit (environ 45 s)…")
    movies = lists["get_vod_streams"]
    chosen = None
    if not movies:
        note("Film", "aucun film dans le catalogue")
    else:
        newest = max(movies, key=lambda m: as_int(m.get("added")) or 0)   # le plus récent, comme le test de la box
        candidates = [newest] + [m for m in (movies[len(movies) // 3], movies[2 * len(movies) // 3]) if m is not newest]
        failures = []
        refused = None
        for movie in candidates:
            ext = re.sub(r"[^A-Za-z0-9]", "", str(movie.get("container_extension") or "")) or "mp4"
            url = f"{server}/movie/{q_user}/{q_pass}/{as_int(movie.get('stream_id'))}.{ext}"
            first = fetch(url, host, headers={"Range": "bytes=0-1023"}, max_bytes=1024, keep=4096)
            time.sleep(3)
            if first.error or first.size == 0:
                failures.append(first.error or f"réponse vide ({describe(first)})")
                refused = refused or first
                continue
            chosen = (url, ext, first)
            break
        if failures:
            note("Film : essais sans réponse avant", ", ".join(failures))
            note("Film : motif du premier refus", refusal(refused))
        if chosen is None:
            note("Film", f"aucun des {len(candidates)} films essayés n'a répondu")
        else:
            url, ext, first = chosen
            note("Film essayé : format", ext.lower())
            total = None
            match = re.search(r"/(\d+)$", first.headers.get("content-range", ""))
            if match:
                total = int(match.group(1))
            note("Film : début (Range)", f"{describe(first)}, réponse en {ms(first.ttfb)}, redirections : {redirect_text(first)}")
            if total:
                note("Film : taille", f"{total / 1e9:.2f} Go")
            if first.code == 206 and total and total > 2_000_000:
                mid = total // 2
                middle = fetch(url, host, headers={"Range": f"bytes={mid}-{mid + 1023}"}, max_bytes=1024)
                ok = middle.code == 206 and middle.size == 1024
                note("Film : avance rapide (Range au milieu)", "OUI" if ok else f"NON ({describe(middle)}, {middle.size} octets)")
                time.sleep(3)
            else:
                note("Film : avance rapide (Range au milieu)", f"NON (le début a répondu {describe(first)}, pas 206)")
            speed = fetch(url, host, max_seconds=30, timeout=20)
            if not speed.size:
                note("Film : débit vers le VPS", f"échec ({speed.error or 'réponse vide'})")
            else:
                cut = f", coupé ({speed.error})" if speed.error else ""
                note("Film : débit vers le VPS",
                     f"{mbit(speed):.1f} Mbit/s sur {speed.seconds:.1f} s (premier octet en {ms(speed.ttfb)}){cut}")

    # 5. Direct : MPEG-TS et HLS
    out("5/5 Direct : flux .ts et HLS .m3u8 (30 s à 3 min)…")
    every = lists["get_live_streams"]
    channels = every[:: max(1, len(every) // 10)][:10]    # 10 chaînes réparties dans la liste
    failures = []
    refused = None
    done = False
    for index, channel in enumerate(channels, start=1):
        base = f"{server}/live/{q_user}/{q_pass}/{as_int(channel.get('stream_id'))}"
        time.sleep(3)
        ts = fetch(f"{base}.ts", host, max_seconds=10, timeout=15, keep=4096)
        ts_reads = ts.size >= 1880                          # moins de 10 paquets MPEG-TS : pas un flux qui lit
        time.sleep(3)
        hls = fetch(f"{base}.m3u8", host, keep=65536, max_bytes=65536, timeout=15)   # format par défaut de la box
        text = hls.body.decode("utf-8", "replace")
        hls_reads = not hls.error and text.lstrip().startswith("#EXTM3U")
        ts_failure = ts.error or f"réponse vide ({describe(ts)})"
        if not ts_reads and not hls_reads:
            failures.append(f"ts {ts_failure} / m3u8 {hls.error or 'pas une liste HLS (' + describe(hls) + ')'}")
            refused = refused or (ts if ts.error else hls)
            continue
        note("Direct : chaîne qui lit", f"essai n°{index} sur {len(channels)}")
        if ts_reads:
            cut = f", coupé ({ts.error})" if ts.error else ""
            note("Direct .ts", f"{describe(ts)}, {mbit(ts):.1f} Mbit/s, redirections : {redirect_text(ts)}{cut}")
        else:
            note("Direct .ts", f"NON ({ts_failure})")
        if not hls_reads:
            note("Direct HLS .m3u8", f"NON ({describe(hls)})")
        else:
            uris = [line.strip() for line in text.splitlines() if line.strip() and not line.startswith("#")]
            variants = text.count("#EXT-X-STREAM-INF")
            absolute = [u for u in uris if re.match(r"(?i)^https?://", u)]
            other = any((urllib.parse.urlsplit(u).hostname or "").lower() != host for u in absolute)
            kind = "absolues" if absolute and len(absolute) == len(uris) else ("relatives" if not absolute else "mélangées")
            note("Direct HLS .m3u8",
                 f"OUI, {'liste de qualités (' + str(variants) + ')' if variants else 'liste de segments'}, "
                 f"adresses {kind}{', vers un autre serveur' if other else ''}, redirections : {redirect_text(hls)}")
            if uris:
                target = urllib.parse.urljoin(hls.final_url or f"{base}.m3u8", uris[0])
                if variants:
                    sub = fetch(target, host, keep=65536, max_bytes=65536, timeout=15)
                    sub_uris = [l.strip() for l in sub.body.decode("utf-8", "replace").splitlines() if l.strip() and not l.startswith("#")]
                    target = urllib.parse.urljoin(sub.final_url or target, sub_uris[0]) if sub_uris else None
                if target:
                    seg = fetch(target, host, max_seconds=10, timeout=15)
                    note("Direct : premier segment HLS", f"{describe(seg)}, {seg.size / 1e6:.1f} Mo, {mbit(seg):.1f} Mbit/s")
        done = True
        break
    if failures:
        note("Direct : essais sans réponse avant", ", ".join(failures))
        note("Direct : motif du premier refus", refusal(refused))
    if not channels:
        note("Direct", "aucune chaîne dans le catalogue")
    elif not done:
        note("Direct", f"aucune des {len(channels)} chaînes essayées n'a répondu")
    if movies and channels and chosen is None and not done:
        note("Conclusion lecture", "rien ne lit depuis le VPS alors que l'abonnement est accepté : comparer avec la box "
                                   "à la maison avant de conclure")
        out()
        out("Aucun film ni aucune chaîne ne lit depuis le VPS, alors que l'abonnement et le catalogue répondent. Essayez")
        out("sur la box, à la maison, des films et des chaînes : si la box lit (mêmes adresses de lecture, même identité),")
        out("le fournisseur refuse la lecture depuis ce VPS et le relais ne pourra pas fonctionner depuis cet hébergeur.")
        out("Le motif du premier refus (nettoyé, sans adresse) est dans le résumé.")
    return finish()


def finish():
    out()
    out("----- RÉSUMÉ À COPIER DANS LE TICKET #175 (sans adresse ni identifiant) -----")
    for line in SUMMARY:
        out(line)
    out("----- FIN DU RÉSUMÉ -----")
    out("Ajoutez à la main : hébergeur, ville du VPS, offre (vCPU, mémoire, débit annoncé).")
    return 0


try:
    sys.exit(main())
except KeyboardInterrupt:
    print("\nMesure interrompue.")
    sys.exit(130)
except Exception as e:  # noqa: BLE001 — jamais le message ni la pile (ils pourraient contenir l'adresse)
    print(f"Erreur inattendue ({type(e).__name__}). Rien n'a été enregistré.")
    sys.exit(1)
PY

exec python3 -I -B -c "$TAYEF_MEASURE_PY" "$@"
