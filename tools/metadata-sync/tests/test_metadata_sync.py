"""Tests of the metadata comparison (synthetic books only).

Run: python3 -m unittest discover -s tools/metadata-sync/tests
"""
import csv
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import metadata_sync as ms


def book(id, title, author="Ann Lee", seconds=36000.0, **more):
    base = {"id": id, "title": title, "subtitle": "", "author": author, "narrator": "", "series": "", "year": "",
            "asin": "", "isbn": "", "seconds": seconds}
    base.update(more)
    return base


class NormalisingTest(unittest.TestCase):
    def test_noise_prefixes_and_articles_are_ignored(self):
        self.assertEqual(ms.norm_title("The Long Road (Unabridged)"), ms.norm_title("Long Road"))
        self.assertEqual(ms.norm_title("03 - The Long Road [Audible]"), ms.norm_title("long road"))
        self.assertEqual(ms.norm_title("Café Noir"), ms.norm_title("Cafe Noir"))

    def test_the_first_author_decides(self):
        self.assertEqual(ms.norm_person("Ann Lee, Bob Ray"), ms.norm_person("ann lee"))
        self.assertEqual(ms.norm_person("A. N. Lee"), ms.norm_person("A.N. Lee"))
        self.assertNotEqual(ms.norm_person("Ann Lee"), ms.norm_person("Bob Ray"))


class MatchingTest(unittest.TestCase):
    def test_exact_title_only_fuzzy_and_none(self):
        truth = [book("a1", "Long Road"), book("a2", "Red Door", author="Bob Ray"), book("a3", "Quiet River Song")]
        others = [
            book("p1", "Long Road (Unabridged)"),               # exact after normalising
            book("p2", "Red Door", author="Rosa Ray"),        # title only: the author differs
            book("p3", "Quiet River Songs"),                    # fuzzy
            book("p4", "Something Else"),                       # not in ABS
        ]
        pairs, missing = ms.match(truth, others)
        hows = {o["id"]: (t["id"] if t else None, how) for o, t, how in pairs}
        self.assertEqual(hows["p1"], ("a1", "exact"))
        self.assertEqual(hows["p2"], ("a2", "title-only"))
        self.assertEqual(hows["p3"], ("a3", "fuzzy"))
        self.assertEqual(hows["p4"], (None, "none"))
        self.assertEqual(missing, [])

    def test_asin_wins_over_a_different_title(self):
        truth = [book("a1", "Real Title", asin="B0TESTASIN")]
        pairs, _ = ms.match(truth, [book("j1", "Wrong Name", author="Nobody", asin="b0testasin")])
        self.assertEqual((pairs[0][1]["id"], pairs[0][2]), ("a1", "asin"))

    def test_two_candidates_are_ambiguous_not_guessed(self):
        truth = [book("a1", "Same Name", seconds=1000), book("a2", "Same Name", seconds=1000)]
        pairs, _ = ms.match(truth, [book("p1", "Same Name", seconds=1000)])
        self.assertEqual((pairs[0][1], pairs[0][2]), (None, "ambiguous"))

    def test_a_very_different_length_is_a_different_book(self):
        truth = [book("a1", "Same Name", seconds=36000)]
        pairs, missing = ms.match(truth, [book("p1", "Same Name", seconds=7200)])
        self.assertEqual(pairs[0][2], "none")
        self.assertEqual([b["id"] for b in missing], ["a1"])

    def test_an_unknown_length_does_not_block_a_match(self):
        pairs, _ = ms.match([book("a1", "Long Road")], [book("p1", "Long Road", seconds=0)])
        self.assertEqual(pairs[0][2], "exact")


class SubtitleMatchingTest(unittest.TestCase):
    def test_number_prefixes_with_a_space(self):
        self.assertEqual(ms.norm_title("02 The Great Hunt"), ms.norm_title("The Great Hunt"))
        self.assertEqual(ms.norm_title("14a River of Souls"), ms.norm_title("River of Souls"))
        self.assertNotEqual(ms.norm_title("21 Lessons"), ms.norm_title("Lessons"))
        self.assertNotEqual(ms.norm_title("1984"), ms.norm_title(""))

    def test_a_server_title_without_the_subtitle_matches(self):
        truth = [book("a1", "All These Worlds: Saga, Book 3 (Unabridged)")]
        pairs, _ = ms.match(truth, [book("j1", "All These Worlds")])
        self.assertEqual((pairs[0][1]["id"], pairs[0][2]), ("a1", "subtitle"))

    def test_a_series_prefix_in_abs_matches(self):
        truth = [book("a1", "Big Saga - Quiet River")]
        pairs, _ = ms.match(truth, [book("p1", "Quiet River")])
        self.assertEqual((pairs[0][1]["id"], pairs[0][2]), ("a1", "subtitle"))

    def test_a_different_author_is_not_matched_by_subtitle(self):
        truth = [book("a1", "All These Worlds: Saga, Book 3")]
        pairs, _ = ms.match(truth, [book("j1", "All These Worlds", author="Someone Else")])
        self.assertEqual(pairs[0][2], "none")


class DifferencesTest(unittest.TestCase):
    def test_lists_only_the_fields_that_differ(self):
        t = book("a1", "Long Road", narrator="Cara Fox", series="Saga #2", year="2020")
        o = book("j1", "Long Road (Unabridged)", author="ann lee", narrator="C. Fox", series="Saga", year="2021")
        self.assertEqual(ms.differences(o, t), ["title", "narrator", "year"])

    def test_nothing_differs(self):
        t = book("a1", "Long Road")
        self.assertEqual(ms.differences(dict(t, id="p1"), t), [])


