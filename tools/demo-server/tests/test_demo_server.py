"""Tests of the demo server (review R41): it answers like Audiobookshelf does in the app's own fixtures, serves audio with
Range, keeps progress and bookmarks, and refuses calls without the token. Run: python3 -m unittest discover -s tools/demo-server/tests
"""

import json
import os
import sys
import threading
import unittest
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
FIXTURES = os.path.normpath(os.path.join(HERE, "..", "..", "..", "shared", "src", "androidHostTest", "resources", "fixtures", "abs"))

import demo_catalog as cat  # noqa: E402
import demo_server as srv  # noqa: E402

AUTH = {"Authorization": f"Bearer {srv.ACCESS_TOKEN}"}


def fixture(name):
    with open(os.path.join(FIXTURES, name), encoding="utf-8") as f:
        return json.load(f)


class Response:
    def __init__(self, status, headers, body):
        self.status, self.headers, self.body = status, headers, body

    def json(self):
        return json.loads(self.body)


class DemoServerTest(unittest.TestCase):
    def setUp(self):
        self.server = srv.make_server(port=0)
        self.base = f"http://127.0.0.1:{self.server.server_address[1]}"
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def call(self, method, path, body=None, headers=None, auth=True):
        h = dict(AUTH) if auth else {}
        h.update(headers or {})
        data = None
        if body is not None:
            data = json.dumps(body).encode()
            h["Content-Type"] = "application/json"
        request = urllib.request.Request(self.base + path, data=data, method=method, headers=h)
        try:
            with urllib.request.urlopen(request) as r:
                return Response(r.status, r.headers, r.read())
        except urllib.error.HTTPError as e:
            return Response(e.code, e.headers, e.read())

    # --- the shapes the app reads ------------------------------------------------------------------------------

    def assertHasKeys(self, expected_from_fixture, actual, label):
        missing = set(expected_from_fixture) - set(actual)
        self.assertFalse(missing, f"{label}: the demo answer lacks {sorted(missing)} that the app's fixture has")

    def test_open_answers_have_the_fixture_shapes(self):
        status = self.call("GET", "/status", auth=False)
        self.assertEqual(200, status.status)
        self.assertHasKeys(fixture("status.json"), status.json(), "status")
        login = self.call("POST", "/login", {"username": "demo", "password": "demo"}, auth=False).json()
        expected = fixture("login-response.json")
        self.assertHasKeys(expected, login, "login")
        self.assertHasKeys(expected["user"], login["user"], "login user")

    def test_wrong_password_and_refresh(self):
        self.assertEqual(401, self.call("POST", "/login", {"username": "demo", "password": "nope"}, auth=False).status)
        self.assertEqual(200, self.call("POST", "/auth/refresh", headers={"x-refresh-token": srv.REFRESH_TOKEN}, auth=False).status)
        self.assertEqual(401, self.call("POST", "/auth/refresh", headers={"x-refresh-token": "other"}, auth=False).status)

    def test_everything_else_needs_the_token(self):
        for method, path in [("GET", "/api/libraries"), ("GET", "/api/me"), ("GET", "/api/items/li_demo01"),
                             ("POST", "/api/items/li_demo01/play"),
                             ("GET", "/api/items/li_demo01/file/900001")]:
            self.assertEqual(401, self.call(method, path, auth=False).status, path)
        self.assertEqual(401, self.call("GET", "/api/libraries", headers={"Authorization": "Bearer wrong"}, auth=False).status)

    def test_a_cover_needs_no_token_as_on_a_real_server(self):
        # The app's image loader sends no credential for an Audiobookshelf cover (review R41: this was the 401 on the emulator).
        r = self.call("GET", "/api/items/li_demo01/cover", auth=False)
        self.assertEqual((200, "image/png"), (r.status, r.headers["Content-Type"]))
        self.assertEqual(404, self.call("GET", "/api/items/nope/cover", auth=False).status)

    def test_libraries_and_items_have_the_fixture_shapes(self):
        libs = self.call("GET", "/api/libraries").json()
        self.assertHasKeys(fixture("libraries.json")["libraries"][0], libs["libraries"][0], "library")
        page = self.call("GET", f"/api/libraries/{cat.LIBRARY_ID}/items?limit=100&page=0&include=progress").json()
        expected = fixture("items-page-with-total.json")
        self.assertHasKeys(expected, page, "items page")
        item = page["results"][0]
        self.assertHasKeys(expected["results"][0], item, "item")
        self.assertHasKeys(expected["results"][0]["media"], item["media"], "item media")
        self.assertHasKeys(expected["results"][0]["media"]["metadata"], item["media"]["metadata"], "item metadata")
        self.assertEqual(len(cat.BOOKS), page["total"])

    def test_items_come_in_pages(self):
        path = f"/api/libraries/{cat.LIBRARY_ID}/items"
        first = self.call("GET", path + "?limit=3&page=0").json()
        last = self.call("GET", path + "?limit=3&page=2").json()
        self.assertEqual((3, 8), (len(first["results"]), first["total"]))
        self.assertEqual(2, len(last["results"]))
        ids = [i["id"] for p in (0, 1, 2) for i in self.call("GET", path + f"?limit=3&page={p}").json()["results"]]
        self.assertEqual(sorted(b.id for b in cat.BOOKS), sorted(ids))
        self.assertEqual(404, self.call("GET", "/api/libraries/other/items").status)

    def test_collections_have_the_fixture_shape(self):
        page = self.call("GET", f"/api/libraries/{cat.LIBRARY_ID}/collections").json()
        expected = fixture("collections-page.json")
        self.assertHasKeys(expected, page, "collections page")
        self.assertHasKeys(expected["results"][0], page["results"][0], "collection")

    def test_item_detail_has_the_fixture_shape_and_chapters(self):
        detail = self.call("GET", "/api/items/li_demo01?expanded=1").json()
        expected = fixture("item-detail.json")
        self.assertHasKeys(expected, detail, "item detail")
        self.assertHasKeys(expected["media"], detail["media"], "item detail media")
        self.assertHasKeys(expected["media"]["metadata"], detail["media"]["metadata"], "item detail metadata")
        chapters = detail["media"]["chapters"]
        self.assertEqual([("The Gate", 0, 50), ("First Harvest", 50, 105), ("The Long Row", 105, 165)],
                         [(c["title"], c["start"], c["end"]) for c in chapters])
        self.assertEqual(404, self.call("GET", "/api/items/nope").status)

    def test_a_cover_is_a_png_and_the_same_every_time(self):
        a = self.call("GET", "/api/items/li_demo01/cover")
        b = self.call("GET", "/api/items/li_demo01/cover")
        other = self.call("GET", "/api/items/li_demo02/cover")
        self.assertEqual(("image/png", b"\x89PNG\r\n\x1a\n"), (a.headers["Content-Type"], a.body[:8]))
        self.assertEqual(a.body, b.body)
        self.assertNotEqual(a.body, other.body)

    # --- playing -----------------------------------------------------------------------------------------------

    def test_play_session_has_the_fixture_shape_and_starts_where_the_listener_was(self):
        session = self.call("POST", "/api/items/li_demo01/play", {}).json()
        expected = fixture("play-session.json")
        self.assertHasKeys(expected, session, "play session")
        self.assertHasKeys(expected["audioTracks"][0], session["audioTracks"][0], "play track")
        self.assertEqual(70.0, session["startTime"])
        self.assertEqual("/api/items/li_demo01/file/900001", session["audioTracks"][0]["contentUrl"])

    def test_a_finished_book_starts_again_from_the_beginning(self):
        self.assertEqual(0.0, self.call("POST", "/api/items/li_demo05/play", {}).json()["startTime"])

    def test_two_files_play_in_order(self):
        session = self.call("POST", "/api/items/li_demo06/play", {}).json()
        self.assertEqual([(0.0, 100.0), (100.0, 100.0)], [(t["startOffset"], t["duration"]) for t in session["audioTracks"]])
        self.assertEqual(2, len(self.call("GET", "/api/items/li_demo06").json()["media"]["audioFiles"]))

    def test_sync_moves_the_progress_and_close_ends_the_session(self):
        session_id = self.call("POST", "/api/items/li_demo03/play", {}).json()["id"]
        self.assertEqual(404, self.call("GET", "/api/me/progress/li_demo03").status)
        self.assertEqual(200, self.call("POST", f"/api/session/{session_id}/sync", {"currentTime": 42.5, "timeListened": 10, "duration": 210}).status)
        progress = self.call("GET", "/api/me/progress/li_demo03").json()
        self.assertEqual(42.5, progress["currentTime"])
        self.assertFalse(progress["isFinished"])
        self.assertEqual(200, self.call("POST", f"/api/session/{session_id}/close", {"currentTime": 60.0, "timeListened": 5}).status)
        self.assertEqual(404, self.call("POST", f"/api/session/{session_id}/sync", {"currentTime": 1}).status)
        self.assertEqual(60.0, self.call("GET", "/api/me/progress/li_demo03").json()["currentTime"])

    def test_progress_is_seeded_patched_and_shaped_like_the_fixtures(self):
        shape = fixture("progress.json")
        p = self.call("GET", "/api/me/progress/li_demo01").json()
        self.assertHasKeys(shape, p, "progress")
        self.assertEqual(404, self.call("GET", "/api/me/progress/nope").status)
        self.call("PATCH", "/api/me/progress/li_demo04", {"currentTime": 100})
        self.assertEqual(100.0, self.call("GET", "/api/me/progress/li_demo04").json()["currentTime"])
        self.call("PATCH", "/api/me/progress/li_demo04", {"currentTime": 0, "isFinished": False})
        self.assertEqual(0.0, self.call("GET", "/api/me/progress/li_demo04").json()["currentTime"])
        self.call("PATCH", "/api/me/progress/li_demo04", {"currentTime": 140, "isFinished": True})
        self.assertTrue(self.call("GET", "/api/me/progress/li_demo04").json()["isFinished"])

    def test_me_and_listening_stats_have_the_fixture_shapes(self):
        me = self.call("GET", "/api/me").json()
        expected = fixture("me.json")
        self.assertHasKeys(expected, me, "me")
        self.assertHasKeys(expected["mediaProgress"][0], me["mediaProgress"][0], "me progress")
        self.assertEqual({"li_demo01", "li_demo02", "li_demo05"}, {p["libraryItemId"] for p in me["mediaProgress"]})
        stats = self.call("GET", "/api/me/listening-stats").json()
        self.assertHasKeys(fixture("listening-stats.json"), stats, "listening stats")

    def test_bookmarks_can_be_made_renamed_and_deleted(self):
        self.assertEqual(200, self.call("POST", "/api/me/item/li_demo01/bookmark", {"time": 30, "title": "First"}).status)
        self.assertEqual(200, self.call("PATCH", "/api/me/item/li_demo01/bookmark", {"time": 30, "title": "Renamed"}).status)
        marks = self.call("GET", "/api/me").json()["bookmarks"]
        self.assertEqual([("li_demo01", 30, "Renamed")], [(b["libraryItemId"], b["time"], b["title"]) for b in marks])
        self.assertHasKeys(fixture("bookmarks.json")["bookmarks"][0], marks[0], "bookmark")
        self.assertEqual(200, self.call("DELETE", "/api/me/item/li_demo01/bookmark/30").status)
        self.assertEqual(404, self.call("DELETE", "/api/me/item/li_demo01/bookmark/30").status)
        self.assertEqual([], self.call("GET", "/api/me").json()["bookmarks"])

    # --- audio -------------------------------------------------------------------------------------------------

    def test_the_audio_is_a_wav_of_the_promised_length(self):
        r = self.call("GET", "/api/items/li_demo01/file/900001")
        book_file = cat.BOOKS_BY_ID["li_demo01"].files[0]
        self.assertEqual(cat.wav_size(book_file), len(r.body))
        self.assertEqual(("audio/wav", "bytes", b"RIFF", b"WAVE"), (r.headers["Content-Type"], r.headers["Accept-Ranges"], r.body[:4], r.body[8:12]))
        self.assertEqual(r.body, self.call("GET", "/api/items/li_demo01/file/900001/download").body)

    def test_range_requests_return_exactly_the_bytes_asked_for(self):
        full = self.call("GET", "/api/items/li_demo01/file/900001").body
        size = len(full)
        cases = {"bytes=0-99": (0, 100), "bytes=40-60": (40, 61), "bytes=50000-": (50000, size), "bytes=-500": (size - 500, size),
                 "bytes=160000-160999": (160000, 161000)}
        for spec, (start, end) in cases.items():
            r = self.call("GET", "/api/items/li_demo01/file/900001", headers={"Range": spec})
            self.assertEqual(206, r.status, spec)
            self.assertEqual(full[start:end], r.body, spec)
            self.assertEqual(f"bytes {start}-{end - 1}/{size}", r.headers["Content-Range"], spec)
        self.assertEqual(416, self.call("GET", "/api/items/li_demo01/file/900001", headers={"Range": f"bytes={size + 10}-"}).status)
        self.assertEqual(404, self.call("GET", "/api/items/li_demo01/file/000").status)

    def test_each_chapter_has_its_own_pitch(self):
        book_file = cat.BOOKS_BY_ID["li_demo01"].files[0]
        first = cat.wav_range(book_file, cat.WAV_HEADER_SIZE, cat.WAV_HEADER_SIZE + 64)
        second = cat.wav_range(book_file, cat.WAV_HEADER_SIZE + 50 * cat.BYTES_PER_SECOND, cat.WAV_HEADER_SIZE + 50 * cat.BYTES_PER_SECOND + 64)
        self.assertNotEqual(first, second)
        self.assertEqual(first, cat.wav_range(book_file, cat.WAV_HEADER_SIZE, cat.WAV_HEADER_SIZE + 64))

    def test_finishing_with_no_place_moves_to_the_end_and_a_fraction_sets_the_place(self):
        self.call("PATCH", "/api/me/progress/li_demo04", {"isFinished": True})
        p = self.call("GET", "/api/me/progress/li_demo04").json()
        self.assertEqual((140.0, True, 1.0), (p["currentTime"], p["isFinished"], p["progress"]))
        self.call("PATCH", "/api/me/progress/li_demo03", {"progress": 0.5})
        self.assertEqual(105.0, self.call("GET", "/api/me/progress/li_demo03").json()["currentTime"])

    def test_bad_numbers_are_a_400_or_ignored_never_a_dead_connection(self):
        path = f"/api/libraries/{cat.LIBRARY_ID}/items"
        self.assertEqual(200, self.call("GET", path + "?limit=abc&page=-4").status)
        self.assertEqual(8, len(self.call("GET", path + "?limit=abc&page=-4").json()["results"]))
        self.assertEqual(200, self.call("POST", "/api/me/item/li_demo01/bookmark", {"time": None, "title": "x"}).status)
        session_id = self.call("POST", "/api/items/li_demo03/play", {}).json()["id"]
        self.call("POST", f"/api/session/{session_id}/sync", {"currentTime": 10, "timeListened": float("nan")})
        self.call("POST", f"/api/session/{session_id}/sync", {"currentTime": 20, "timeListened": -5})
        total = self.call("GET", "/api/me/listening-stats").json()["totalTime"]
        self.assertEqual(total, total)  # not NaN
        self.assertEqual(200, self.call("GET", "/api/me").status)

    def test_a_body_sent_in_chunks_is_read(self):
        import http.client
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_address[1])
        body = json.dumps({"time": 77, "title": "Chunked"}).encode()
        conn.request("POST", "/api/me/item/li_demo01/bookmark", body=iter([body[:10], body[10:]]),
                     headers={**AUTH, "Content-Type": "application/json", "Transfer-Encoding": "chunked"}, encode_chunked=True)
        self.assertEqual(200, conn.getresponse().status)
        conn.close()
        self.assertIn(77, [b["time"] for b in self.call("GET", "/api/me").json()["bookmarks"]])

    def test_items_can_be_sorted_by_title_both_ways(self):
        path = f"/api/libraries/{cat.LIBRARY_ID}/items?sort=media.metadata.title"
        up = [i["media"]["metadata"]["title"] for i in self.call("GET", path).json()["results"]]
        down = [i["media"]["metadata"]["title"] for i in self.call("GET", path + "&desc=1").json()["results"]]
        self.assertEqual(sorted(up, key=str.lower), up)
        self.assertEqual(list(reversed(up)), down)

    def test_unknown_routes_are_not_found(self):
        self.assertEqual(404, self.call("GET", "/api/nothing").status)


class CatalogTest(unittest.TestCase):
    def test_the_catalog_is_invented_and_small(self):
        self.assertEqual(8, len(cat.BOOKS))
        self.assertEqual(len(cat.BOOKS), len({b.id for b in cat.BOOKS}))
        for b in cat.BOOKS:
            self.assertTrue(100 <= b.seconds <= 220, b.id)
            self.assertIn("Invented for the demo library", b.description)

    def test_every_pitch_is_a_whole_number_of_samples(self):
        for pitch in cat.PITCHES_HZ:
            self.assertEqual(0, cat.SAMPLE_RATE % pitch, pitch)

    def test_the_state_without_a_seed_has_no_progress(self):
        self.assertEqual({}, srv.DemoState(seeded=False).progress)


if __name__ == "__main__":
    unittest.main()
