#!/usr/bin/env python3
"""Local stand-in for a subscription's Xtream live API, used only by the emulator test of the «البث المباشر» tab.

It serves: three normal categories and two adult ones; a small category with two adult channels mixed in;
and one very large category whose list is well over 20 MB, sent in pieces, to prove nothing refuses a big subscription.
"""
import base64
import json
import os
import struct
import sys
import time
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

USER, PASSWORD = "tester", "secret"
FILMS_DIR = os.environ.get("TEST_FILMS_DIR", "")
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

MOVIE_CATEGORIES = [
    {"category_id": "31", "category_name": "أفلام عربية", "parent_id": 0},
    {"category_id": "32", "category_name": "Adult Movies 18+", "parent_id": 0},
    {"category_id": "33", "category_name": "أفلام أجنبية", "parent_id": 0},
    {"category_id": "34", "category_name": "مكتبة أفلام كبيرة", "parent_id": 0},
]
MOVIE_BIG_COUNT = 20000


def movie(i, name, category, adult="0", ext="mp4"):
    return {"num": i + 1, "name": name, "stream_type": "movie", "stream_id": 5000 + i,
            "stream_icon": "http://10.0.2.2:8765/poster/%d.png" % (i % 6), "rating": "7.1", "added": "1700000000",
            "is_adult": adult, "category_id": category, "container_extension": ext, "custom_sid": "", "direct_source": ""}


ARABIC_MOVIES = [movie(i, n, "31", a, e) for i, (n, a, e) in enumerate([
    ("الرسالة", "0", "mp4"), ("عمر المختار", "0", "mkv"), ("Night Desire XXX", "0", "mp4"),
    ("الكيف", "0", "mp4"), ("Private film", "1", "mp4"), ("الإرهاب والكباب", "0", "avi"),
    ("ولاد رزق", "0", "mp4"), ("الفيل الأزرق", "0", "mkv"),
])]

SERIES_CATEGORIES = [
    {"category_id": "41", "category_name": "مسلسلات خليجية", "parent_id": 0},
    {"category_id": "42", "category_name": "XXX Series", "parent_id": 0},
    {"category_id": "43", "category_name": "مسلسلات تركية", "parent_id": 0},
    {"category_id": "44", "category_name": "مكتبة مسلسلات كبيرة", "parent_id": 0},
]
SERIES_BIG_COUNT = 15000


def series_row(i, name, category):
    return {"num": i + 1, "name": name, "series_id": 7000 + i, "cover": "http://10.0.2.2:8765/poster/%d.png" % (i % 6),
            "plot": "", "rating": "8", "category_id": category, "last_modified": "1700000000"}


GULF_SERIES = [series_row(i, n, "41") for i, n in enumerate(["طاش ما طاش", "درب الزلق", "Sexy Nights 18+", "العاصوف", "خيوط المعازيب"])]


def series_info(series_id):
    def episode(eid, num, season, title, ext="mkv"):
        return {"id": str(eid), "episode_num": num, "title": title, "container_extension": ext, "season": season,
                "info": {"movie_image": "http://10.0.2.2:8765/poster/%d.png" % (num % 6), "duration": "00:45:00", "plot": PADDING},
                "added": "1700000000", "direct_source": ""}
    return {
        "seasons": [{"season_number": 2, "name": "الموسم 2", "cover": "http://10.0.2.2:8765/poster/4.png"},
                    {"season_number": 1, "name": "الموسم 1", "cover": "http://10.0.2.2:8765/poster/3.png"}],
        "info": {"name": "طاش ما طاش", "cover": BIG % 1, "plot": "مسلسل كوميدي سعودي يتناول قضايا المجتمع بأسلوب ساخر.",
                 "genre": "كوميديا", "releaseDate": "1993-01-01", "rating": "8.7", "episode_run_time": "30", "backdrop_path": []},
        "episodes": {
            "2": [episode(9011, 2, 2, "الحلقة الثانية من الموسم الثاني"), episode(9010, 1, 2, "بداية الموسم الثاني")],
            "1": [episode(9001, 1, 1, "البداية"), episode(9003, 3, 1, "الختام", "mp4"), episode(9002, 2, 1, "طاش ما طاش")],
        },
    }

