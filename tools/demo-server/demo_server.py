#!/usr/bin/env python3
"""A small Audiobookshelf-compatible demo server for ChapterPlayer (review R41).

It answers the calls the app makes (sign-in, libraries, items, covers, play sessions, audio with Range, progress,
bookmarks, listening stats) from an invented catalog (demo_catalog.py), so the app can be shown, screenshotted and smoke
tested with no real library. Only the Python standard library; state is in memory and gone when it stops.

    python3 tools/demo-server/demo_server.py                 # http://127.0.0.1:13378, user "demo", password "demo"
    python3 tools/demo-server/demo_server.py --host 0.0.0.0  # reachable from a phone on the same network

From the Android emulator the host is http://10.0.2.2:13378. The sign-in is synthetic; never reuse a real password.
"""

import argparse
import json
import math
import re
import threading
import time
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlparse

import demo_catalog as cat

DEMO_USER = "demo"
DEMO_PASSWORD = "demo"
ACCESS_TOKEN = "demo.access.token"
REFRESH_TOKEN = "demo.refresh.token"
SERVER_VERSION = "2.37.1"
DAY_MS = 86_400_000


def _number(value, default=0.0) -> float:
    """A finite number from a request body or query, else [default] (NaN, infinity, text, null all fall back)."""
    try:
        number = float(value)
    except (TypeError, ValueError):
        return default
    return number if math.isfinite(number) else default


def _now_ms() -> int:
    return int(time.time() * 1000)


class DemoState:
    """What the server remembers: the user's progress and bookmarks, and the play sessions that are open."""

    def __init__(self, seeded: bool = True, clock=_now_ms):
        self.lock = threading.Lock()
        self.clock = clock
        self.progress = {}   # item id -> progress dict
        self.bookmarks = []  # {libraryItemId, time, title, createdAt}
        self.sessions = {}   # session id -> {"item": id, "listened": seconds}
        self._session_counter = 0
        if seeded:
            self._seed()

    def _seed(self):
        # A book in progress (the Resume card), a second one just started, one finished.
        self.set_progress("li_demo01", current=70.0)
        self.set_progress("li_demo02", current=20.0)
        self.set_progress("li_demo05", current=cat.BOOKS_BY_ID["li_demo05"].seconds, finished=True)

    def set_progress(self, item_id, current, finished=None):
        book = cat.BOOKS_BY_ID[item_id]
        now = self.clock()
        old = self.progress.get(item_id, {})
        current = max(0.0, min(float(current), float(book.seconds)))
        if finished is None:
            finished = current >= book.seconds - 1
        self.progress[item_id] = {
            "id": f"mp_{item_id}", "userId": cat.USER_ID, "libraryItemId": item_id, "episodeId": None,
            "duration": float(book.seconds), "progress": (current / book.seconds) if book.seconds else 0.0,
            "currentTime": current, "isFinished": bool(finished), "hideFromContinueListening": False,
            "ebookLocation": None, "ebookProgress": 0, "lastUpdate": now, "startedAt": old.get("startedAt", now),
            "finishedAt": now if finished else None,
        }
        return self.progress[item_id]

    def new_session(self, item_id) -> str:
        self._session_counter += 1
        session_id = f"play_demo{self._session_counter:04d}"
        self.sessions[session_id] = {"item": item_id, "listened": 0.0}
        return session_id


# --- JSON shapes (the shapes of the app's fixtures, shared/src/androidHostTest/resources/fixtures/abs) -------------

def user_json() -> dict:
    return {
        "id": cat.USER_ID, "username": DEMO_USER, "email": None, "type": "user", "token": "demo.legacy.token",
        "accessToken": ACCESS_TOKEN, "refreshToken": REFRESH_TOKEN, "isActive": True, "permissions": {"download": True},
    }


def login_json() -> dict:
    return {"user": user_json(), "userDefaultLibraryId": cat.LIBRARY_ID, "serverSettings": {"version": SERVER_VERSION}, "Source": "docker"}


