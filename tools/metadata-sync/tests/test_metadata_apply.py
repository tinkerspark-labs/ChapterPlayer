"""Tests of apply and restore against small fake Plex and Jellyfin servers (synthetic books only).

Run: python3 -m unittest discover -s tools/metadata-sync/tests
"""
import argparse
import json
import os
import sys
import tempfile
import threading
import unittest
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import metadata_apply as ma
import metadata_sync as ms


def book(id, title, author="Ann Lee", seconds=36000.0):
    return {"id": id, "title": title, "subtitle": "", "author": author, "narrator": "", "series": "", "year": "",
            "asin": "", "isbn": "", "seconds": seconds}


class FakeServer:
    """Plex-like or Jellyfin-like, in one handler. [keep] False makes it ignore edits; [lock] False makes it forget the lock."""

    def __init__(self, kind, titles, keep=True, lock=True):
        self.kind, self.keep, self.lock = kind, keep, lock
        self.section_edit_rejected = False
        self.needs_user = False
        self.items = {k: {"title": v, "locked": False} for k, v in titles.items()}
        self.writes = []
        outer = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def _json(self, code, body):
                raw = json.dumps(body).encode()
                self.send_response(code)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)

            def do_GET(self):
                parsed = urllib.parse.urlparse(self.path)
                path = parsed.path
                if outer.kind == "jellyfin" and outer.needs_user:
                    if path == "/Users/Me":
                        return self._json(400, {})  # an API key has no "me"
                    if path == "/Users":
                        return self._json(200, [{"Id": "u-plain", "Policy": {"IsAdministrator": False}},
                                                {"Id": "u-admin", "Policy": {"IsAdministrator": True}}])
                    if path.startswith("/Items/") and urllib.parse.parse_qs(parsed.query).get("userId") != ["u-admin"]:
                        return self._json(400, {})
                key = path.rsplit("/", 1)[-1]
                item = outer.items.get(key)
                if item is None:
                    return self._json(404, {})
                if outer.kind == "plex":
                    meta = {"ratingKey": key, "title": item["title"]}
                    if item.get("titleSort"):
                        meta["titleSort"] = item["titleSort"]
                    meta["Field"] = [{"name": "title", "locked": True}] if item["locked"] else []
                    return self._json(200, {"MediaContainer": {"Metadata": [meta]}})
                return self._json(200, {"Id": key, "Name": item["title"], "LockedFields": ["Name"] if item["locked"] else [],
                                        "Other": "kept"})

            def do_PUT(self):
                parsed = urllib.parse.urlparse(self.path)
                q = urllib.parse.parse_qs(parsed.query)
                if parsed.path.startswith("/library/sections/") and outer.section_edit_rejected:
                    raw = b"Bad request: secret-token-value"
                    self.send_response(400)
                    self.send_header("Content-Length", str(len(raw)))
                    self.end_headers()
                    self.wfile.write(raw)
                    return
                key = q["id"][0] if "id" in q else parsed.path.rsplit("/", 1)[-1]
                outer.writes.append(("PUT", key, q["title.value"][0]))
                if outer.keep:
                    outer.items[key]["title"] = q["title.value"][0]
                    outer.items[key]["locked"] = q["title.locked"][0] == "1" and outer.lock
                self._json(200, {})

            def do_POST(self):
                key = urllib.parse.urlparse(self.path).path.rsplit("/", 1)[-1]
                body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))))
                outer.writes.append(("POST", key, body["Name"], body.get("Other")))
                if outer.keep:
                    outer.items[key]["title"] = body["Name"]
                    outer.items[key]["locked"] = "Name" in body.get("LockedFields", []) and outer.lock
                self.send_response(204)
                self.end_headers()

        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.httpd.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.httpd.server_port}"

    def stop(self):
        self.httpd.shutdown()


def args_for(server, **more):
    base = dict(server=server, plex_section=4, kinds=None, limit=0, apply=False, yes=True, backup=None, delay=0.0)
    base.update(more)
    return argparse.Namespace(**base)


