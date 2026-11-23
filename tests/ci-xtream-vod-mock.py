#!/usr/bin/env python3
"""Xtream-style server for the movies (VOD) test: categories, movie list, movie details, posters and real movie files."""
import json, os, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

ROOT, FIXTURES, LOG = sys.argv[1], sys.argv[2], sys.argv[3]
USER, PASS = "test", "secret"
FILES = {"101.mp4": "single-audio-arabic-subs.mp4", "102.mkv": "arabic-and-english.mkv"}

def fixture(name):
    with open(os.path.join(FIXTURES, name), encoding="utf-8") as f:
        return json.load(f)

class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def _log(self, code):
        with open(LOG, "a") as f:
            f.write("%d %s\n" % (code, self.path.replace(PASS, "***")))
    def _send(self, code, body, ctype, extra=None):
        self._log(code)
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        for k, v in (extra or {}).items(): self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD": self.wfile.write(body)
    def do_HEAD(self): self.do_GET()
    def do_GET(self):
        u = urlparse(self.path); q = parse_qs(u.query)
        if u.path == "/player_api.php":
            if q.get("username") != [USER] or q.get("password") != [PASS]:
                return self._send(401, b"{}", "application/json")
            action = (q.get("action") or [""])[0]
            if action == "get_vod_categories": body = fixture("vod_categories.json")
            elif action == "get_vod_streams": body = fixture("vod_streams.json")
            elif action == "get_vod_info":
                vid = (q.get("vod_id") or [""])[0]
                body = fixture("vod_info.json") if vid == "102" else {"info": [], "movie_data": {"stream_id": int(vid or 0), "container_extension": "mp4"}}
            elif action == "get_live_streams": body = []
            elif action == "": body = {"user_info": {"auth": 1, "status": "Active"}, "server_info": {}}
            else: return self._send(404, b"{}", "application/json")
            return self._send(200, json.dumps(body, ensure_ascii=False).encode("utf-8"), "application/json")
        if u.path.startswith("/posters/"):
            full = os.path.join(ROOT, "posters", os.path.basename(u.path))
            if os.path.isfile(full): return self._send(200, open(full, "rb").read(), "image/png")
        parts = u.path.strip("/").split("/")
        if len(parts) == 4 and parts[0] == "movie" and parts[1] == USER and parts[2] == PASS and parts[3] in FILES:
            full = os.path.join(ROOT, FILES[parts[3]])
            data = open(full, "rb").read()
            ctype = "video/x-matroska" if full.endswith(".mkv") else "video/mp4"
            rng = self.headers.get("Range")
            if rng and rng.startswith("bytes="):
                start_s, _, end_s = rng[6:].partition("-")
                start = int(start_s or 0); end = int(end_s) if end_s else len(data) - 1
                end = min(end, len(data) - 1)
                return self._send(206, data[start:end + 1], ctype, {"Content-Range": "bytes %d-%d/%d" % (start, end, len(data)), "Accept-Ranges": "bytes"})
            return self._send(200, data, ctype, {"Accept-Ranges": "bytes"})
        self._send(404, b"not found", "text/plain")

ThreadingHTTPServer(("127.0.0.1", 8099), H).serve_forever()