def status_json() -> dict:
    return {
        "app": "audiobookshelf", "serverVersion": SERVER_VERSION, "isInit": True, "language": "en-us",
        "authMethods": ["local"], "authFormData": {"authLoginCustomMessage": None},
    }


def libraries_json() -> dict:
    return {"libraries": [{
        "id": cat.LIBRARY_ID, "name": "Demo Books",
        "folders": [{"id": cat.FOLDER_ID, "fullPath": "/audiobooks/Demo Books", "libraryId": cat.LIBRARY_ID, "addedAt": 1700000000000}],
        "displayOrder": 1, "icon": "audiobookshelf", "mediaType": "book", "provider": "audible",
        "createdAt": 1700000000000, "lastUpdate": 1700000000000, "lastScan": 1700000000000, "lastScanVersion": SERVER_VERSION,
        "settings": {
            "coverAspectRatio": 1, "disableWatcher": False, "autoScanCronExpression": None, "skipMatchingMediaWithAsin": False,
            "skipMatchingMediaWithIsbn": False, "audiobooksOnly": False, "epubsAllowScriptedContent": False,
            "hideSingleBookSeries": False, "onlyShowLaterBooksInContinueSeries": False,
            "metadataPrecedence": ["folderStructure", "audioMetatags", "nfoFile", "txtFiles", "opfFile", "absMetadata"],
            "markAsFinishedPercentComplete": None, "markAsFinishedTimeRemaining": 10,
        },
    }]}


def _added_ms(book, now) -> int:
    return now - book.added_days_ago * DAY_MS


def _series_name(book) -> str:
    return f"{book.series} #{book.sequence}" if book.series else ""


def _media_metadata(book) -> dict:
    return {
        "title": book.title, "titleIgnorePrefix": book.title, "subtitle": None, "authorName": book.author,
        "authorNameLF": book.author, "narratorName": book.narrator, "seriesName": _series_name(book) or None,
        "genres": [book.genre], "publishedYear": book.year, "publishedDate": None, "publisher": "Demo Press",
        "description": book.description, "isbn": None, "asin": None, "language": "English", "explicit": False, "abridged": False,
    }


def item_json(book, now) -> dict:
    size = sum(cat.wav_size(f) for f in book.files)
    return {
        "id": book.id, "ino": f"{800000 + int(book.id[-2:])}", "oldLibraryItemId": None, "libraryId": cat.LIBRARY_ID,
        "folderId": cat.FOLDER_ID, "path": f"/audiobooks/{book.author}/{book.title}", "relPath": f"{book.author}/{book.title}",
        "isFile": False, "mtimeMs": _added_ms(book, now), "ctimeMs": _added_ms(book, now), "birthtimeMs": _added_ms(book, now),
        "addedAt": _added_ms(book, now), "updatedAt": _added_ms(book, now), "isMissing": False, "isInvalid": False,
        "mediaType": "book",
        "media": {
            "id": f"bk_{book.id}", "metadata": _media_metadata(book), "coverPath": f"/audiobooks/{book.author}/{book.title}/cover.png",
            "tags": [], "numTracks": len(book.files), "numAudioFiles": len(book.files), "numChapters": len(book.chapters),
            "duration": float(book.seconds), "size": size,
        },
        "numFiles": len(book.files) + 1, "size": size,
    }


