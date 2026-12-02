#!/usr/bin/env python3
"""Compares the books of Plex and Jellyfin with Audiobookshelf (the source of truth) and reports what differs.

READ ONLY. This version only reads the three servers and writes a report; it never changes a server. Python 3, standard
library only. Addresses and tokens come from the environment (never the command line):

  ABS_URL, ABS_TOKEN                 Audiobookshelf (an API token)
  PLEX_URL, PLEX_TOKEN               Plex (optional)           --plex-section KEY  (a music section holding the audiobooks)
  JELLYFIN_URL, JELLYFIN_TOKEN       Jellyfin (optional; an API key or a user token)

  python3 tools/metadata-sync/metadata_sync.py discover --plex-section 4 --out metadata-sync-report.csv

The report is a CSV (real titles: it is git-ignored, keep it out of commits) and a summary on screen.
"""
import argparse
import csv
import difflib
import json
import os
import re
import sys
import unicodedata
import urllib.error
import urllib.parse
import urllib.request

TIMEOUT = 60
PAGE = 200
FUZZY_TITLE = 0.88
USER_AGENT = "ChapterPlayer-metadata-sync/1.0"


class SyncError(Exception):
    pass


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def _get_json(base, path, headers, params=None):
    url = base.rstrip("/") + path
    if params:
        url += "?" + urllib.parse.urlencode(params, quote_via=urllib.parse.quote)
    # Some proxies in front of a server refuse the default "Python-urllib" identity with a 403.
    request = urllib.request.Request(url, method="GET", headers={"User-Agent": USER_AGENT, **headers})
    try:
        with urllib.request.build_opener(_NoRedirect).open(request, timeout=TIMEOUT) as response:
            return json.loads(response.read())
    except urllib.error.HTTPError as e:
        hint = {401: " (the token is wrong or expired)",
                403: " (refused: a proxy in front of the server may block scripts, or this token may not be allowed to read this)",
                404: " (wrong address, or not that kind of server)"}.get(e.code, "")
        raise SyncError(f"GET {path_shape(path)} answered HTTP {e.code}{hint}") from None
    except (urllib.error.URLError, TimeoutError, OSError, ValueError) as e:
        raise SyncError(f"GET {path_shape(path)} failed: {type(e).__name__}") from None


def path_shape(path):
    """A path with ids and numbers hidden, for messages."""
    parts = [p for p in path.split("/") if p]
    return "/" + "/".join(p if p.isalpha() and len(p) <= 12 else "{x}" for p in parts[:6])


# --- reading the servers -----------------------------------------------------------------------------------------

def read_abs(base, token):
    """Every book of every book library: dicts with title, author, narrator, series, year, asin, isbn, seconds, id."""
    headers = {"Authorization": f"Bearer {token}", "Accept": "application/json"}
    books = []
    for lib in _get_json(base, "/api/libraries", headers).get("libraries", []):
        if lib.get("mediaType") != "book":
            continue
        data = _get_json(base, f"/api/libraries/{lib['id']}/items", headers, {"limit": 0, "minified": 1})
        for item in data.get("results", []):
            meta = (item.get("media") or {}).get("metadata") or {}
            books.append({
                "id": item.get("id", ""), "title": meta.get("title") or "", "subtitle": meta.get("subtitle") or "",
                "author": meta.get("authorName") or "", "narrator": meta.get("narratorName") or "",
                "series": meta.get("seriesName") or "", "year": str(meta.get("publishedYear") or ""),
                "asin": meta.get("asin") or "", "isbn": meta.get("isbn") or "",
                "seconds": float((item.get("media") or {}).get("duration") or 0),
                "path": item.get("path") or item.get("relPath") or "",
            })
    return books


def read_plex(base, token, section):
    headers = {"X-Plex-Token": token, "Accept": "application/json", "X-Plex-Client-Identifier": "metadata-sync"}
    books, start = [], 0
    while True:
        h = dict(headers, **{"X-Plex-Container-Start": str(start), "X-Plex-Container-Size": str(PAGE)})
        data = _get_json(base, f"/library/sections/{int(section)}/all", h, {"type": 9})
        container = data.get("MediaContainer", {})
        items = container.get("Metadata", [])
        for a in items:
            books.append({
                "id": str(a.get("ratingKey", "")), "title": a.get("title") or a.get("titleSort") or "",
                "author": a.get("parentTitle") or "", "narrator": "", "series": "",
                "year": str(a.get("year") or ""), "asin": "", "isbn": "",
                "seconds": float(a.get("duration") or 0) / 1000.0,
            })
        start += len(items)
        if not items or start >= container.get("totalSize", container.get("size", len(items))):
            return books