BIG = "http://10.0.2.2:8765/poster/big-%d.png"
MOVIE_INFO = {
    "5000": {"name": "الرسالة", "o_name": "The Message", "cover_big": BIG % 0, "movie_image": BIG % 0, "releasedate": "1976-03-09",
             "rating": "8.2", "rating_5based": 4.1, "duration_secs": 10620, "duration": "02:57:00", "genre": "دراما، تاريخ",
             "plot": "قصة بداية الدعوة الإسلامية في مكة والهجرة إلى المدينة، كما رواها المخرج مصطفى العقاد.", "backdrop_path": [BIG % 0]},
    "5001": {"name": "عمر المختار", "cover_big": "", "releasedate": "1981", "rating": "0", "duration_secs": 0, "duration": "", "genre": "", "plot": ""},
    "5003": {"name": "الكيف", "cover_big": BIG % 2, "releasedate": "1985-05-01", "rating": "7.9", "duration": "01:45:00", "genre": "كوميديا", "plot": "أخوان وتجربة تنقلب عليهما."},
    "5005": {"name": "الإرهاب والكباب", "cover_big": BIG % 3, "year": "1992", "rating": "8.1", "duration_secs": 6300, "genre": "كوميديا", "plot": "يوم واحد في مجمع التحرير."},
    "5006": {"name": "ولاد رزق", "cover_big": BIG % 4, "year": "2015", "genre": "Action", "is_adult": "1", "plot": "test"},
    "5007": {"name": "الفيل الأزرق", "cover_big": BIG % 5, "year": "2014", "rating": "8", "duration": "02:50:00", "genre": "إثارة"},
}

# A second account («sport») whose subscription has the broadcasters' sports sections, for the match center test.
SPORT_CATEGORIES = [
    {"category_id": "71", "category_name": "STC EXCLUSIVE ᴴᴰ"},
    {"category_id": "72", "category_name": "AR| beIN SPORTS"},
    {"category_id": "73", "category_name": "M: STARZPLAY SPORT"},
    {"category_id": "74", "category_name": "XXX Adults"},
    {"category_id": "75", "category_name": "أفلام عربية"},
    {"category_id": "76", "category_name": "FR| beIN SPORTS"},
]
SPORT_STREAMS = {
    "71": [("199", "##### STC #####"), ("101", "THMANYAH.1"), ("102", "THMANYAH.2 HD"), ("103", "F: THMANYAH.2 SD"),
           ("141", "STC: STC TV SPORTS 1 ᴴᴰ"), ("142", "STC: STC TV SPORTS 2 ᴴᴰ")],
    "72": [("121", "AR| beIN SPORTS 1 HD"), ("122", "AR| beIN SPORTS 2 HD"), ("129", "BEIN OD FILMS 1"), ("128", "beIN SPORTS CONNECT"), ("152", "TR: beIN SPORTS 1")],
    "73": [("130", "M: STARZPLAY SPORT"), ("131", "STARZPLAY SPORTS 1"), ("132", "STARZPLAY SPORTS 2")],
    "74": [("666", "XXX Hot")],
    "75": [("777", "Arabic film channel")],
    "76": [("151", "FR| beIN SPORTS 1 HD"), ("153", "FR| beIN SPORTS 2 HD")],
}
# id → (title, starts in minutes from now, ends in minutes from now); the match test puts Al Hilal × Al Nassr 20 minutes
# ahead and Juventus × Roma 10 minutes in.
SPORT_GUIDES = {
    "101": ("Al Ahli vs Al Fateh", -30, 120), "102": ("Roshn League: Al Hilal vs Al Nassr", 0, 150), "103": ("Roshn League: Al Hilal vs Al Nassr", 0, 150),
    "141": ("Rugby: Italy v France", -60, 90), "142": ("Serie A: Lazio vs Napoli", -20, 100), "131": ("STARZPLAY SPORTS - Live", -120, 240),
    "130": ("Serie A: Juventus vs Roma", -15, 110), "121": ("Premier League: Arsenal v Chelsea", -60, 60),
}
DEAD_STREAMS = {"102"}

# Two more accounts («big», and «bigslow» whose guides take 12 seconds) with a big subscription like a real panel's:
# about 30,000 channels in 211 sections, a big guide for each channel (40 programmes with long descriptions), and a
# server that takes 0.3 s for each list. Thmanyah's channels sit in «KSA| SPORTS», a section of no broadcaster's
# name, among 500 channels; Al Qadsiah × Al Fateh is on Thmanyah 2's guide 15 minutes ahead (the match test puts its
# kickoff 20 minutes ahead), Thmanyah 1 shows another match.
BIG_ACCOUNTS = ("big", "bigslow")