class ReportTest(unittest.TestCase):
    def test_counts_and_rows(self):
        truth = [book("a1", "Long Road"), book("a2", "Red Door"), book("a3", "Lonely One")]
        plex = [book("p1", "Long Road"), book("p2", "Red Door (Unabridged)"), book("p9", "Not There")]
        rows, counts = ms.build_report(truth, {"plex": plex})
        c = counts["plex"]
        self.assertEqual((c["same"], c["differ"], c["unmatched"], c["missing-here"]), (1, 1, 1, 1))
        self.assertEqual(sorted(r[1] for r in rows), ["DIFFERS", "MISSING_HERE", "NOT_IN_ABS", "SAME"])

    def test_duplicates_on_one_server(self):
        groups = ms.duplicates([book("p1", "Long Road"), book("p2", "The Long Road (Unabridged)"), book("p3", "Other")])
        self.assertEqual([[b["id"] for b in g] for g in groups], [["p1", "p2"]])


class PlanTest(unittest.TestCase):
    def test_safe_matches_change_and_the_kinds_are_named(self):
        truth = [book("a1", "The Long Road (Unabridged)"), book("a2", "Red Door: Saga, Book 2 (Unabridged)", author="Bob Ray"),
                 book("a3", "Quiet River")]
        others = [book("p1", "Long Road (Unabridged)"), book("p2", "Red Door", author="Bob Ray"), book("p3", "Quiet River")]
        changes, skipped = ms.plan_titles(truth, others)
        self.assertEqual({c["id"]: c["kind"] for c in changes}, {"p1": "add The/A/An", "p2": "add subtitle or series"})
        self.assertEqual(skipped, {"already the same": 1})
        self.assertEqual({c["id"]: c["proposed"] for c in changes}["p1"], "The Long Road (Unabridged)")

    def test_jellyfin_missing_unabridged(self):
        changes, _ = ms.plan_titles([book("a1", "Long Road (Unabridged)")], [book("j1", "Long Road")])
        self.assertEqual([c["kind"] for c in changes], ["add (Unabridged)"])

    def test_number_prefix_is_dropped(self):
        changes, _ = ms.plan_titles([book("a1", "The Great Hunt")], [book("p1", "02 The Great Hunt")])
        self.assertEqual([c["kind"] for c in changes], ["drop number prefix"])

    def test_title_only_ambiguous_and_duplicates_are_left_alone(self):
        truth = [book("a1", "Red Door", author="Bob Ray"), book("a2", "Same Name", seconds=1000), book("a3", "Same Name", seconds=1000),
                 book("a4", "Long Road (Unabridged)")]
        others = [
            book("p1", "Red Door (Unabridged)", author="Rosa Ray"),  # title only: another author
            book("p2", "Same Name", seconds=1000),                      # ambiguous
            book("p3", "Long Road"), book("p4", "The Long Road"),       # two server books for one ABS book
        ]
        changes, skipped = ms.plan_titles(truth, others)
        self.assertEqual(changes, [])
        self.assertEqual(skipped["ambiguous"], 1)
        self.assertEqual(skipped["one ABS book matches several here (duplicates)"], 2)
        self.assertTrue(any(k.startswith("matched only loosely") for k in skipped))

    def test_an_abs_title_that_is_a_web_address_is_never_proposed(self):
        changes, _ = ms.plan_titles([book("a1", "https://example.invalid/x.jpg")], [book("p1", "https://example.invalid/x.jpg ")])
        self.assertEqual(changes, [])
        self.assertFalse(ms.usable_title("https://example.invalid/x.jpg"))
        self.assertFalse(ms.usable_title("  "))


class PathShapeTest(unittest.TestCase):
    def test_ids_are_hidden(self):
        self.assertEqual(ms.path_shape("/api/libraries/lib_1234/items"), "/api/libraries/{x}/items")


class DiscoverTest(unittest.TestCase):
    def test_reads_nothing_without_settings_and_never_writes_servers(self):
        lines = []
        with tempfile.TemporaryDirectory() as d:
            code = ms.main(["discover", "--out", os.path.join(d, "r.csv")], env={}, out=lines.append)
        self.assertEqual(code, 1)
        self.assertIn("ABS_URL", lines[-1])

    def test_a_report_file_has_the_header(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "r.csv")
            rows, _ = ms.build_report([book("a1", "Long Road")], {"jellyfin": [book("j1", "Long Road")]})
            with open(path, "w", newline="", encoding="utf-8") as f:
                w = csv.writer(f)
                w.writerow(ms.HEADER)
                w.writerows(rows)
            with open(path, encoding="utf-8") as f:
                self.assertEqual(next(csv.reader(f)), ms.HEADER)


class RequestTest(unittest.TestCase):
    def test_a_request_names_itself_and_a_403_explains_itself(self):
        import threading
        from http.server import BaseHTTPRequestHandler, HTTPServer
        seen = []

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                seen.append(self.headers.get("User-Agent"))
                self.send_response(403)
                self.end_headers()

            def log_message(self, *args):
                pass

        server = HTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            with self.assertRaises(ms.SyncError) as caught:
                ms._get_json(f"http://127.0.0.1:{server.server_port}", "/api/libraries", {"Authorization": "Bearer x"})
        finally:
            server.shutdown()
        self.assertEqual(seen, [ms.USER_AGENT])
        self.assertIn("HTTP 403", str(caught.exception))
        self.assertIn("proxy", str(caught.exception))


if __name__ == "__main__":
    unittest.main()
