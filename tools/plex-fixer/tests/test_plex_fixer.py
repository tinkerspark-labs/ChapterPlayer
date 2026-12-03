"""Tests of the Plex fixer against a small fake Plex server (synthetic albums only).

Run: python3 -m unittest discover -s tools/plex-fixer/tests
"""

import json
import os
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import plex_fixer as pf  # noqa: E402

TOKEN = "synthetic-test-token"


def album(key, title, sort=None, thumb="/library/metadata/{k}/thumb/1", artist="Synthetic Author"):
    item = {"ratingKey": str(key), "type": "album", "title": title, "parentTitle": artist, "addedAt": 1700000000}
    if sort is not None:
        item["titleSort"] = sort
    if thumb:
        item["thumb"] = thumb.format(k=key)
    return item


class FakePlex:
    """State and behaviour switches of the fake server."""

    def __init__(self, albums):
        self.albums = {a["ratingKey"]: a for a in albums}
        self.log = []                    # (method, path, params) of every write
        self.ignore_title_writes = False  # answer 200 but keep the old title
        self.fail_title_for = set()       # rating keys whose title write answers 500
        self.ignore_lock = False          # keep the new title but do not lock it
        self.ignore_empty_title = False   # ignore an edit that sets an empty title (what a restore does to a blank one)
        self.ignore_posters = False       # answer 200 to an upload but keep the old cover
        self.ignore_paging = False        # answer the first page every time
        self.redirect_to = None           # answer GET /library/sections with a redirect to this address
        self.other_requests = []          # token headers a second server received


def make_handler(state):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def _send(self, status, body=b"{}"):
            if isinstance(body, (dict, list)):
                body = json.dumps(body).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def _route(self, method):
            length = int(self.headers.get("Content-Length") or 0)
            body = self.rfile.read(length) if length else b""
            parsed = urlparse(self.path)
            params = {k: v[0] for k, v in parse_qs(parsed.query, keep_blank_values=True).items()}
            path = parsed.path
            if self.headers.get("X-Plex-Token") != TOKEN:
                return self._send(401)
            if method != "GET":
                state.log.append((method, path, params))
            if method == "GET" and path == "/library/sections" and state.redirect_to:
                self.send_response(302)
                self.send_header("Location", state.redirect_to + "/library/sections")
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
            if method == "GET" and path == "/library/sections":
                return self._send(200, {"MediaContainer": {"Directory": [
                    {"key": "4", "type": "artist", "title": "Audiobooks"}, {"key": "2", "type": "movie", "title": "Films"}]}})
            if method == "GET" and path == "/library/sections/4/all":
                start = 0 if state.ignore_paging else int(self.headers.get("X-Plex-Container-Start", "0"))
                size = int(self.headers.get("X-Plex-Container-Size", "50"))
                items = list(state.albums.values())
                return self._send(200, {"MediaContainer": {"size": len(items[start:start + size]), "totalSize": len(items),
                                                           "Metadata": items[start:start + size]}})
            if method == "GET" and path.startswith("/library/metadata/"):
                item = state.albums.get(path.rsplit("/", 1)[1])
                return self._send(200, {"MediaContainer": {"Metadata": [item]}}) if item else self._send(404)
            if method == "PUT" and path == "/library/sections/4/all":
                key = params["id"]
                if key in state.fail_title_for:
                    return self._send(500)
                if not state.ignore_title_writes and not (state.ignore_empty_title and not params["title.value"].strip()):
                    item = state.albums[key]
                    item["title"] = params["title.value"]
                    locked = params.get("title.locked") == "1" and not state.ignore_lock
                    item["Field"] = [{"name": "title", "locked": True}] if locked else []
                return self._send(200)
            if method == "PUT" and path.endswith("/refresh"):
                return self._send(200)
            if method == "POST" and path.endswith("/posters"):
                key = path.split("/")[3]
                if not state.ignore_posters:
                    state.albums[key]["thumb"] = f"/library/metadata/{key}/thumb/9"
                    state.albums[key]["_uploaded"] = len(body)
                return self._send(200)
            return self._send(404)

        def do_GET(self): self._route("GET")
        def do_PUT(self): self._route("PUT")
        def do_POST(self): self._route("POST")

    return Handler


