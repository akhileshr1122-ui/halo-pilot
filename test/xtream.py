"""Simulated Xtream-compatible IPTV server on 127.0.0.1:8099 for testing Halo TV's engine.

Account: demo / secret
Channel 101: TS works (throttled ~4 Mbps), HLS works
Channel 102: TS refused with 458 (connection limit), HLS works
Channel 103: dead (404 on both)
"""
import base64, json, time, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

USER, PASS = "demo", "secret"
b = lambda s: base64.b64encode(s.encode()).decode()

CATS = [{"category_id": "1", "category_name": "News", "parent_id": 0},
        {"category_id": "2", "category_name": "Sports", "parent_id": 0}]
STREAMS = [
    {"num": 1, "name": "Halo News HD", "stream_type": "live", "stream_id": 101, "stream_icon": "http://127.0.0.1:8099/logo/101.png", "epg_channel_id": "news.hd", "category_id": "1"},
    {"num": 2, "name": "Halo Sports", "stream_type": "live", "stream_id": "102", "stream_icon": "", "epg_channel_id": None, "category_id": "2"},
    {"num": 3, "name": "Dead Channel", "stream_type": "live", "stream_id": 103, "stream_icon": None, "epg_channel_id": None, "category_id": "2"},
]

VOD_CATS = [{"category_id": "10", "category_name": "Action", "parent_id": 0},
            {"category_id": 11, "category_name": "Drama", "parent_id": 0}]
VOD = [
    {"num": 1, "name": "Halo Heist", "stream_type": "movie", "stream_id": 5001, "stream_icon": "http://127.0.0.1:8099/p/5001.jpg",
     "rating": "7.4", "added": "1700000000", "category_id": "10", "container_extension": "mkv", "year": "2021"},
    {"num": 2, "name": "Quiet River", "stream_type": "movie", "stream_id": "5002", "stream_icon": "", "rating": 0,
     "category_id": "11", "container_extension": None, "releaseDate": "2019-04-02"},
]
SERIES_CATS = [{"category_id": "20", "category_name": "Thrillers", "parent_id": 0}]
SERIES = [{"num": 1, "name": "Night Shift", "series_id": 7001, "cover": "http://127.0.0.1:8099/c/7001.jpg", "plot": "Doctors after dark.",
           "releaseDate": "2020-09-01", "rating": "8", "category_id": "20"}]
SERIES_INFO = {
    "seasons": [{"season_number": 1}, {"season_number": 2}],
    "info": {"name": "Night Shift", "plot": "Doctors after dark.", "cover": "http://127.0.0.1:8099/c/7001.jpg",
             "backdrop_path": "http://127.0.0.1:8099/b/7001.jpg", "genre": "Drama", "cast": "D. Doctor", "releaseDate": "2020-09-01", "rating": "8.2"},
    # keyed by season (most servers)
    "episodes": {
        "2": [{"id": "9003", "episode_num": 1, "title": "New Blood", "container_extension": "mp4", "season": 2, "info": {"duration": "00:44:00"}}],
        "1": [{"id": "9002", "episode_num": "2", "title": "Code Blue", "container_extension": "mkv", "season": 1, "info": {"plot": "Chaos."}},
              {"id": 9001, "episode_num": 1, "title": "Pilot", "container_extension": "mp4", "season": "1",
               "info": {"movie_image": "http://127.0.0.1:8099/e/9001.jpg"}}],
    },
}
# Same series from a server that sends episodes as a list of season lists.
SERIES_INFO_LIST = dict(SERIES_INFO, episodes=list(SERIES_INFO["episodes"].values()))