def read_jellyfin(base, token):
    headers = {"Authorization": f'MediaBrowser Token="{token}"', "Accept": "application/json"}
    books, start = [], 0
    while True:
        data = _get_json(base, "/Items", headers, {
            "IncludeItemTypes": "AudioBook", "Recursive": "true", "Fields": "People,ProviderIds,Path",
            "StartIndex": start, "Limit": PAGE, "EnableTotalRecordCount": "true"})
        items = data.get("Items", [])
        for it in items:
            people = it.get("People") or []
            author = next((p.get("Name") for p in people if str(p.get("Type")).lower() == "author" and p.get("Name")), None) \
                or it.get("AlbumArtist") or (it.get("Artists") or [""])[0]
            narrators = ", ".join(p.get("Name") for p in people if str(p.get("Type")).lower() == "narrator" and p.get("Name"))
            ids = it.get("ProviderIds") or {}
            books.append({
                "id": it.get("Id", ""), "title": it.get("Name") or "", "author": author or "", "narrator": narrators,
                "series": it.get("SeriesName") or "", "year": str(it.get("ProductionYear") or ""),
                "asin": ids.get("Audible") or ids.get("AudibleAsin") or ids.get("Asin") or "", "isbn": "",
                "seconds": float(it.get("RunTimeTicks") or 0) / 10_000_000.0,
                "path": it.get("Path") or "",
            })
        start += len(items)
        if not items or start >= data.get("TotalRecordCount", start):
            return books


# --- normalising and matching ------------------------------------------------------------------------------------

NOISE = re.compile(r"\((?:un)?abridged\)|\[[^\]]*\]|\((?:audible|audio)[^)]*\)|\b(?:un)?abridged\b|\b(?:a )?novel\b", re.I)
# "03 - Title", "03. Title", and a zero-padded or lettered number with a space ("02 Title", "14a Title"); not "21 Lessons".
LEAD_NUMBER = re.compile(r"^\s*(?:0?\d{1,3}\s*[-._:]\s*|(?:0\d|\d{2}[a-z])\s+(?=\S))")
LEAD_ARTICLE = re.compile(r"^(the|a|an)\s+")


def fold(text):
    text = unicodedata.normalize("NFKD", text or "")
    return "".join(c for c in text if not unicodedata.combining(c))


def norm_title(title):
    t = fold(title).lower()
    t = NOISE.sub(" ", t)
    t = LEAD_NUMBER.sub("", t)
    t = re.sub(r"[^a-z0-9]+", " ", t).strip()
    return LEAD_ARTICLE.sub("", t)


def title_keys(title):
    """The other names a title can go by: without a subtitle ("Title: Series, Book 3") and without a series prefix
    ("Series - Title"). Never the full title (that is [norm_title])."""
    keys = set()
    clean = NOISE.sub(" ", title or "")
    head = re.split(r":\s|\s[-–—]\s", clean, maxsplit=1)[0]
    tail = re.split(r"\s[-–—]\s", clean, maxsplit=1)[-1]
    for part in (head, tail):
        k = norm_title(part)
        if k and k != norm_title(title):
            keys.add(k)
    return keys


def norm_person(name):
    first = re.split(r"\s*(?:,|;|&|\band\b)\s*", fold(name or "").strip(), maxsplit=1)[0]
    return re.sub(r"[^a-z0-9]+", "", first.lower())


def duration_close(a, b):
    """Unknown (0) is never a mismatch; otherwise within 2% or 5 minutes, like the app's merge."""
    if not a or not b:
        return True
    return abs(a - b) <= max(300.0, 0.02 * max(a, b))


