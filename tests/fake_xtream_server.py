#!/usr/bin/env python3
"""Local stand-in for a subscription's Xtream live API, used only by the emulator test of the «البث المباشر» tab.

It serves: three normal categories and two adult ones; a small category with two adult channels mixed in;
and one very large category whose list is well over 20 MB, sent in pieces, to prove nothing refuses a big subscription.
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

USER, PASSWORD = "tester", "secret"
BIG_COUNT = 30000
PADDING = "x" * 700  # extra fields a real panel sends; the app must skip them without keeping them

CATEGORIES = [
    {"category_id": "11", "category_name": "القنوات السعودية", "parent_id": 0},
    {"category_id": "12", "category_name": "XXX Adults", "parent_id": 0},
    {"category_id": "13", "category_name": "الرياضة", "parent_id": 0},
    {"category_id": "14", "category_name": "للكبار فقط +18", "parent_id": 0},
    {"category_id": "15", "category_name": "قسم كبير جدًا", "parent_id": 0},
]

SMALL = [
    {"num": i + 1, "name": name, "stream_type": "live", "stream_id": 1000 + i, "stream_icon": "",
     "epg_channel_id": None, "added": "1700000000", "is_adult": adult, "category_id": "11",
     "custom_sid": "", "tv_archive": 0, "direct_source": "", "container_extension": "m3u8"}
    for i, (name, adult) in enumerate([
        ("السعودية الأولى", "0"), ("الإخبارية", "0"), ("SBC", "0"), ("روتانا خليجية", "0"),
        ("Hot Night +18", "0"), ("Late show", "1"), ("MBC 1", "0"), ("قناة القرآن الكريم", "0"),
        ("قناة السنة النبوية", "0"), ("ذكريات", "0"), ("Essex TV", "0"), ("أجيال", "0"),
    ])
]
SPORTS = [
    {"num": i + 1, "name": "رياضة %d" % (i + 1), "stream_type": "live", "stream_id": 2000 + i,
     "stream_icon": "", "is_adult": 0, "category_id": "13", "container_extension": "ts"}
    for i in range(6)
]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stdout.write("fake-xtream: " + (fmt % args) + "\n")
        sys.stdout.flush()

    def send_json(self, value):
        body = json.dumps(value, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def send_big(self, category):
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()
        sent = 0

        def chunk(data):
            nonlocal sent
            sent += len(data)
            self.wfile.write(b"%X\r\n" % len(data) + data + b"\r\n")

        chunk(b"[")
        piece = []
        for i in range(BIG_COUNT):
            item = {"num": i + 1, "name": "قناة رقم %d" % (i + 1), "stream_type": "live", "stream_id": 100000 + i,
                    "stream_icon": "", "is_adult": "0", "category_id": category, "container_extension": "m3u8",
                    "direct_source": PADDING}
            piece.append(("," if i else "") + json.dumps(item, ensure_ascii=False))
            if len(piece) == 500:
                chunk("".join(piece).encode("utf-8"))
                piece = []
        if piece:
            chunk("".join(piece).encode("utf-8"))
        chunk(b"]")
        self.wfile.write(b"0\r\n\r\n")
        self.log_message("big category sent %d bytes", sent)

    def do_GET(self):
        url = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(url.query).items()}
        if url.path != "/player_api.php":
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if q.get("username") != USER or q.get("password") != PASSWORD:
            self.send_json({"user_info": {"auth": 0}})
            return
        action = q.get("action", "")
        if action == "get_live_categories":
            self.send_json(CATEGORIES)
        elif action == "get_live_streams":
            category = q.get("category_id", "")
            if category == "11":
                self.send_json(SMALL)
            elif category == "13":
                self.send_json(SPORTS)
            elif category == "15":
                self.send_big(category)
            else:
                self.send_json([])
        else:
            self.send_json([])


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8765
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