# Stand-ins for the three sites the match center reads the channel from (Yallakora, Kooora's schedule, FotMob's TV
# guide), relative to now as the match test puts its matches: Al Hilal × Al Nassr and Al Qadsiah × Al Fateh 20 minutes
# ahead, Juventus × Roma 10 minutes in, Arsenal × Chelsea 3 hours ahead. Under /empty the same pages list nothing.
# (FotMob's real page could not be looked at from here: this stand-in only follows what the reader looks for.)
def site_matches():
    now = time.time()
    return [("yalla", "الهلال", "النصر", "ثمانية 1", now + 20 * 60), ("yalla", "القادسية", "الفتح", "ثمانية 2", now + 20 * 60),
            ("kooora", "أرسنال", "تشيلسي", "beIN SPORTS", now + 180 * 60), ("fotmob", "يوفنتوس", "روما", "STARZPLAY SPORTS 2", now - 10 * 60)]


def iso_utc(t):
    return time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime(t))


def site_page(path, empty):
    rows = [] if empty else site_matches()
    if path.endswith("/yallakora/match-center"):
        cards = ""
        for site, home, away, channel, at in rows:
            if site != "yalla":
                continue
            cairo = time.strftime("%H:%M", time.gmtime(at + 2 * 3600))   # (Cairo is UTC+2 in December)
            cards += ('<a href="/match?liveScoreMatchId="%d" class="future"><div class="teamA"><p>%s</p></div>'
                      '<div class="MResult"><span class="time">%s</span></div><div class="teamB"><p>%s</p></div>'
                      '<div class="channel icon-channel">%s</div></a>') % (abs(hash(home)) % 100000, home, cairo, away, channel)
        return '<html><body><div class="1 matchCard"><h2>دوري روشن السعودي</h2>%s</div></body></html>' % cards
    if path.endswith("/kooora/schedule"):
        events = [{"name": "%s ضد %s" % (h, a), "startDate": iso_utc(at), "schedule": [{"name": c}]} for site, h, a, c, at in rows if site == "kooora"]
        data = {"props": {"pageProps": {"data": {"scheduleGroups": [{"events": events}]}}}}
    else:
        matches = [{"home": {"name": h}, "away": {"name": a}, "status": {"utcTime": iso_utc(at)}, "stations": [{"name": c}]} for site, h, a, c, at in rows if site == "fotmob"]
        data = {"props": {"pageProps": {"tvGuide": {"leagues": [{"name": "Serie A", "matches": matches}]}}}}
    return '<html><body><script id="__NEXT_DATA__" type="application/json">%s</script></body></html>' % json.dumps(data, ensure_ascii=False)
BIG_CATEGORIES = [{"category_id": "900", "category_name": "KSA| SPORTS", "parent_id": 0}]
BIG_CATEGORIES += [{"category_id": str(1000 + i), "category_name": "EN| SPORTS %d" % (i + 1), "parent_id": 0} for i in range(30)]
BIG_CATEGORIES += [{"category_id": str(2000 + i), "category_name": ("EN| ENTERTAINMENT %d" if i % 2 else "أفلام %d") % (i + 1), "parent_id": 0} for i in range(180)]
BIG_THMANYAH = [("900001", "KSA| THMANYAH 1 HD"), ("900002", "KSA| THMANYAH 2 HD"), ("900003", "KSA| THMANYAH 3 HD"), ("900004", "KSA| THMANYAH 4 HD")]


def big_streams(cat):
    c = int(cat or 0)
    if c == 900:
        rows = BIG_THMANYAH[:2] + [(str(910000 + i), "KSA| SPORT CHANNEL %d HD" % i) for i in range(250)] + BIG_THMANYAH[2:] + \
            [(str(910300 + i), "KSA| SPORT CHANNEL %d FHD" % i) for i in range(244)]
    elif 1000 <= c < 1030:
        rows = [(str(c * 1000 + i), "EN| SKY SPORTS %d-%d HD" % (c - 999, i)) for i in range(400)]
    elif 2000 <= c < 2180:
        rows = [(str(c * 1000 + i), "EN| CHANNEL %d-%d" % (c - 1999, i)) for i in range(100)]
    else:
        rows = []
    return [{"num": n + 1, "name": name, "stream_type": "live", "stream_id": int(i), "stream_icon": "http://10.0.2.2:8765/poster/%d.png" % (n % 6),
             "epg_channel_id": "ch%s.tv" % i, "added": "1700000000", "is_adult": 0, "category_id": str(c), "category_ids": [c],
             "custom_sid": "", "tv_archive": 0, "direct_source": "", "tv_archive_duration": 0} for n, (i, name) in enumerate(rows)]