def match(truth, others):
    """For each book of [others], its ABS book and how it matched. Returns (pairs, only_in_truth).
    pair = (other, abs_book or None, how) with how in asin, exact, title-only, fuzzy, ambiguous, none."""
    by_asin = {}
    for b in truth:
        if b["asin"]:
            by_asin.setdefault(b["asin"].upper(), []).append(b)
    by_title = {}
    for b in truth:
        by_title.setdefault(norm_title(b["title"]), []).append(b)
    titles = list(by_title)
    by_alt = {}
    for b in truth:
        for k in title_keys(b["title"]):
            by_alt.setdefault(k, []).append(b)
    claimed, pairs = set(), []
    for o in others:
        found, how = None, "none"
        asin = (o["asin"] or "").upper()
        if asin and len(by_asin.get(asin, [])) == 1:
            found, how = by_asin[asin][0], "asin"
        else:
            candidates = [b for b in by_title.get(norm_title(o["title"]), []) if duration_close(o["seconds"], b["seconds"])]
            same_author = [b for b in candidates if norm_person(b["author"]) == norm_person(o["author"])]
            if len(same_author) == 1:
                found, how = same_author[0], "exact"
            elif len(same_author) > 1:
                how = "ambiguous"
            elif len(candidates) == 1:
                found, how = candidates[0], "title-only"
            elif len(candidates) > 1:
                how = "ambiguous"
            else:
                near = difflib.get_close_matches(norm_title(o["title"]), titles, n=3, cutoff=FUZZY_TITLE)
                options = [b for t in near for b in by_title[t]
                           if norm_person(b["author"]) == norm_person(o["author"]) and duration_close(o["seconds"], b["seconds"])]
                if len(options) == 1:
                    found, how = options[0], "fuzzy"
                elif len(options) > 1:
                    how = "ambiguous"
                else:
                    # The server's title is ABS's without its subtitle or series prefix (or the other way round).
                    keys = {norm_title(o["title"])} | title_keys(o["title"])
                    alt = {b["id"]: b for k in keys for b in by_alt.get(k, [])}
                    alt.update({b["id"]: b for b in truth if norm_title(b["title"]) in keys})
                    options = [b for b in alt.values()
                               if norm_person(b["author"]) == norm_person(o["author"]) and duration_close(o["seconds"], b["seconds"])]
                    if len(options) == 1:
                        found, how = options[0], "subtitle"
                    elif len(options) > 1:
                        how = "ambiguous"
        if found is not None:
            claimed.add(found["id"])
        pairs.append((o, found, how))
    return pairs, [b for b in truth if b["id"] not in claimed]


def differences(o, t):
    """What differs between a server's book [o] and the ABS book [t] (raw text, not the normalised form)."""
    diffs = []
    if o["title"].strip() != t["title"].strip():
        diffs.append("title")
    if o["author"].strip().lower() != t["author"].strip().lower():
        diffs.append("author")
    if o["narrator"] and t["narrator"] and norm_person(o["narrator"]) != norm_person(t["narrator"]):
        diffs.append("narrator")
    if o["series"] and t["series"] and norm_title(o["series"]) != norm_title(re.sub(r"\s*#\S+$", "", t["series"])):
        diffs.append("series")
    if o["year"] and t["year"] and o["year"] != t["year"]:
        diffs.append("year")
    return diffs


def build_report(truth, servers):
    """Rows for the CSV and counts for the summary. [servers] maps a name to its list of books."""
    rows, counts = [], {}
    for name, books in servers.items():
        pairs, missing = match(truth, books)
        c = counts[name] = {"books": len(books), "same": 0, "differ": 0, "title-only": 0, "ambiguous": 0, "unmatched": 0,
                            "missing-here": len(missing)}
        for o, t, how in pairs:
            if t is None or how == "ambiguous":
                c["ambiguous" if how == "ambiguous" else "unmatched"] += 1
                rows.append([name, "AMBIGUOUS" if how == "ambiguous" else "NOT_IN_ABS", o["id"], "", o["title"], "",
                             o["author"], "", "", "", "", ""])
                continue
            diffs = differences(o, t)
            c["same" if not diffs else "differ"] += 1
            if how == "title-only":
                c["title-only"] += 1
            rows.append([name, ("SAME" if not diffs else "DIFFERS") + (" (author differs: check)" if how == "title-only" else ""),
                         o["id"], t["id"], o["title"], t["title"], o["author"], t["author"], o["narrator"], t["narrator"],
                         ",".join(diffs), how])
        for t in missing:
            rows.append([name, "MISSING_HERE", "", t["id"], "", t["title"], "", t["author"], "", t["narrator"], "", ""])
    return rows, counts


HEADER = ["server", "status", "server_id", "abs_id", "server_title", "abs_title", "server_author", "abs_author",
          "server_narrator", "abs_narrator", "differs", "matched_by"]


def duplicates(books):
    """Books of one server that normalise to the same title and author (two copies on one server)."""
    seen = {}
    for b in books:
        seen.setdefault((norm_title(b["title"]), norm_person(b["author"])), []).append(b)
    return [group for group in seen.values() if len(group) > 1]


SAFE = ("asin", "exact", "subtitle")