class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass

    def send_json(self, obj, code=200):
        data = json.dumps(obj).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data))); self.end_headers(); self.wfile.write(data)

    def do_GET(self):
        u = urlparse(self.path); q = {k: v[0] for k, v in parse_qs(u.query).items()}
        if u.path == "/player_api.php":
            if q.get("username") != USER or q.get("password") != PASS:
                return self.send_json({"user_info": {"auth": 0}})
            a = q.get("action")
            if a is None:
                return self.send_json({"user_info": {"username": USER, "auth": 1, "status": "Active", "exp_date": "1893456000",
                                                     "max_connections": "1", "active_cons": "1"},
                                       "server_info": {"url": "127.0.0.1", "port": "8099", "timezone": "Asia/Kolkata"}})
            if a == "get_live_categories": return self.send_json(CATS)
            if a == "get_live_streams": return self.send_json(STREAMS)
            if a == "get_vod_categories": return self.send_json(VOD_CATS)
            if a == "get_vod_streams":
                c = q.get("category_id")
                return self.send_json([m for m in VOD if c is None or str(m["category_id"]) == c])
            if a == "get_vod_info":
                if q.get("vod_id") == "5001":
                    return self.send_json({"info": {"plot": "A crew plans one last job.", "genre": "Action, Crime", "cast": "A. Actor, B. Actor",
                        "director": "C. Director", "duration_secs": 6720, "duration": "01:52:00",
                        "backdrop_path": ["http://127.0.0.1:8099/b/5001.jpg"], "movie_image": "http://127.0.0.1:8099/p/5001.jpg",
                        "releasedate": "2021-03-05", "rating": "7.4"}, "movie_data": {"stream_id": 5001}})
                return self.send_json({"info": [], "movie_data": {}})
            if a == "get_series_categories": return self.send_json(SERIES_CATS)
            if a == "get_series":
                c = q.get("category_id")
                return self.send_json([m for m in SERIES if c is None or str(m["category_id"]) == c])
            if a == "get_series_info":
                if q.get("series_id") == "7001": return self.send_json(SERIES_INFO)
                if q.get("series_id") == "7002": return self.send_json(SERIES_INFO_LIST)
                return self.send_json({"seasons": [], "info": [], "episodes": []})
            if a == "get_short_epg":
                now = int(time.time())
                return self.send_json({"epg_listings": [
                    {"title": b("Morning Bulletin"), "description": b("Top stories"), "start_timestamp": str(now - 600), "stop_timestamp": str(now + 1200)},
                    {"title": "News"[:0] + b("Market Watch"), "description": "", "start_timestamp": str(now + 1200), "stop_timestamp": str(now + 3000)}]})
            return self.send_json([])
        parts = u.path.strip("/").split("/")
        if len(parts) == 4 and parts[0] == "live":
            _, user, pw, file = parts
            if (user, pw) != (USER, PASS): return self.send_json({}, 403)
            sid, ext = file.split(".")
            if sid == "103" or (sid == "102" and ext == "ts"):
                code = 404 if sid == "103" else 458
                self.send_response(code); self.send_header("Content-Length", "0"); self.end_headers(); return
            self.send_response(200); self.send_header("Content-Type", "video/mp2t"); self.send_header("Connection", "close"); self.end_headers()
            chunk = bytes([0x47]) + bytes(187)
            try:
                end = time.time() + 10
                while time.time() < end:
                    self.wfile.write(chunk * 270)  # ~50 KB
                    time.sleep(0.1)               # ~4 Mbps
            except Exception: pass
            return
        if len(parts) == 4 and parts[0] in ("movie", "series") and (parts[1], parts[2]) == (USER, PASS):
            data = open("/tmp/film.mp4", "rb").read(); r = self.headers.get("Range", ""); at = int(r[6:].split("-")[0] or 0) if r.startswith("bytes=") else 0
            print("FILM", parts[3], at, flush=True)
            self.send_response(206 if r else 200); self.send_header("Content-Type", "video/mp4"); self.send_header("Accept-Ranges", "bytes"); self.send_header("Content-Length", str(len(data) - at))
            if r: self.send_header("Content-Range", f"bytes {at}-{len(data) - 1}/{len(data)}")
            self.end_headers()
            try: self.wfile.write(data[at:])
            except Exception: pass
            return
        self.send_response(404); self.send_header("Content-Length", "0"); self.end_headers()

class Redirect(BaseHTTPRequestHandler):
    """Port 8097 moves everything to 8099, like a server that changed address."""
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def do_GET(self):
        self.send_response(301); self.send_header("Location", "http://127.0.0.1:8099" + self.path)
        self.send_header("Content-Length", "0"); self.end_headers()

if __name__ == "__main__":
    threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", 8097), Redirect).serve_forever, daemon=True).start()
    s = ThreadingHTTPServer(("127.0.0.1", 8099), H)
    print("mock xtream ready", flush=True)
    s.serve_forever()