def big_guide(sid):
    now = int(time.time())
    special = {"900001": "دوري روشن السعودي: الهلال × النصر", "900002": "دوري روشن السعودي: القادسية × الفتح"}
    items = []
    for k in range(40):
        start = now - 2 * 3600 + k * 3600
        title = "برنامج رياضي %d" % k
        if special.get(sid) and start <= now + 15 * 60 < start + 3600:
            start, stop = now + 15 * 60, now + 140 * 60
            title = special[sid]
        else:
            stop = start + 3600
        items.append({"id": str(k), "epg_id": "1", "title": base64.b64encode(title.encode("utf-8")).decode("ascii"), "lang": "ar",
                      "start": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(start)), "end": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(stop)),
                      "description": base64.b64encode(("وصف طويل للبرنامج " * 60).encode("utf-8")).decode("ascii"),
                      "channel_id": "ch%s.tv" % sid, "start_timestamp": str(start), "stop_timestamp": str(stop)})
    return {"epg_listings": items}


def poster(index, width=200, height=300):
    colors = [(32, 92, 160), (160, 60, 40), (40, 140, 90), (150, 120, 30), (110, 50, 150), (30, 120, 140)]
    r, g, b = colors[index % len(colors)]
    rows = b"".join(b"\x00" + bytes((r, g, b)) * width for _ in range(height))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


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

    def send_big_movies(self, category):
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()

        def chunk(data):
            self.wfile.write(b"%X\r\n" % len(data) + data + b"\r\n")

        chunk(b"[")
        piece = []
        for i in range(MOVIE_BIG_COUNT):
            item = movie(100 + i, "فيلم رقم %d" % (i + 1), category)
            item["plot"] = PADDING
            piece.append(("," if i else "") + json.dumps(item, ensure_ascii=False))
            if len(piece) == 500:
                chunk("".join(piece).encode("utf-8"))
                piece = []
        if piece:
            chunk("".join(piece).encode("utf-8"))
        chunk(b"]")
        self.wfile.write(b"0\r\n\r\n")

    def send_big_series(self, category):
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()

        def chunk(data):
            self.wfile.write(b"%X\r\n" % len(data) + data + b"\r\n")

        chunk(b"[")
        piece = []
        for i in range(SERIES_BIG_COUNT):
            item = series_row(100 + i, "مسلسل رقم %d" % (i + 1), category)
            item["plot"] = PADDING + "x" * 700
            piece.append(("," if i else "") + json.dumps(item, ensure_ascii=False))
            if len(piece) == 500:
                chunk("".join(piece).encode("utf-8"))
                piece = []
        if piece:
            chunk("".join(piece).encode("utf-8"))
        chunk(b"]")
        self.wfile.write(b"0\r\n\r\n")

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

    def send_film(self, path, slow=False):
        # Real test films (tests/make_test_films.sh) with byte ranges, so the player can move through them.
        size = os.path.getsize(path)
        start, end = 0, size - 1
        header = self.headers.get("Range", "")
        if header.startswith("bytes="):
            first, _, last = header[6:].split(",")[0].partition("-")
            if first:
                start = int(first)
                end = int(last) if last else size - 1
            elif last:
                start = max(0, size - int(last))
            end = min(end, size - 1)
            self.send_response(206)
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        else:
            self.send_response(200)
        self.send_header("Content-Type", "video/x-matroska")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        with open(path, "rb") as f:
            f.seek(start)
            left = end - start + 1
            try:
                while left > 0:
                    data = f.read(min(4096 if slow else 65536, left))
                    if not data:
                        break
                    self.wfile.write(data)
                    left -= len(data)
                    if slow:
                        time.sleep(0.1)
            except (BrokenPipeError, ConnectionResetError):
                pass

    def do_GET(self):
        url = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(url.query).items()}
        if url.path.startswith("/poster/"):
            leaf = url.path.rsplit("/", 1)[1].split(".")[0]
            body = poster(int(leaf[4:]), 400, 600) if leaf.startswith("big-") else poster(int(leaf or 0))
            self.send_response(200)
            self.send_header("Content-Type", "image/png")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        film = FILMS_DIR and url.path.startswith("/movie/tester/secret/") and url.path.rsplit("/", 1)[1]
        if film in ("6001.mkv", "6002.mkv"):
            self.send_film(os.path.join(FILMS_DIR, film))
            return
        if film == "6012.mkv":
            # The same film as 6002 sent slowly (about 40 KB/s, below its bitrate), so the player has to wait for data.
            self.send_film(os.path.join(FILMS_DIR, "6002.mkv"), slow=True)
            return
        if url.path.startswith("/movie/") or url.path.startswith("/series/"):
            # The test only needs to see that the player asked for the film; no video is served.
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if url.path.endswith(("/yallakora/match-center", "/kooora/schedule", "/fotmob/tv-guide")):
            body = site_page(url.path, url.path.startswith("/empty/")).encode("utf-8")
            self.log_message("site %s", url.path)
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if any(url.path.startswith("/live/%s/secret/" % u) for u in BIG_ACCOUNTS):
            body = b"\x47" + b"\x00" * 187
            self.send_response(200)
            self.send_header("Content-Type", "video/mp2t")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if url.path.startswith("/live/sport/secret/"):
            sid = url.path.rsplit("/", 1)[1].split(".")[0]
            if sid in DEAD_STREAMS or not any(sid == i for streams in SPORT_STREAMS.values() for i, _ in streams):
                self.send_response(404)
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
            body = b"\x47" + b"\x00" * 187   # one MPEG-TS packet: the stream answers
            self.send_response(200)
            self.send_header("Content-Type", "video/mp2t")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if url.path != "/player_api.php":
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if q.get("username") not in (USER, "sport") + BIG_ACCOUNTS or q.get("password") != PASSWORD:
            self.send_json({"user_info": {"auth": 0}})
            return
        action = q.get("action", "")
        if q.get("username") in BIG_ACCOUNTS:
            if action == "get_live_categories":
                time.sleep(0.3)
                self.send_json(BIG_CATEGORIES)
            elif action == "get_live_streams":
                time.sleep(0.3)
                self.log_message("big section %s", q.get("category_id", "all"))
                if not q.get("category_id"):
                    rows = []
                    for cat in BIG_CATEGORIES:
                        rows += big_streams(cat["category_id"])
                    self.send_json(rows)
                else:
                    self.send_json(big_streams(q.get("category_id", "")))
            elif action == "get_short_epg":
                if q.get("username") == "bigslow":
                    time.sleep(12)
                self.log_message("big epg %s", q.get("stream_id", ""))
                try:
                    self.send_json(big_guide(q.get("stream_id", "")))
                except (BrokenPipeError, ConnectionResetError):
                    pass
            else:
                self.send_json([])
            return
        if q.get("username") == "sport":
            if action == "get_live_categories":
                self.send_json(SPORT_CATEGORIES)
            elif action == "get_live_streams":
                cat = q.get("category_id", "")
                self.send_json([{"num": n + 1, "name": name, "stream_type": "live", "stream_id": int(i), "stream_icon": "", "category_id": cat}
                                for n, (i, name) in enumerate(SPORT_STREAMS.get(cat, []))])
            elif action == "get_short_epg":
                sid = q.get("stream_id", "")
                g = SPORT_GUIDES.get(sid)
                now = int(time.time())
                items = [] if not g else [{"id": "1", "title": base64.b64encode(g[0].encode("utf-8")).decode("ascii"),
                                           "start_timestamp": str(now + g[1] * 60), "stop_timestamp": str(now + g[2] * 60)}]
                self.log_message("epg %s", sid)
                self.send_json({"epg_listings": items})
            else:
                self.send_json([])
            return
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
        elif action == "get_series_categories":
            self.send_json(SERIES_CATEGORIES)
        elif action == "get_series":
            category = q.get("category_id", "")
            if category == "41":
                self.send_json(GULF_SERIES)
            elif category == "44":
                self.send_big_series(category)
            else:
                self.send_json([])
        elif action == "get_series_info":
            self.send_json(series_info(q.get("series_id", "")))
        elif action == "get_vod_info":
            vod = q.get("vod_id", "")
            self.send_json({"info": MOVIE_INFO.get(vod, {}), "movie_data": {"stream_id": int(vod or 0), "name": MOVIE_INFO.get(vod, {}).get("name", "")}})
        elif action == "get_vod_categories":
            self.send_json(MOVIE_CATEGORIES)
        elif action == "get_vod_streams":
            category = q.get("category_id", "")
            if category == "31":
                self.send_json(ARABIC_MOVIES)
            elif category == "34":
                self.send_big_movies(category)
            else:
                self.send_json([])
        else:
            self.send_json([])


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8765
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
