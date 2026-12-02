"""Tests of the folder matching and the series experiment (synthetic paths and books only).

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
import metadata_sources as so


def book(id, title, **more):
    base = {"id": id, "title": title, "subtitle": "", "author": "Ann Lee", "narrator": "", "series": "", "year": "",
            "asin": "", "isbn": "", "seconds": 36000.0, "path": ""}
    base.update(more)
    return base


class FolderKeysTest(unittest.TestCase):
    def test_the_same_folder_gives_the_same_key_whatever_the_mount(self):
        a = so.keys_of_path("/audiobooks/Ann Lee/Long Road")
        b = so.keys_of_path("/mnt/nas/books/Ann Lee/Long Road/")
        c = so.keys_of_path("D:\\media\\Ann Lee\\Long Road")
        self.assertEqual(a, b)
        self.assertEqual(a, c)
        self.assertEqual(len(a), 1)

    def test_accents_case_and_punctuation_do_not_matter(self):
        self.assertEqual(so.keys_of_path("/x/Zo\u00eb Fox/Caf\u00e9: Noir"), so.keys_of_path("/y/zoe fox/Cafe Noir"))

    def test_a_single_file_is_keyed_by_its_name_not_its_folder(self):
        one = so.keys_of_files(["/books/Ann Lee/Long Road.m4b"])
        other = so.keys_of_files(["/books/Ann Lee/Red Door.m4b"])
        self.assertEqual(one, so.keys_of_path("/srv/Ann Lee/Long Road.m4b"))
        self.assertNotEqual(one, other)  # two books in one author folder never share a key

    def test_several_files_are_keyed_by_the_folder_they_share_without_a_disc_folder(self):
        files = ["/books/Ann Lee/Long Road/CD1/01.mp3", "/books/Ann Lee/Long Road/CD2/01.mp3"]
        self.assertEqual(so.keys_of_files(files), so.keys_of_path("/anything/Ann Lee/Long Road"))
        self.assertEqual(so.keys_of_files([]), set())
        self.assertEqual(so.keys_of_path(""), set())


class GroupingTest(unittest.TestCase):
    def entries(self, rows):
        return [(name, book(id, title), keys) for name, id, title, keys in rows]

    def test_complete_missing_and_duplicate_folders(self):
        k1, k2, k3 = {"a/one"}, {"a/two"}, {"a/three"}
        groups, nokey = so.group_by_folder(self.entries([
            ("abs", "a1", "One", k1), ("plex", "p1", "One", k1), ("jellyfin", "j1", "One", k1),
            ("abs", "a2", "Two", k2), ("jellyfin", "j2", "Two", k2),                     # not on plex
            ("abs", "a3", "Three", k3), ("plex", "p3", "Three", k3), ("plex", "p3b", "Three", k3),
            ("jellyfin", "j3", "Three", k3),                                              # plex twice
            ("plex", "p9", "No folder", set()),
        ]))
        status = sorted(so.classify(g, ["abs", "plex", "jellyfin"]) for g in groups)
        self.assertEqual(status, ["complete", "missing from plex", "plex has it 2 times"])
        self.assertEqual([n for n, _ in nokey], ["plex"])

    def test_entries_sharing_any_key_are_one_book(self):
        groups, _ = so.group_by_folder(self.entries([
            ("abs", "a1", "One", {"x/one"}), ("plex", "p1", "One", {"x/one", "y/one"}), ("jellyfin", "j1", "One", {"y/one"}),
        ]))
        self.assertEqual(len(groups), 1)
        self.assertEqual(so.classify(groups[0], ["abs", "plex", "jellyfin"]), "complete")


class SeriesParseTest(unittest.TestCase):
    def test_parse(self):
        self.assertEqual(so.parse_series("Wandering Saga #2"), ("Wandering Saga", "2"))
        self.assertEqual(so.parse_series("Saga #2.5"), ("Saga", "2.5"))
        self.assertEqual(so.parse_series("Just A Name"), ("Just A Name", None))
        self.assertEqual(so.parse_series(""), (None, None))
        self.assertEqual(so.parse_series("  "), (None, None))


class FakeJellyfin:
    def __init__(self, keep_series=True):
        self.item = {"Id": "j1", "Name": "Long Road", "LockedFields": []}
        self.keep_series = keep_series
        outer = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_GET(self):
                raw = json.dumps(outer.item).encode()
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))))
                if outer.keep_series:
                    outer.item.update({k: v for k, v in body.items()})
                    for gone in [k for k in ("SeriesName", "IndexNumber") if k not in body]:
                        outer.item.pop(gone, None)
                self.send_response(204)
                self.end_headers()

        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.httpd.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.httpd.server_port}"

    def stop(self):
        self.httpd.shutdown()


class SeriesTestTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.backup = os.path.join(self.tmp.name, "b.json")
        self.lines = []
        self.truth = [book("a1", "Long Road", series="Wandering Saga #2")]
        self.jelly = [book("j1", "Long Road")]

    def fake(self, **kw):
        fake = FakeJellyfin(**kw)
        self.addCleanup(fake.stop)
        return fake, ma.JellyfinWriter(fake.url, "token", "u1")

    def args(self, **more):
        base = dict(apply=False, check=None, restore=None, backup=self.backup, plex_section=None)
        base.update(more)
        return argparse.Namespace(**base)

    def run_it(self, writer, **more):
        return so.cmd_series_test(self.args(**more), {}, self.lines.append, lambda _: "", writer=writer,
                                  books=(self.truth, self.jelly))

    def test_a_dry_run_says_which_book_and_changes_nothing(self):
        fake, writer = self.fake()
        self.assertEqual(self.run_it(writer), 0)
        self.assertNotIn("SeriesName", fake.item)
        self.assertTrue(any("Wandering Saga" in line for line in self.lines))
        self.assertFalse(os.path.exists(self.backup))

    def test_apply_writes_reads_back_and_keeps_a_backup_that_can_restore(self):
        fake, writer = self.fake()
        self.assertEqual(self.run_it(writer, apply=True), 0)
        self.assertEqual((fake.item["SeriesName"], fake.item["IndexNumber"]), ("Wandering Saga", 2))
        self.assertIn("KEPT", " ".join(self.lines))
        self.assertEqual(self.run_it(writer, check=self.backup), 0)
        self.assertIn("The values were KEPT.", self.lines[-1])
        self.assertEqual(self.run_it(writer, restore=self.backup, apply=True), 0)
        self.assertNotIn("SeriesName", fake.item)
        self.assertNotIn("IndexNumber", fake.item)

    def test_a_server_that_ignores_the_fields_is_reported(self):
        fake, writer = self.fake(keep_series=False)
        self.assertEqual(self.run_it(writer, apply=True), 0)
        self.assertIn("did NOT keep", " ".join(self.lines))

    def test_no_test_book_when_jellyfin_already_has_a_series(self):
        self.jelly = [book("j1", "Long Road", series="Already Set")]
        fake, writer = self.fake()
        self.assertEqual(self.run_it(writer), 1)


if __name__ == "__main__":
    unittest.main()