TRUTH = [book("a1", "The Long Road (Unabridged)"), book("a2", "Red Door (Unabridged)", author="Bob Ray"),
         book("a3", "Quiet River: Saga, Book 2 (Unabridged)")]


class ApplyTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.backup = os.path.join(self.tmp.name, "backup.json")
        self.lines = []

    def run_apply(self, fake, server_books, writer, **more):
        return ma.cmd_apply(args_for(fake.kind, backup=self.backup, **more), {}, self.lines.append, lambda _: "",
                            writer=writer, books=(TRUTH, server_books))

    def plex(self, **kw):
        fake = FakeServer("plex", {"101": "Long Road (Unabridged)", "102": "Red Door (Unabridged)", "103": "Quiet River"}, **kw)
        self.addCleanup(fake.stop)
        books = [book("101", "Long Road (Unabridged)"), book("102", "Red Door (Unabridged)", author="Bob Ray"), book("103", "Quiet River")]
        return fake, books, ma.PlexWriter(fake.url, "token", 4)

    def test_a_dry_run_changes_nothing_and_says_so(self):
        fake, books, writer = self.plex()
        self.assertEqual(self.run_apply(fake, books, writer), 0)
        self.assertEqual(fake.writes, [])
        self.assertFalse(os.path.exists(self.backup))
        self.assertIn("Dry run", self.lines[-1])

    def test_apply_changes_checks_locks_and_writes_a_backup(self):
        fake, books, writer = self.plex()
        self.assertEqual(self.run_apply(fake, books, writer, apply=True), 0)
        self.assertEqual(fake.items["101"], {"title": "The Long Road (Unabridged)", "locked": True})
        self.assertEqual(fake.items["103"]["title"], "Quiet River: Saga, Book 2 (Unabridged)")
        self.assertEqual(fake.items["102"]["title"], "Red Door (Unabridged)")  # already the same: untouched
        with open(self.backup, encoding="utf-8") as f:
            saved = json.load(f)
        self.assertEqual({i["id"]: i["oldTitle"] for i in saved["items"]}, {"101": "Long Road (Unabridged)", "103": "Quiet River"})

    def test_restore_puts_the_old_titles_back_but_not_over_a_hand_edit(self):
        fake, books, writer = self.plex()
        self.run_apply(fake, books, writer, apply=True)
        fake.items["103"]["title"] = "Edited by hand"
        code = ma.cmd_restore(argparse.Namespace(backup=self.backup, plex_section=4, apply=True, yes=True, delay=0.0), {},
                              self.lines.append, lambda _: "", writer=writer)
        self.assertEqual(code, 0)
        self.assertEqual(fake.items["101"], {"title": "Long Road (Unabridged)", "locked": False})
        self.assertEqual(fake.items["103"]["title"], "Edited by hand")

    def test_when_the_section_edit_is_refused_the_item_edit_is_tried(self):
        fake, books, writer = self.plex()
        fake.section_edit_rejected = True
        self.assertEqual(self.run_apply(fake, books, writer, apply=True, limit=1), 0)
        self.assertEqual(fake.items["101"]["title"], "The Long Road (Unabridged)")

    def test_a_refusal_shows_the_start_of_the_reply_without_the_token(self):
        fake, books, writer = self.plex()
        fake.section_edit_rejected = True
        writer = ma.PlexWriter(fake.url, "secret-token-value", 4)
        with self.assertRaises(ma.WriteError) as caught:
            ma._send(fake.url, "PUT", "/library/sections/4/all", writer._h, {"type": 9})
        self.assertIn("HTTP 400", str(caught.exception))
        self.assertIn("Bad request", str(caught.exception))
        self.assertNotIn("secret-token-value", str(caught.exception))

    def test_limit_changes_only_the_first_few(self):
        fake, books, writer = self.plex()
        self.run_apply(fake, books, writer, apply=True, limit=1)
        self.assertEqual(len(fake.writes), 1)

    def test_a_blank_plex_title_reads_as_its_title_sort_like_the_plan_did(self):
        fake, books, writer = self.plex()
        fake.items["103"]["title"] = ""
        fake.items["103"]["titleSort"] = "Quiet River"
        self.assertEqual(self.run_apply(fake, books, writer, apply=True), 0)
        self.assertEqual(fake.items["103"]["title"], "Quiet River: Saga, Book 2 (Unabridged)")

    def test_a_title_changed_since_the_plan_stops_everything_before_any_change(self):
        fake, books, writer = self.plex()
        fake.items["103"]["title"] = "Somebody renamed this"
        self.assertEqual(self.run_apply(fake, books, writer, apply=True), 1)
        self.assertEqual(fake.writes, [])
        self.assertFalse(os.path.exists(self.backup))
        self.assertIn("no longer reads as the plan listed it", " ".join(self.lines))
        self.assertIn("Somebody renamed this", " ".join(self.lines))

    def test_a_server_that_ignores_the_edit_stops_the_run(self):
        fake, books, writer = self.plex(keep=False)
        self.assertEqual(self.run_apply(fake, books, writer, apply=True), 1)
        self.assertEqual(len(fake.writes), 1)
        self.assertIn("did not keep", self.lines[-1])
        self.assertTrue(os.path.exists(self.backup))

    def test_a_server_that_does_not_lock_stops_the_run(self):
        fake, books, writer = self.plex(lock=False)
        self.assertEqual(self.run_apply(fake, books, writer, apply=True), 1)
        self.assertIn("not locked", self.lines[-1])

    def test_other_kinds_are_held_back_by_default(self):
        truth = [book("a1", "Name: Saga, Book 1")]
        fake = FakeServer("plex", {"101": "Name: Saga, Book 1 and more"})
        self.addCleanup(fake.stop)
        # a title that is longer than ABS's: kind "other", held back unless asked for
        changes, _ = ms.plan_titles(truth, [book("101", "Name")])
        self.assertEqual([c["kind"] for c in changes], ["add subtitle or series"])
        self.assertNotIn("other", ma.DEFAULT_KINDS)

    def test_jellyfin_apply_locks_the_name_and_keeps_the_rest_of_the_item(self):
        fake = FakeServer("jellyfin", {"j1": "Long Road (Unabridged)", "j3": "Quiet River"})
        self.addCleanup(fake.stop)
        books = [book("j1", "Long Road (Unabridged)"), book("j3", "Quiet River")]
        writer = ma.JellyfinWriter(fake.url, "token")
        self.assertEqual(self.run_apply(fake, books, writer, apply=True), 0)
        self.assertEqual(fake.items["j1"], {"title": "The Long Road (Unabridged)", "locked": True})
        self.assertTrue(all(w[3] == "kept" for w in fake.writes))  # the other fields went back unchanged

    def test_jellyfin_with_an_api_key_reads_items_as_the_first_administrator(self):
        fake = FakeServer("jellyfin", {"j1": "Long Road (Unabridged)", "j3": "Quiet River"})
        self.addCleanup(fake.stop)
        fake.needs_user = True
        books = [book("j1", "Long Road (Unabridged)"), book("j3", "Quiet River")]
        writer = ma.JellyfinWriter(fake.url, "token")
        self.assertEqual(self.run_apply(fake, books, writer, apply=True), 0)
        self.assertEqual(fake.items["j3"]["title"], "Quiet River: Saga, Book 2 (Unabridged)")

    def test_a_given_jellyfin_user_id_is_used_without_asking(self):
        fake = FakeServer("jellyfin", {"j1": "x"})
        self.addCleanup(fake.stop)
        fake.needs_user = True
        self.assertEqual(ma.JellyfinWriter(fake.url, "token", "u-admin").get("j1")["Name"], "x")

    def test_a_typed_confirmation_is_required_without_yes(self):
        fake, books, writer = self.plex()
        code = ma.cmd_apply(args_for("plex", apply=True, yes=False, backup=self.backup), {}, self.lines.append, lambda _: "no",
                            writer=writer, books=(TRUTH, books))
        self.assertEqual(code, 1)
        self.assertEqual(fake.writes, [])


if __name__ == "__main__":
    unittest.main()