class PlexFixerTest(unittest.TestCase):
    def setUp(self):
        self.state = FakePlex([
            album(1, "", "Synthetic Book One"),
            album(2, "A Real Title", "Real Title, A"),
            album(3, "", "Synthetic Book Three", thumb=None),
            album(4, "", None),                      # blank and no titleSort: cannot be fixed
            album(5, "  ", " Synthetic Book Five "),
            album(6, "Titled Without Cover", "Titled Without Cover", thumb=None),
        ])
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(self.state))
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.env = {"PLEX_URL": f"http://127.0.0.1:{self.server.server_address[1]}", "PLEX_TOKEN": TOKEN}
        self.tmp = tempfile.TemporaryDirectory()
        self.out = []

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.tmp.cleanup()

    def run_cli(self, *argv, answer=""):
        code = pf.main(list(argv), env=self.env, out=self.out.append, confirm=lambda prompt: answer)
        return code, "\n".join(self.out)

    def writes(self):
        return [w for w in self.state.log if w[0] in ("PUT", "POST")]

    def backup_path(self):
        return os.path.join(self.tmp.name, "backup.json")

    # --- reading ------------------------------------------------------------------------------------------------

    def test_sections_lists_only_music(self):
        code, text = self.run_cli("sections")
        self.assertEqual(0, code)
        self.assertIn("section 4: Audiobooks", text)
        self.assertNotIn("Films", text)

    def test_report_counts_and_changes_nothing(self):
        code, text = self.run_cli("report", "--section", "4")
        self.assertEqual(0, code)
        self.assertIn("6 albums", text)
        self.assertIn("empty title: 4 (3 can be fixed from titleSort, 1 cannot)", text)
        self.assertIn("no cover:    2", text)
        self.assertEqual([], self.writes())

    def test_report_reads_every_page(self):
        self.state.albums = {str(k): album(k, "", f"Sort {k}") for k in range(1, 451)}
        _, text = self.run_cli("report", "--section", "4")
        self.assertIn("450 albums", text)

    def test_report_writes_a_csv_on_request(self):
        path = os.path.join(self.tmp.name, "albums.csv")
        self.run_cli("report", "--section", "4", "--csv", path)
        with open(path, encoding="utf-8") as f:
            lines = f.read().splitlines()
        self.assertEqual("ratingKey,artist,title,titleSort,hasCover,addedAt", lines[0])
        self.assertEqual(7, len(lines))

    # --- titles -------------------------------------------------------------------------------------------------

    def test_a_dry_run_changes_nothing_and_writes_no_backup(self):
        code, text = self.run_cli("fix-titles", "--section", "4", "--backup", self.backup_path())
        self.assertEqual(0, code)
        self.assertIn("3 album titles would be set", text)
        self.assertIn("Dry run", text)
        self.assertEqual([], self.writes())
        self.assertFalse(os.path.exists(self.backup_path()))

    def test_apply_sets_only_empty_titles_that_have_a_sort_title_and_locks_them(self):
        code, text = self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.assertEqual(0, code, text)
        a = self.state.albums
        self.assertEqual("Synthetic Book One", a["1"]["title"])
        self.assertEqual("Synthetic Book Three", a["3"]["title"])
        self.assertEqual("Synthetic Book Five", a["5"]["title"])       # trimmed
        self.assertEqual("A Real Title", a["2"]["title"])               # untouched
        self.assertEqual("", a["4"]["title"])                           # nothing to set it from
        self.assertEqual("Titled Without Cover", a["6"]["title"])
        self.assertTrue(pf.title_locked(a["1"]))
        self.assertEqual(3, len(self.writes()))

    def test_the_backup_is_written_before_the_first_change_and_holds_no_token(self):
        self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        with open(self.backup_path(), encoding="utf-8") as f:
            raw = f.read()
        self.assertNotIn(TOKEN, raw)
        backup = json.loads(raw)
        self.assertEqual("4", backup["section"])
        self.assertEqual({"1", "3", "5"}, {i["ratingKey"] for i in backup["items"]})
        self.assertEqual("  ", next(i["oldTitle"] for i in backup["items"] if i["ratingKey"] == "5"))

    def test_limit_changes_only_the_first_few(self):
        self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--limit", "1", "--delay", "0", "--backup", self.backup_path())
        self.assertEqual(1, len(self.writes()))
        self.assertEqual("Synthetic Book One", self.state.albums["1"]["title"])
        self.assertEqual("", self.state.albums["3"]["title"])

    def test_the_typed_confirmation_is_needed_without_yes(self):
        code, text = self.run_cli("fix-titles", "--section", "4", "--apply", "--delay", "0", "--backup", self.backup_path(), answer="yes")
        self.assertEqual(1, code)
        self.assertIn("Cancelled", text)
        self.assertEqual([], self.writes())
        code, _ = self.run_cli("fix-titles", "--section", "4", "--apply", "--delay", "0", "--backup", self.backup_path(), answer="APPLY 3")
        self.assertEqual(0, code)
        self.assertEqual(3, len(self.writes()))

    def test_a_server_that_ignores_the_edit_stops_the_run_at_the_first_album(self):
        self.state.ignore_title_writes = True
        code, text = self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.assertEqual(1, code)
        self.assertIn("did not keep the new title", text)
        self.assertEqual(1, len(self.writes()))

    def test_an_error_mid_run_stops_and_says_how_far_it_got(self):
        self.state.fail_title_for = {"3"}
        code, text = self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.assertEqual(1, code)
        self.assertIn("STOPPED after 1 changes", text)
        self.assertEqual("Synthetic Book One", self.state.albums["1"]["title"])
        self.assertEqual("  ", self.state.albums["5"]["title"])  # not reached, left as it was

    def test_restore_puts_titles_back_but_leaves_a_hand_edit_alone(self):
        self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.state.albums["3"]["title"] = "Edited By Hand Since"
        code, text = self.run_cli("restore", "--backup", self.backup_path(), "--apply", "--yes", "--delay", "0")
        self.assertEqual(0, code, text)
        self.assertIn("2 of 3 titles can be restored", text)
        self.assertEqual("", self.state.albums["1"]["title"])
        self.assertEqual("  ", self.state.albums["5"]["title"])
        self.assertEqual("Edited By Hand Since", self.state.albums["3"]["title"])

    def test_restore_is_a_dry_run_by_default(self):
        self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        before = len(self.writes())
        _, text = self.run_cli("restore", "--backup", self.backup_path())
        self.assertIn("Dry run", text)
        self.assertEqual(before, len(self.writes()))

    # --- number prefixes ----------------------------------------------------------------------------------------

    def numbered(self):
        """Adds albums with number-like titles: two with a series number typed in, three that are real titles."""
        for key, title in ((7, "01 Synthetic Saga Book"), (8, "00 - Synthetic Prequel"), (9, "10 Synthetic Things"),
                           (10, "1984 Synthetic"), (11, "02")):
            self.state.albums[str(key)] = album(key, title, title)

    def test_strip_prefix_plans_only_zero_padded_numbers_and_leaves_real_titles(self):
        self.numbered()
        code, text = self.run_cli("strip-prefix", "--section", "4")
        self.assertEqual(0, code)
        self.assertIn("2 album titles would lose a zero-padded number prefix", text)
        self.assertIn("'01 Synthetic Saga Book' -> 'Synthetic Saga Book'", text)
        self.assertIn("'00 - Synthetic Prequel' -> 'Synthetic Prequel'", text)
        self.assertIn("3 other titles that start with a number are left alone", text)
        self.assertIn("Dry run", text)
        self.assertEqual([], self.writes())

    def test_strip_prefix_apply_renames_locks_backs_up_and_restore_undoes_it(self):
        self.numbered()
        code, text = self.run_cli("strip-prefix", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.assertEqual(0, code, text)
        a = self.state.albums
        self.assertEqual("Synthetic Saga Book", a["7"]["title"])
        self.assertEqual("Synthetic Prequel", a["8"]["title"])
        self.assertEqual("10 Synthetic Things", a["9"]["title"])
        self.assertEqual("1984 Synthetic", a["10"]["title"])
        self.assertEqual("02", a["11"]["title"])
        self.assertTrue(pf.title_locked(a["7"]))
        with open(self.backup_path(), encoding="utf-8") as f:
            backup = json.load(f)
        self.assertEqual({"01 Synthetic Saga Book", "00 - Synthetic Prequel"}, {i["oldTitle"] for i in backup["items"]})
        code, _ = self.run_cli("restore", "--backup", self.backup_path(), "--apply", "--yes", "--delay", "0")
        self.assertEqual(0, code)
        self.assertEqual("01 Synthetic Saga Book", a["7"]["title"])
        self.assertEqual("00 - Synthetic Prequel", a["8"]["title"])

    def test_a_rename_that_matches_an_existing_title_is_skipped_unless_allowed(self):
        self.numbered()
        self.state.albums["12"] = album(12, "Synthetic Saga Book", "Synthetic Saga Book")
        _, text = self.run_cli("strip-prefix", "--section", "4")
        self.assertIn("left alone because the new title would match another album", text)
        self.assertIn("1 album titles would lose", text)  # only the prequel
        self.run_cli("strip-prefix", "--section", "4", "--allow-clash", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.assertEqual("Synthetic Saga Book", self.state.albums["7"]["title"])

    def test_two_renames_that_would_collide_with_each_other_are_both_skipped(self):
        self.state.albums = {"1": album(1, "01 Synthetic Same", "01 Synthetic Same"), "2": album(2, "02 Synthetic Same", "02 Synthetic Same"),
                             "3": album(3, "03 Synthetic Other", "03 Synthetic Other")}
        _, text = self.run_cli("strip-prefix", "--section", "4")
        self.assertIn("1 album titles would lose", text)
        self.assertIn("2 are left alone because the new title would match", text)

    def test_a_lone_numbered_title_by_an_artist_is_not_stripped_unless_included(self):
        self.state.albums = {"1": album(1, "04 Synthetic Seasons", "04 Synthetic Seasons", artist="Solo Artist"),
                             "2": album(2, "01 Synthetic Saga A", "x", artist="Series Artist"),
                             "3": album(3, "02 Synthetic Saga B", "x", artist="Series Artist")}
        _, text = self.run_cli("strip-prefix", "--section", "4")
        self.assertIn("2 album titles would lose", text)
        self.assertIn("1 numbered titles are left alone because their artist has no other numbered album", text)
        self.run_cli("strip-prefix", "--section", "4", "--include-single", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.assertEqual("Synthetic Seasons", self.state.albums["1"]["title"])

    def test_strip_prefix_stops_before_any_change_when_a_title_changed_meanwhile(self):
        self.numbered()
        original = pf.Plex.albums

        def stale(self_, section):
            listed = original(self_, section)
            self.state.albums["8"]["title"] = "Renamed Meanwhile"
            return listed
        pf.Plex.albums = stale
        try:
            code, text = self.run_cli("strip-prefix", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        finally:
            pf.Plex.albums = original
        self.assertEqual(1, code)
        self.assertIn("changed since the list was read", text)
        self.assertEqual([], self.writes())

    def test_strip_prefix_with_nothing_to_do_changes_nothing(self):
        code, text = self.run_cli("strip-prefix", "--section", "4", "--apply", "--yes")
        self.assertEqual(0, code)
        self.assertIn("0 album titles would lose", text)
        self.assertEqual([], self.writes())

    def test_prefix_rule_in_isolation(self):
        for title, expected in (("01 The Book", "The Book"), ("00 - Zero", "Zero"), ("07. Seven", "Seven"), ("09: Nine", "Nine"),
                                ("01-Title", "Title"), ("01.Title", "Title"), ("01_Title", "Title"), ("05 'Quoted'", "'Quoted'"),
                                ("007 Synthetic", None), ("010 Padded Three", None), ("10 Things", None), ("1984", None),
                                ("0 Hour", None), ("01", None), ("01   ", None), ("01.5 Half", None), ("01 1984", None),
                                ("The 01 Book", None), ("0\u0663 Arabic", None), ("", None)):
            self.assertEqual(expected, pf.prefix_free(title), title)

    # --- art ----------------------------------------------------------------------------------------------------

    def test_refresh_art_asks_only_for_albums_without_a_cover(self):
        _, dry = self.run_cli("refresh-art", "--section", "4")
        self.assertIn("2 albums have no cover", dry)
        self.assertEqual([], self.writes())
        self.run_cli("refresh-art", "--section", "4", "--apply", "--yes", "--delay", "0")
        refreshed = sorted(p.split("/")[3] for _, p, _ in self.writes())
        self.assertEqual(["3", "6"], refreshed)

    def test_set_posters_uploads_by_rating_key_and_skips_albums_that_have_one(self):
        folder = os.path.join(self.tmp.name, "posters")
        os.mkdir(folder)
        for name, data in (("3.jpg", b"jpegbytes"), ("6.png", b"pngbytes"), ("1.jpg", b"x"), ("999.jpg", b"y"), ("cover.jpg", b"z")):
            with open(os.path.join(folder, name), "wb") as f:
                f.write(data)
        _, dry = self.run_cli("set-posters", "--section", "4", "--poster-dir", folder)
        self.assertIn("2 covers would be uploaded (1 files name no album", dry)
        self.assertEqual([], self.writes())
        code, text = self.run_cli("set-posters", "--section", "4", "--poster-dir", folder, "--apply", "--yes", "--delay", "0")
        self.assertEqual(0, code, text)
        self.assertEqual(len(b"jpegbytes"), self.state.albums["3"]["_uploaded"])
        self.assertEqual(len(b"pngbytes"), self.state.albums["6"]["_uploaded"])
        self.assertNotIn("_uploaded", self.state.albums["1"])  # already had a cover, so skipped

    def test_a_redirect_is_not_followed_so_the_token_cannot_leave(self):
        other = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(FakePlex([])))
        seen = []

        class Spy(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_GET(self):
                seen.append(self.headers.get("X-Plex-Token"))
                self.send_response(200)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        spy = ThreadingHTTPServer(("127.0.0.1", 0), Spy)
        threading.Thread(target=spy.serve_forever, daemon=True).start()
        self.state.redirect_to = f"http://127.0.0.1:{spy.server_address[1]}"
        try:
            code, text = self.run_cli("sections")
        finally:
            spy.shutdown(); spy.server_close(); other.server_close()
        self.assertEqual(2, code)
        self.assertIn("redirects are not followed", text)
        self.assertEqual([], seen)

    def test_a_replace_upload_that_the_server_ignores_is_caught(self):
        folder = os.path.join(self.tmp.name, "posters")
        os.mkdir(folder)
        with open(os.path.join(folder, "1.jpg"), "wb") as f:
            f.write(b"new")
        self.state.ignore_posters = True
        code, text = self.run_cli("set-posters", "--section", "4", "--poster-dir", folder, "--replace", "--apply", "--yes", "--delay", "0")
        self.assertEqual(1, code)
        self.assertIn("no new cover", text)

    def test_restore_stops_when_plex_does_not_take_the_old_title_back(self):
        self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.state.ignore_empty_title = True
        code, text = self.run_cli("restore", "--backup", self.backup_path(), "--apply", "--yes", "--delay", "0")
        self.assertEqual(1, code)
        self.assertIn("did not take the old title back", text)

    def test_a_title_that_is_not_locked_stops_the_run(self):
        self.state.ignore_lock = True
        code, text = self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.assertEqual(1, code)
        self.assertIn("did not lock it", text)
        self.assertEqual(1, len(self.writes()))

    def test_sort_titles_that_look_like_sort_keys_are_flagged_and_can_be_skipped(self):
        self.state.albums["1"]["titleSort"] = "hobbit, the"
        _, dry = self.run_cli("fix-titles", "--section", "4")
        self.assertIn("1 of the sort titles look like a sort key", dry)
        self.assertIn("'hobbit, the'", dry)
        code, _ = self.run_cli("fix-titles", "--section", "4", "--only-clean", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.assertEqual(0, code)
        self.assertEqual("", self.state.albums["1"]["title"])
        self.assertEqual("Synthetic Book Three", self.state.albums["3"]["title"])

    def test_an_album_that_changed_since_the_list_was_read_stops_before_any_change(self):
        original = pf.Plex.albums

        def stale(self_, section):
            listed = original(self_, section)
            self.state.albums["3"]["title"] = "Named Meanwhile"
            return listed
        pf.Plex.albums = stale
        try:
            code, text = self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        finally:
            pf.Plex.albums = original
        self.assertEqual(1, code)
        self.assertIn("changed since the list was read", text)
        self.assertEqual([], self.writes())
        self.assertFalse(os.path.exists(self.backup_path()))

    def test_keys_must_be_numbers(self):
        with self.assertRaises(SystemExit):
            self.run_cli("report", "--section", "4/../../x")
        with open(self.backup_path(), "w", encoding="utf-8") as f:
            json.dump({"section": "4/../x", "items": []}, f)
        code, text = self.run_cli("restore", "--backup", self.backup_path())
        self.assertEqual(2, code)
        self.assertIn("not a numeric key", text)

    def test_a_server_that_ignores_paging_does_not_duplicate_albums(self):
        self.state.albums = {str(k): album(k, "", f"Sort {k}") for k in range(1, 451)}
        self.state.ignore_paging = True
        _, text = self.run_cli("report", "--section", "4")
        self.assertIn("200 albums in section 4", text)

    # --- the token ----------------------------------------------------------------------------------------------

    def test_a_wrong_token_is_an_error_that_does_not_show_it(self):
        self.env["PLEX_TOKEN"] = "wrong-token-value"
        code, text = self.run_cli("report", "--section", "4")
        self.assertEqual(2, code)
        self.assertIn("HTTP 401", text)
        self.assertNotIn("wrong-token-value", text)

    def test_missing_settings_are_an_error(self):
        self.env.pop("PLEX_TOKEN")
        code, text = self.run_cli("sections")
        self.assertEqual(2, code)
        self.assertIn("PLEX_URL and PLEX_TOKEN", text)

    def test_the_token_is_never_in_any_output(self):
        self.run_cli("report", "--section", "4")
        self.run_cli("fix-titles", "--section", "4", "--apply", "--yes", "--delay", "0", "--backup", self.backup_path())
        self.assertNotIn(TOKEN, "\n".join(self.out))


if __name__ == "__main__":
    unittest.main()