def item_detail_json(book, now) -> dict:
    metadata = _media_metadata(book)
    metadata.update({
        "authors": [{"id": f"aut_{zlib.crc32(book.author.encode()) % 10**6}", "name": book.author}], "narrators": [book.narrator],
        "series": ([{"id": f"ser_{zlib.crc32(book.series.encode()) % 10**6}", "name": book.series, "sequence": book.sequence}] if book.series else []),
        "descriptionPlain": book.description,
    })
    audio_files = []
    for index, (f, _) in enumerate(book.file_offsets, start=1):
        audio_files.append({
            "index": index, "ino": f.ino,
            "metadata": {"filename": f"{book.title} - {index:02d}.wav", "ext": ".wav", "size": cat.wav_size(f)},
            "addedAt": _added_ms(book, now), "updatedAt": _added_ms(book, now), "duration": float(f.seconds),
            "codec": "pcm_s16le", "channels": 1, "mimeType": "audio/wav", "chapters": [],
        })
    return {
        "id": book.id, "libraryId": cat.LIBRARY_ID, "path": f"/audiobooks/{book.author}/{book.title}",
        "addedAt": _added_ms(book, now), "mediaType": "book",
        "media": {
            "id": f"bk_{book.id}", "coverPath": f"/audiobooks/{book.author}/{book.title}/cover.png", "tags": [],
            "duration": float(book.seconds), "numChapters": len(book.chapters), "metadata": metadata,
            "chapters": [{"id": i, "start": start, "end": end, "title": title} for i, (title, start, end) in enumerate(book.chapters)],
            "audioFiles": audio_files,
        },
    }


def play_session_json(book, session_id, start_time, now) -> dict:
    tracks = []
    for index, (f, offset) in enumerate(book.file_offsets, start=1):
        tracks.append({
            "index": index, "startOffset": float(offset), "duration": float(f.seconds), "title": f"{book.title} - {index:02d}.wav",
            "contentUrl": f"/api/items/{book.id}/file/{f.ino}", "mimeType": "audio/wav", "codec": "pcm_s16le",
            "metadata": {"filename": f"{book.title} - {index:02d}.wav", "size": cat.wav_size(f)},
        })
    return {
        "id": session_id, "userId": cat.USER_ID, "libraryId": cat.LIBRARY_ID, "libraryItemId": book.id, "playMethod": 0,
        "mediaType": "book", "displayTitle": book.title, "displayAuthor": book.author, "duration": float(book.seconds),
        "startTime": float(start_time), "currentTime": float(start_time), "deviceInfo": {"clientName": "ChapterPlayer", "deviceId": "demo"},
        "audioTracks": tracks,
        "chapters": [{"id": i, "start": start, "end": end, "title": title} for i, (title, start, end) in enumerate(book.chapters)],
        "coverPath": f"/audiobooks/{book.author}/{book.title}/cover.png",
        "date": time.strftime("%Y-%m-%d", time.gmtime(now / 1000)), "dayOfWeek": time.strftime("%A", time.gmtime(now / 1000)),
    }


def listening_stats_json(state, now) -> dict:
    items = {}
    days = {}
    for item_id, p in state.progress.items():
        seconds = int(p["currentTime"])
        items[item_id] = {"id": item_id, "timeListening": seconds, "mediaMetadata": {"title": cat.BOOKS_BY_ID[item_id].title}}
        day = time.strftime("%Y-%m-%d", time.gmtime(p["lastUpdate"] / 1000))
        days[day] = days.get(day, 0) + seconds
    total = float(sum(i["timeListening"] for i in items.values()))
    return {"totalTime": total, "items": items, "days": days, "dayOfWeek": {}, "today": 0, "recentSessions": []}


# --- HTTP -------------------------------------------------------------------------------------------------------