def change_kind(current, proposed):
    """A short label for why a title changes (for the plan and its counts)."""
    cur, new = current.strip(), proposed.strip()
    bare = re.sub(r"\s*\((?:un)?abridged\)", "", new, flags=re.I).strip()
    if re.sub(r"\W+", "", cur.lower()) == re.sub(r"\W+", "", new.lower()):
        return "punctuation or case"
    if re.sub(r"\W+", "", cur.lower()) == re.sub(r"\W+", "", bare.lower()):
        return "add (Unabridged)"
    cur_bare = re.sub(r"\s*\((?:un)?abridged\)", "", cur, flags=re.I).strip()
    if re.match(r"^(the|a|an)\s+", bare, re.I) and \
            re.sub(r"\W+", "", cur_bare.lower()) == re.sub(r"\W+", "", re.sub(r"^(the|a|an)\s+", "", bare, flags=re.I).lower()):
        return "add The/A/An"
    if LEAD_NUMBER.match(cur) and norm_title(cur) == norm_title(new):
        return "drop number prefix"
    if norm_title(new).startswith(norm_title(cur)):
        return "add subtitle or series"
    return "other"


def usable_title(title):
    t = (title or "").strip()
    return bool(t) and not re.match(r"^(https?:|www\.)", t, re.I) and len(t) <= 300


def plan_titles(truth, books):
    """The title changes that make [books] (one server) read as ABS does, and why other books are left alone.
    Only safe matches (same ASIN, exact, or subtitle: same first author and a close length); never title-only, fuzzy or
    ambiguous matches, never two server books for one ABS book (a duplicate), never an unusable ABS title."""
    pairs, _ = match(truth, books)
    uses = {}
    for o, t, how in pairs:
        if t is not None:
            uses[t["id"]] = uses.get(t["id"], 0) + 1
    changes, skipped = [], {}

    def skip(why):
        skipped[why] = skipped.get(why, 0) + 1

    for o, t, how in pairs:
        if t is None:
            skip("not matched" if how == "none" else "ambiguous")
        elif how not in SAFE:
            skip("matched only loosely (" + how + ")")
        elif how == "asin" and norm_person(o["author"]) != norm_person(t["author"]):
            skip("same ASIN but another author")
        elif uses[t["id"]] > 1:
            skip("one ABS book matches several here (duplicates)")
        elif not usable_title(t["title"]):
            skip("ABS title is not usable")
        elif o["title"].strip() == t["title"].strip():
            skip("already the same")
        else:
            changes.append({"id": o["id"], "current": o["title"], "proposed": t["title"].strip(),
                            "kind": change_kind(o["title"], t["title"]), "abs_id": t["id"], "matched_by": how})
    return changes, skipped


PLAN_HEADER = ["server", "id", "current_title", "proposed_title", "kind", "abs_id", "matched_by"]


