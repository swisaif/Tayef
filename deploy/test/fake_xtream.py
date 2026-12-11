"""Faux serveur Xtream local pour essayer `deploy/measure.sh` (ticket #175), sans aucun vrai fournisseur.

Identifiants de test seulement : fixture_user / fixture_password_not_real. Modes : `ok` (défaut), `blocked` (page HTML
403, comme un fournisseur qui refuse les adresses de centres de données), `m3u8only` (Direct refusé en `.ts`, lu en
`.m3u8`), `noplay` (abonnement et catalogue acceptés, mais toute lecture refusée avec un message qui contient une
adresse IP, une URL et les identifiants : le script doit les retirer, #236).

    python3 fake_xtream.py --port 18080 [--tls-port 18443 --cert c.pem --key k.pem] [--mode ok|blocked|m3u8only|noplay]
"""
import argparse
import json
import re
import ssl
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

USER, PASSWORD = "fixture_user", "fixture_password_not_real"
MOVIE_SIZE = 8_000_000
ARGS = None


def movie_bytes(start, end):
    return bytes((i * 31) & 0xFF for i in range(start, end + 1))


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def version_string(self):   # en-tête Server ; en mode noplay, avec une adresse IP que le script doit retirer
        return "FakeXtream/1.0 (203.0.113.9)" if ARGS.mode == "noplay" else "FakeXtream/1.0"

    def send(self, code, body, ctype="application/json", headers=None):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        parts = urllib.parse.urlsplit(self.path)
        if ARGS.mode == "blocked":
            return self.send(403, b"<!DOCTYPE html><html><body>Access denied</body></html>", "text/html")
        if parts.path == "/player_api.php":
            return self.api(urllib.parse.parse_qs(parts.query))
        m = re.match(r"^/(movie|live|lb/movie)/([^/]+)/([^/]+)/(.+)$", parts.path)
        if not m:
            return self.send(404, b"not found", "text/plain")
        kind, user, password, rest = m.groups()
        if urllib.parse.unquote(user) != USER or urllib.parse.unquote(password) != PASSWORD:
            return self.send(401, b"", "text/plain")
        if ARGS.mode == "noplay" and kind == "movie":
            page = (f"<html><head><style>body {{ color: red }}</style></head><body><h1>Access denied</h1><p>Client "
                    f"203.0.113.9 ({USER}) refused: see http://127.0.0.1:{ARGS.port}/help or write to admin@example.invalid, "
                    f"panel iptv.example.invalid, password {PASSWORD}</p></body></html>")
            return self.send(404, page.encode(), "text/html")
        if ARGS.mode == "noplay" and kind == "live":
            return self.send(511, b"Your IP 2001:db8::7 is not allowed (country GB)", "text/plain")
        if kind == "movie":   # redirection vers le même hôte, comme un répartiteur de charge
            return self.send(302, b"", "text/plain", {"Location": f"/lb/movie/{user}/{password}/{rest}"})
        if kind == "lb/movie":
            if rest.startswith("599."):   # film le plus récent hors service : le script doit en essayer un autre
                return self.send(404, b"", "text/plain")
            return self.movie()
        if rest.startswith("seg/"):   # segment HLS (adresse relative à la liste)
            return self.send(200, b"\x47" * 1_000_000, "video/mp2t")
        stream_id, ext = rest.split(".", 1)
        if stream_id == "1":     # première chaîne hors service : le script doit passer à la suivante
            return self.send(404, b"", "text/plain")
        if stream_id == "4":   # chaîne qui répond 200 sans rien envoyer (ni .ts ni .m3u8) : ce n'est pas un succès
            return self.send(200, b"", "video/mp2t")
        if ARGS.mode == "m3u8only" and ext == "ts":   # abonnement limité au HLS : le .ts est refusé
            return self.send(511, b"", "text/plain")
        if ext == "m3u8":
            playlist = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nseg/1.ts\n#EXTINF:4,\nseg/2.ts\n"
            return self.send(200, playlist.encode(), "application/vnd.apple.mpegurl", {})
        return self.live_ts()

    def api(self, query):
        if query.get("username", [""])[0] != USER or query.get("password", [""])[0] != PASSWORD:
            return self.send(200, json.dumps({"user_info": {"auth": 0}}).encode())
        action = query.get("action", [None])[0]
        if action is None:
            body = {
                "user_info": {"username": USER, "password": PASSWORD, "auth": 1, "status": "Active",
                              "exp_date": str(int(time.time()) + 30 * 86400), "max_connections": "1", "active_cons": "0",
                              "allowed_output_formats": ["m3u8"] if ARGS.mode == "m3u8only" else ["m3u8", "ts"]},
                "server_info": {"url": "127.0.0.1", "port": str(ARGS.port), "https_port": str(ARGS.tls_port or ""),
                                "server_protocol": "http"},
            }
        elif action == "get_live_streams":
            body = [{"num": i, "name": f"Chaîne {i}", "stream_id": i, "category_id": "1"} for i in range(1, 40)]
        elif action == "get_vod_streams":
            body = [{"name": f"Film {i}", "stream_id": 100 + i, "added": str(1_700_000_000 + i),
                     "container_extension": "mkv", "category_ids": [1, 2]} for i in range(1, 500)]
        elif action == "get_series":
            body = [{"name": f"Série {i}", "series_id": 900 + i, "backdrop_path": ["x"]} for i in range(1, 80)]
        else:
            body = []
        return self.send(200, json.dumps(body).encode())

    def movie(self):
        header = self.headers.get("Range")
        if header:
            m = re.match(r"bytes=(\d+)-(\d*)", header)
            start = int(m.group(1))
            end = min(int(m.group(2)) if m.group(2) else MOVIE_SIZE - 1, MOVIE_SIZE - 1)
            return self.send(206, movie_bytes(start, end), "video/x-matroska",
                             {"Accept-Ranges": "bytes", "Content-Range": f"bytes {start}-{end}/{MOVIE_SIZE}"})
        return self.send(200, movie_bytes(0, MOVIE_SIZE - 1), "video/x-matroska", {"Accept-Ranges": "bytes"})

    def live_ts(self):
        self.send_response(200)
        self.send_header("Content-Type", "video/mp2t")
        self.send_header("Connection", "close")
        self.end_headers()
        end = time.monotonic() + 12
        try:
            while time.monotonic() < end:
                self.wfile.write(b"\x47" * 65536)
                time.sleep(0.05)
        except (BrokenPipeError, ConnectionResetError):
            pass
        self.close_connection = True


def main():
    global ARGS
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--tls-port", type=int)
    parser.add_argument("--cert")
    parser.add_argument("--key")
    parser.add_argument("--mode", default="ok", choices=["ok", "blocked", "m3u8only", "noplay"])
    ARGS = parser.parse_args()
    if ARGS.tls_port:
        tls = ThreadingHTTPServer(("127.0.0.1", ARGS.tls_port), Handler)
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(ARGS.cert, ARGS.key)
        tls.socket = context.wrap_socket(tls.socket, server_side=True)
        threading.Thread(target=tls.serve_forever, daemon=True).start()
    ThreadingHTTPServer(("127.0.0.1", ARGS.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
