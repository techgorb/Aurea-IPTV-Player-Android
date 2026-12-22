#!/usr/bin/env python3
"""A pretend Stalker / Ministra portal for the TV test (no real provider, no logins).

The emulator reaches it at http://10.0.2.2:<port>/stalker_portal/c/ with any MAC.
It offers a few live channels, 30 movies and two series. "Long Daily Show" has
1,330 episodes in one season, served 14 per page with a delay like a slow portal,
which is the case that made the series page close on real devices.
Every request is written to the log so the report shows what the app asked for.
"""
import json
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

STREAMS = [
    "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
    "https://test-streams.mux.dev/test_001/stream.m3u8",
]
PAGE = 14
EPISODES = 1330
SLOW_SECONDS = 0.6
LOG_LOCK = threading.Lock()
LOG_PATH = None

CHANNELS = [{"id": str(100 + i), "name": f"Test Channel {i}", "number": str(i), "cmd": f"ffrt http://localhost/ch/{i}",
             "tv_genre_id": "1" if i <= 6 else "2", "logo": ""} for i in range(1, 13)]
MOVIES = [{"id": f"{500 + i}", "name": f"Portal Movie {i} (2024)", "cmd": f"/media/file_{500 + i}.mpg",
           "category_id": "10", "year": "2024", "description": f"Test film number {i}.", "screenshot_uri": ""}
          for i in range(1, 31)]
SERIES = [
    {"id": "7001", "name": "Long Daily Show", "category_id": "20", "is_series": "1", "description": "1,330 episodes.", "screenshot_uri": ""},
    {"id": "7002", "name": "Short Portal Show", "category_id": "20", "is_series": "1", "description": "Two seasons.", "screenshot_uri": ""},
]
SEASONS = {
    "7001": [{"id": "7001:1", "name": "Season 1", "is_season": True, "season_number": 1, "series_id": "7001", "cmd": ""}],
    "7002": [{"id": f"7002:{n}", "name": f"Season {n}", "is_season": True, "season_number": n, "series_id": "7002", "cmd": ""} for n in (1, 2)],
}
COUNTS = {"7001:1": EPISODES, "7002:1": 8, "7002:2": 6}


def episode(series_id, season_id, n):
    return {"id": f"{season_id}:{n}", "name": f"Episode {n}", "is_episode": True, "episode_number": n,
            "series_number": n, "season_id": season_id, "episode_id": str(n), "series_id": series_id,
            "cmd": f"/media/file_{series_id}{n:05d}.mpg", "screenshot_uri": ""}


def paged(rows, page):
    start = (max(page, 1) - 1) * PAGE
    return {"total_items": len(rows), "max_page_items": PAGE, "selected_item": 0, "cur_page": page,
            "data": rows[start:start + PAGE]}


def answer(q):
    t, a = q.get("type", ""), q.get("action", "")
    page = int(q.get("p", "1") or 1)
    if t == "stb" and a == "handshake":
        return {"token": "TESTTOKEN0123456789", "random": ""}
    if t == "stb" and a == "get_profile":
        return {"id": "1", "name": "Test box", "status": 0, "mac": "00:1A:79:00:00:01"}
    if t == "account_info":
        return {"mac": "00:1A:79:00:00:01", "phone": "December 31, 2030, 12:00 am"}
    if t == "itv":
        if a == "get_genres":
            return [{"id": "*", "title": "All"}, {"id": "1", "title": "Portal News"}, {"id": "2", "title": "Portal Sports"}]
        if a == "get_all_channels":
            return {"total_items": len(CHANNELS), "max_page_items": len(CHANNELS), "data": CHANNELS}
        if a == "get_ordered_list":
            genre = q.get("genre", "*")
            rows = [c for c in CHANNELS if genre in ("*", "", "0") or c["tv_genre_id"] == genre]
            return paged(rows, page)
        if a == "create_link":
            return {"cmd": "ffmpeg " + STREAMS[0]}
        if a == "get_short_epg":
            now = int(time.time())
            return [{"id": "1", "name": "Portal programme", "start_timestamp": now - 600, "stop_timestamp": now + 1800,
                     "descr": "Test programme."}]
        return []
    if t in ("vod", "series", "movie"):
        if a in ("get_categories", "get_genres"):
            return {"vod": [{"id": "10", "title": "Portal Films"}], "series": [{"id": "20", "title": "Portal Daily Shows"}]}.get(t, [])
        if a == "create_link":
            return {"cmd": "ffmpeg " + STREAMS[1]}
        if a == "get_ordered_list":
            movie_id = q.get("movie_id", "")
            if movie_id:
                if t != "series" or movie_id not in SEASONS:
                    return paged([], page)
                season = q.get("season_id", "")
                if not season:
                    return paged(SEASONS[movie_id], page)
                count = COUNTS.get(season, 0)
                time.sleep(SLOW_SECONDS)   # a slow portal: every episode page takes a while
                start = (max(page, 1) - 1) * PAGE
                rows = [episode(movie_id, season, n) for n in range(start + 1, min(start + PAGE, count) + 1)]
                return {"total_items": count, "max_page_items": PAGE, "cur_page": page, "data": rows}
            category = q.get("category", "*")
            search = q.get("search", "").lower()
            rows = MOVIES if t == "vod" else SERIES if t == "series" else []
            if category not in ("*", "", "0"):
                rows = [r for r in rows if r["category_id"] == category]
            if search:
                rows = [r for r in rows if search in r["name"].lower()]
            return paged(rows, page)
    return False


class Portal(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        url = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(url.query).items()}
        if not (url.path.endswith("load.php") or url.path.endswith("portal.php")):
            self.send_response(404); self.end_headers(); return
        started = time.time()
        body = json.dumps({"js": answer(q)}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
        if LOG_PATH:
            keep = {k: q[k] for k in ("type", "action", "p", "movie_id", "season_id", "category", "genre") if k in q}
            with LOG_LOCK, open(LOG_PATH, "a") as f:
                f.write(f"{time.strftime('%H:%M:%S')} {url.path} {json.dumps(keep)} {int((time.time() - started) * 1000)}ms\n")


def start(port, log_path=None):
    """Runs in a background thread; returns the server."""
    global LOG_PATH
    LOG_PATH = log_path
    server = ThreadingHTTPServer(("0.0.0.0", port), Portal)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8099
    start(port, sys.argv[2] if len(sys.argv) > 2 else None)
    print(f"Fake Stalker portal on http://0.0.0.0:{port}/stalker_portal/c/")
    while True:
        time.sleep(3600)