def cmd_plan(args, env, out):
    truth, servers = read_all(args, env, out)
    total = 0
    with open(args.out, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(PLAN_HEADER)
        for name, books in servers.items():
            changes, skipped = plan_titles(truth, books)
            total += len(changes)
            kinds = {}
            for c in changes:
                kinds[c["kind"]] = kinds.get(c["kind"], 0) + 1
                w.writerow([name, c["id"], c["current"], c["proposed"], c["kind"], c["abs_id"], c["matched_by"]])
            out(f"{name}: {len(changes)} titles would change to match Audiobookshelf")
            for k, n in sorted(kinds.items(), key=lambda kv: -kv[1]):
                out(f"    {n:5d}  {k}")
            out(f"  {name}: left alone: " + ", ".join(f"{n} {why}" for why, n in sorted(skipped.items(), key=lambda kv: -kv[1])))
    out(f"Plan written to {args.out} ({total} changes; it holds real titles: do not commit it). Nothing on any server was changed.")
    return 0


def read_all(args, env, out, only=None):
    """ABS (the truth) and each server that is set up (just [only] when given): (truth, {name: books})."""
    truth = read_abs(env.get("ABS_URL", ""), env.get("ABS_TOKEN", "")) if env.get("ABS_URL") and env.get("ABS_TOKEN") else None
    if truth is None:
        raise SyncError("ABS_URL and ABS_TOKEN must be set (environment variables)")
    out(f"Audiobookshelf: {len(truth)} books")
    servers = {}
    if env.get("PLEX_URL") and env.get("PLEX_TOKEN") and only in (None, "plex"):
        if args.plex_section is None:
            raise SyncError("Plex is set up: add --plex-section KEY (the music section with the audiobooks)")
        servers["plex"] = read_plex(env["PLEX_URL"], env["PLEX_TOKEN"], args.plex_section)
        out(f"Plex: {len(servers['plex'])} books")
    if env.get("JELLYFIN_URL") and env.get("JELLYFIN_TOKEN") and only in (None, "jellyfin"):
        servers["jellyfin"] = read_jellyfin(env["JELLYFIN_URL"], env["JELLYFIN_TOKEN"])
        out(f"Jellyfin: {len(servers['jellyfin'])} books")
    if not servers:
        raise SyncError("Nothing to compare: set PLEX_URL/PLEX_TOKEN and/or JELLYFIN_URL/JELLYFIN_TOKEN")
    return truth, servers


def cmd_discover(args, env, out):
    truth, servers = read_all(args, env, out)
    rows, counts = build_report(truth, servers)
    with open(args.out, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(HEADER)
        w.writerows(rows)
    for name, c in counts.items():
        out(f"{name}: {c['same']} the same, {c['differ']} differ, {c['unmatched']} not in ABS, {c['ambiguous']} ambiguous, "
            f"{c['missing-here']} ABS books missing here ({c['title-only']} matched by title only)")
        for g in duplicates(servers[name])[:5]:
            out(f"  {name}: {len(g)} copies of one book on this server (ids " + ", ".join(b["id"] for b in g) + ")")
    for name in servers:
        d = len(duplicates(servers[name]))
        if d:
            out(f"{name}: {d} books are on the server more than once")
    out(f"Report written to {args.out} (it holds real titles: do not commit it). Nothing on any server was changed.")
    return 0


def build_parser():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="command", required=True)
    d = sub.add_parser("discover", help="read the servers and write the report (changes nothing)")
    d.add_argument("--plex-section", type=int, default=None)
    d.add_argument("--out", default="metadata-sync-report.csv")
    pl = sub.add_parser("plan", help="list the title changes that would make Plex and Jellyfin match ABS (changes nothing)")
    pl.add_argument("--plex-section", type=int, default=None)
    pl.add_argument("--out", default="metadata-sync-plan.csv")
    ap = sub.add_parser("apply", help="change the planned titles on ONE server (a dry run unless --apply)")
    ap.add_argument("--server", choices=["plex", "jellyfin"], required=True)
    ap.add_argument("--plex-section", type=int, default=None)
    ap.add_argument("--kinds", default=None, help='comma list of change kinds (default: all but "other")')
    ap.add_argument("--limit", type=int, default=0, help="change only the first N (try 3 first)")
    ap.add_argument("--apply", action="store_true", help="really change the server")
    ap.add_argument("--yes", action="store_true", help="skip the typed APPLY n confirmation")
    ap.add_argument("--backup", default=None)
    ap.add_argument("--delay", type=float, default=0.3)
    so = sub.add_parser("sources", help="match the books of the three servers by FOLDER and list those not on all of them (read only)")
    so.add_argument("--plex-section", type=int, default=None)
    so.add_argument("--out", default="metadata-sync-sources.csv")
    st = sub.add_parser("series-test", help="write a series name and number to ONE Jellyfin book to see if it is kept")
    st.add_argument("--plex-section", type=int, default=None)
    st.add_argument("--apply", action="store_true")
    st.add_argument("--check", default=None, help="a backup file written by this command: show what Jellyfin holds now")
    st.add_argument("--restore", default=None, help="a backup file: put the old values back")
    st.add_argument("--backup", default=None)
    rs = sub.add_parser("restore", help="put back the titles of a backup written by apply (a dry run unless --apply)")
    rs.add_argument("--backup", required=True)
    rs.add_argument("--plex-section", type=int, default=None)
    rs.add_argument("--apply", action="store_true")
    rs.add_argument("--yes", action="store_true")
    rs.add_argument("--delay", type=float, default=0.3)
    return p


def main(argv=None, env=None, out=print, confirm=input):
    args = build_parser().parse_args(argv)
    environ = os.environ if env is None else env
    errors = [SyncError]
    try:
        if args.command in ("apply", "restore"):
            import metadata_apply as ma  # it imports this file again under its own name: catch its error types too
            errors += [ma.ms.SyncError, ma.WriteError]
            return (ma.cmd_apply if args.command == "apply" else ma.cmd_restore)(args, environ, out, confirm)
        if args.command in ("sources", "series-test"):
            import metadata_sources as mso
            errors += [mso.ms.SyncError, mso.ma.WriteError]
            if args.command == "sources":
                return mso.cmd_sources(args, environ, out)
            return mso.cmd_series_test(args, environ, out, confirm)
        return (cmd_plan if args.command == "plan" else cmd_discover)(args, environ, out)
    except tuple(errors) as e:
        out(f"Error: {e}")
        return 1


if __name__ == "__main__":
    sys.exit(main())