class Handler(BaseHTTPRequestHandler):
    server_version = "ChapterPlayerDemo/1.0"
    protocol_version = "HTTP/1.1"
    state: DemoState = None  # set by make_server

    def handle(self):
        # A client that goes away mid-request (a phone sleeping, a test closing early) is not an error worth a trace.
        try:
            super().handle()
        except ConnectionError:
            pass

    def log_message(self, fmt, *args):  # quiet by default; --verbose turns it on
        if getattr(self.server, "verbose", False):
            super().log_message(fmt, *args)

    # -- plumbing
    def _send(self, status, body=b"", content_type="application/json", extra=None):
        if isinstance(body, (dict, list)):
            body = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _read_body(self) -> bytes:
        """The whole request body, from Content-Length or from chunks; a bad length reads as empty."""
        if "chunked" in self.headers.get("Transfer-Encoding", "").lower():
            out = bytearray()
            while True:
                size_line = self.rfile.readline().strip().split(b";")[0]
                try:
                    size = int(size_line, 16)
                except ValueError:
                    break
                if size == 0:
                    self.rfile.readline()  # the empty line after the last chunk
                    break
                out += self.rfile.read(size)
                self.rfile.readline()
            return bytes(out)
        length = int(_number(self.headers.get("Content-Length"), 0))
        return self.rfile.read(length) if length > 0 else b""

    def _json_body(self):
        raw = self._raw_body
        if not raw:
            return {}
        try:
            parsed = json.loads(raw)
        except ValueError:
            return {}
        return parsed if isinstance(parsed, dict) else {}

    def _authorized(self) -> bool:
        header = self.headers.get("Authorization", "")
        ok = header in (f"Bearer {ACCESS_TOKEN}", "Bearer demo.legacy.token")
        if not ok and getattr(self.server, "verbose", False):
            # The tokens here are the demo's own, never real ones: safe to show what a client sent.
            self.log_message("refused: Authorization=%r query=%r", header, urlparse(self.path).query)
        return ok

    def _route(self, method):
        # The body is always read first: an answer sent with the request body still unread resets the connection.
        self._raw_body = self._read_body()
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        query = parse_qs(parsed.query)
        now = _now_ms()
        state = self.state

        # Open calls
        if method == "GET" and path == "/status":
            return self._send(200, status_json())
        if method == "POST" and path == "/login":
            body = self._json_body()
            if body.get("username") == DEMO_USER and body.get("password") == DEMO_PASSWORD:
                return self._send(200, login_json())
            return self._send(401, b"Invalid username or password", "text/plain")
        if method == "POST" and path == "/auth/refresh":
            if self.headers.get("x-refresh-token") == REFRESH_TOKEN:
                return self._send(200, login_json())
            return self._send(401, b"Invalid refresh token", "text/plain")

        # A cover needs no token, as on a real server: the app's image loader sends none for Audiobookshelf (review R41).
        m = re.fullmatch(r"/api/items/([^/]+)/cover", path)
        if method == "GET" and m:
            book = cat.BOOKS_BY_ID.get(unquote(m.group(1)))
            if not book:
                return self._send(404, b"Not found", "text/plain")
            return self._send(200, cat.cover_png(book), "image/png", {"Cache-Control": "max-age=3600"})

        if not self._authorized():
            return self._send(401, b"Unauthorized", "text/plain")

        if method == "GET" and path == "/api/libraries":
            return self._send(200, libraries_json())

        m = re.fullmatch(r"/api/libraries/([^/]+)/items", path)
        if method == "GET" and m:
            if unquote(m.group(1)) != cat.LIBRARY_ID:
                return self._send(404, b"Not found", "text/plain")
            limit = max(0, int(_number((query.get("limit") or ["100"])[0], 100)))
            page = max(0, int(_number((query.get("page") or ["0"])[0], 0)))
            sort = (query.get("sort") or ["addedAt"])[0]
            desc = (query.get("desc") or ["0"])[0] in ("1", "true")
            keys = {"media.metadata.title": lambda b: b.title.lower(), "media.metadata.authorName": lambda b: b.author.lower(),
                    "media.duration": lambda b: b.seconds}
            # The default sort is by when the book was added, newest first (what the app asks for without a sort).
            books = sorted(cat.BOOKS, key=keys.get(sort, lambda b: b.added_days_ago), reverse=desc if sort in keys else False)
            window = books[page * limit:(page + 1) * limit] if limit > 0 else books
            return self._send(200, {
                "results": [item_json(b, now) for b in window], "total": len(books), "limit": limit, "page": page,
                "sortDesc": desc, "mediaType": "book", "minified": False, "collapseseries": False,
                "include": (query.get("include") or ["progress"])[0], "offset": page * limit,
            })

        m = re.fullmatch(r"/api/libraries/([^/]+)/collections", path)
        if method == "GET" and m:
            results = []
            for cid, name, ids in cat.COLLECTIONS:
                results.append({
                    "id": cid, "libraryId": cat.LIBRARY_ID, "userId": cat.USER_ID, "name": name, "description": None,
                    "books": [{"id": i, "libraryId": cat.LIBRARY_ID, "addedAt": _added_ms(cat.BOOKS_BY_ID[i], now),
                               "media": {"metadata": {"title": cat.BOOKS_BY_ID[i].title}, "duration": float(cat.BOOKS_BY_ID[i].seconds)}}
                              for i in ids],
                    "lastUpdate": now, "createdAt": 1700000000000,
                })
            return self._send(200, {"results": results, "total": len(results), "limit": 100, "page": 0,
                                    "sortDesc": False, "minified": False, "include": ""})

        m = re.fullmatch(r"/api/items/([^/]+)", path)
        if method == "GET" and m:
            book = cat.BOOKS_BY_ID.get(unquote(m.group(1)))
            return self._send(200, item_detail_json(book, now)) if book else self._send(404, b"Not found", "text/plain")

        m = re.fullmatch(r"/api/items/([^/]+)/play", path)
        if method == "POST" and m:
            book = cat.BOOKS_BY_ID.get(unquote(m.group(1)))
            if not book:
                return self._send(404, b"Not found", "text/plain")
            with state.lock:
                start = state.progress.get(book.id, {}).get("currentTime", 0.0)
                if state.progress.get(book.id, {}).get("isFinished"):
                    start = 0.0
                session_id = state.new_session(book.id)
            return self._send(200, play_session_json(book, session_id, start, now))

        m = re.fullmatch(r"/api/items/([^/]+)/file/([^/]+)(/download)?", path)
        if method in ("GET", "HEAD") and m:
            found = cat.find_file(unquote(m.group(1)), unquote(m.group(2)))
            if not found:
                return self._send(404, b"Not found", "text/plain")
            return self._send_audio(found[1])

        m = re.fullmatch(r"/api/session/([^/]+)/(sync|close)", path)
        if method == "POST" and m:
            with state.lock:
                session = state.sessions.get(unquote(m.group(1)))
                if session is None:
                    return self._send(404, b"Session not found", "text/plain")
                body = self._json_body()
                if body.get("currentTime") is not None:
                    state.set_progress(session["item"], _number(body["currentTime"], 0.0))
                listened = max(0.0, _number(body.get("timeListened"), 0.0))
                session["listened"] += listened
                if m.group(2) == "close":
                    state.sessions.pop(unquote(m.group(1)), None)
            return self._send(200, b"OK", "text/plain")

        if method == "GET" and path == "/api/me":
            with state.lock:
                return self._send(200, {
                    "id": cat.USER_ID, "username": DEMO_USER, "type": "user", "isActive": True,
                    "permissions": {"download": True, "update": False}, "librariesAccessible": [],
                    "mediaProgress": list(state.progress.values()), "bookmarks": list(state.bookmarks),
                })

        if method == "GET" and path == "/api/me/listening-stats":
            with state.lock:
                return self._send(200, listening_stats_json(state, now))

        m = re.fullmatch(r"/api/me/progress/([^/]+)", path)
        if m:
            item_id = unquote(m.group(1))
            if item_id not in cat.BOOKS_BY_ID:
                return self._send(404, b"Not found", "text/plain")
            with state.lock:
                if method == "GET":
                    p = state.progress.get(item_id)
                    return self._send(200, p) if p else self._send(404, b"No progress", "text/plain")
                if method == "PATCH":
                    body = self._json_body()
                    book = cat.BOOKS_BY_ID[item_id]
                    if body.get("currentTime") is not None:
                        current = _number(body["currentTime"], 0.0)
                    elif body.get("progress") is not None:
                        current = _number(body["progress"], 0.0) * book.seconds
                    elif body.get("isFinished") is True:
                        current = float(book.seconds)  # finishing with no place moves the place to the end, as the real server does
                    else:
                        current = state.progress.get(item_id, {}).get("currentTime", 0.0)
                    state.set_progress(item_id, current, body.get("isFinished"))
                    return self._send(200, b"OK", "text/plain")

        m = re.fullmatch(r"/api/me/item/([^/]+)/bookmark(?:/(\d+))?", path)
        if m:
            item_id, at = unquote(m.group(1)), m.group(2)
            if item_id not in cat.BOOKS_BY_ID:
                return self._send(404, b"Not found", "text/plain")
            with state.lock:
                if method == "POST":
                    body = self._json_body()
                    entry = {"libraryItemId": item_id, "time": int(_number(body.get("time"), 0.0)), "title": str(body.get("title", "")), "createdAt": now}
                    state.bookmarks = [b for b in state.bookmarks if not (b["libraryItemId"] == item_id and b["time"] == entry["time"])] + [entry]
                    return self._send(200, entry)
                if method == "PATCH":
                    body = self._json_body()
                    for b in state.bookmarks:
                        if b["libraryItemId"] == item_id and b["time"] == int(_number(body.get("time"), -1.0)):
                            b["title"] = str(body.get("title", b["title"]))
                            return self._send(200, b)
                    return self._send(404, b"Not found", "text/plain")
                if method == "DELETE" and at is not None:
                    before = len(state.bookmarks)
                    state.bookmarks = [b for b in state.bookmarks if not (b["libraryItemId"] == item_id and b["time"] == int(at))]
                    return self._send(200 if len(state.bookmarks) < before else 404, b"", "text/plain")

        return self._send(404, b"Not found", "text/plain")

    def _send_audio(self, audio_file):
        size = cat.wav_size(audio_file)
        start, end, status = 0, size, 200
        spec = self.headers.get("Range", "")
        m = re.fullmatch(r"bytes=(\d*)-(\d*)", spec.strip()) if spec else None
        if m and (m.group(1) or m.group(2)):
            if m.group(1):
                start = int(m.group(1))
                end = min(int(m.group(2)) + 1, size) if m.group(2) else size
            else:  # the last N bytes
                start = max(0, size - int(m.group(2)))
            if start >= size or start >= end:
                return self._send(416, b"", "text/plain", {"Content-Range": f"bytes */{size}"})
            status = 206
        extra = {"Accept-Ranges": "bytes"}
        if status == 206:
            extra["Content-Range"] = f"bytes {start}-{end - 1}/{size}"
        body = cat.wav_range(audio_file, start, end)
        self._send(status, body, "audio/wav", extra)

    def _safe_route(self, method):
        try:
            self._route(method)
        except (ValueError, TypeError, KeyError, AttributeError):
            self._send(400, b"Bad request", "text/plain")

    def do_GET(self): self._safe_route("GET")
    def do_HEAD(self): self._safe_route("HEAD")
    def do_POST(self): self._safe_route("POST")
    def do_PATCH(self): self._safe_route("PATCH")
    def do_DELETE(self): self._safe_route("DELETE")
    def do_PUT(self): self._safe_route("PUT")


def make_server(host="127.0.0.1", port=13378, seeded=True, verbose=False) -> ThreadingHTTPServer:
    handler = type("BoundHandler", (Handler,), {"state": DemoState(seeded=seeded)})
    server = ThreadingHTTPServer((host, port), handler)
    server.daemon_threads = True
    server.verbose = verbose
    return server


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--host", default="127.0.0.1", help="address to listen on (0.0.0.0 for a phone on the network)")
    parser.add_argument("--port", type=int, default=13378)
    parser.add_argument("--fresh", action="store_true", help="start with no listening progress")
    parser.add_argument("--verbose", action="store_true", help="log each request")
    args = parser.parse_args()
    server = make_server(args.host, args.port, seeded=not args.fresh, verbose=args.verbose)
    print(f"ChapterPlayer demo server on http://{args.host}:{args.port}  (user '{DEMO_USER}', password '{DEMO_PASSWORD}')")
    print("Android emulator: http://10.0.2.2:%d   Stop with Ctrl+C." % args.port)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
