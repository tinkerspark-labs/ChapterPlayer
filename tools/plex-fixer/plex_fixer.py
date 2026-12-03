#!/usr/bin/env python3
"""Fixes the data and the art of audiobooks in a Plex music library (an audiobook is an album there).

What it can fix, and nothing else:
  * titles: an album whose title is empty gets its `titleSort` as the title (the title field is locked so a rescan does
    not blank it again). It never changes an album that already has a title.
  * art: asks Plex to refresh albums that have no cover (Plex re-reads the cover from the files and the folder), and
    can upload covers you supply, one image per album named after its rating key.

Every command that changes something is a DRY RUN until you add --apply. Before the first change a backup of what will
be changed is written, each change is read back from the server to check it took effect, and the run stops at the first
problem. `restore` puts the titles back. The token is read from the environment, never from the command line, and is
never printed or saved.

    export PLEX_URL=http://192.168.1.10:32400      # your server (PowerShell: $env:PLEX_URL = "...")
    export PLEX_TOKEN=...                          # your X-Plex-Token
    python3 tools/plex-fixer/plex_fixer.py sections
    python3 tools/plex-fixer/plex_fixer.py report --section 4
    python3 tools/plex-fixer/plex_fixer.py fix-titles --section 4                      # shows the plan only
    python3 tools/plex-fixer/plex_fixer.py fix-titles --section 4 --apply --limit 3    # try three first
"""

import argparse
import csv
import datetime
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter

PAGE = 200
CLIENT_ID = "chapterplayer-plex-fixer"
IMAGE_TYPES = {".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png"}


class PlexError(Exception):
    """A failed call; the message never contains the token."""


def key_of(value):
    """A section key or rating key: digits only, so it can never change the path it is put in."""
    text = str(value)
    if not text.isdigit():
        raise PlexError(f"{text!r} is not a numeric key")
    return text


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """A redirect would send the token (a header) to wherever it points, so none is followed."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class Plex:
    def __init__(self, base, token, timeout=30):
        if not base or not token:
            raise PlexError("PLEX_URL and PLEX_TOKEN must be set (environment variables)")
        self.base = base.rstrip("/")
        self._token = token
        self.timeout = timeout
        self._opener = urllib.request.build_opener(_NoRedirect)

    def _request(self, method, path, params=None, body=None, headers=None):
        url = self.base + path
        if params:
            url += "?" + urllib.parse.urlencode(params, quote_via=urllib.parse.quote)
        request = urllib.request.Request(url, data=body, method=method)
        request.add_header("X-Plex-Token", self._token)
        request.add_header("X-Plex-Client-Identifier", CLIENT_ID)
        request.add_header("Accept", "application/json")
        for key, value in (headers or {}).items():
            request.add_header(key, value)
        try:
            with self._opener.open(request, timeout=self.timeout) as response:
                return response.read()
        except urllib.error.HTTPError as e:
            note = " (redirects are not followed, so the token cannot leave the server)" if 300 <= e.code < 400 else ""
            raise PlexError(f"{method} {path} answered HTTP {e.code}{note}") from None
        except (urllib.error.URLError, TimeoutError, OSError) as e:
            raise PlexError(f"{method} {path} failed: {getattr(e, 'reason', e)}") from None

    def get_json(self, path, params=None, headers=None):
        raw = self._request("GET", path, params, headers=headers)
        try:
            return json.loads(raw)
        except ValueError:
            raise PlexError(f"GET {path} did not answer JSON") from None

    def sections(self):
        data = self.get_json("/library/sections")
        return [s for s in data.get("MediaContainer", {}).get("Directory", []) if s.get("type") == "artist"]

    def albums(self, section):
        """Every album (type 9) of a music section, paged (the paging goes in the query and the headers: Plex reads either)."""
        out, seen, start = [], set(), 0
        while True:
            data = self.get_json(
                f"/library/sections/{key_of(section)}/all",
                {"type": 9, "X-Plex-Container-Start": start, "X-Plex-Container-Size": PAGE},
                {"X-Plex-Container-Start": str(start), "X-Plex-Container-Size": str(PAGE)},
            )
            container = data.get("MediaContainer", {})
            items = container.get("Metadata", [])
            out += [a for a in items if a.get("ratingKey") not in seen]  # a server that ignores paging repeats pages
            seen.update(a.get("ratingKey") for a in items)
            start += len(items)
            if not items or start >= container.get("totalSize", container.get("size", len(items))):
                return out

    def album(self, rating_key):
        data = self.get_json(f"/library/metadata/{key_of(rating_key)}")
        items = data.get("MediaContainer", {}).get("Metadata", [])
        return items[0] if items else None

    def set_title(self, section, rating_key, title, lock=True):
        self._request("PUT", f"/library/sections/{key_of(section)}/all",
                      {"type": 9, "id": key_of(rating_key), "title.value": title, "title.locked": 1 if lock else 0})

    def refresh(self, rating_key, force=False):
        self._request("PUT", f"/library/metadata/{key_of(rating_key)}/refresh", {"force": 1} if force else None)

    def upload_poster(self, rating_key, data, content_type):
        self._request("POST", f"/library/metadata/{key_of(rating_key)}/posters", body=data, headers={"Content-Type": content_type})


# --- what is wrong with an album --------------------------------------------------------------------------------

def blank_title(album):
    return not (album.get("title") or "").strip()


def sort_title(album):
    return (album.get("titleSort") or "").strip()


def title_locked(album):
    return any(f.get("name") == "title" and f.get("locked") for f in album.get("Field", []))


def plan_titles(albums):
    """(ratingKey, new title) for every album with an empty title and a usable titleSort. Never a titled album."""
    return [(a["ratingKey"], sort_title(a)) for a in albums if blank_title(a) and sort_title(a)]


# A zero-padded number at the front of a title ("01 The Eye of the World", "00 - New Spring", "01_New Spring"): a series order typed
# into the file or folder name. Two ASCII digits starting with 0, then a separator or a space, then not another digit ("01.5 x" is
# left alone). Real titles that start with a number ("10 Things I Hate About Christmas", "1984", "007 Skyfall") do not fit.
PREFIX_RE = re.compile(r"^0[0-9](?:\s*[-._:]\s*|\s+)(?![0-9])(?=\S)")


def prefix_free(title):
    """The title without a zero-padded number prefix, or None when it has none (or nothing would be left)."""
    m = PREFIX_RE.match(title or "")
    rest = (title[m.end():].strip() if m else "")
    return rest or None


def plan_prefixes(albums, include_single=False, allow_clash=False):
    """([(ratingKey, new title)], skipped) for albums whose title starts with a zero-padded number.

    A number prefix only counts as a series order when the same artist has at least two numbered albums (a lone "04 Seasons"
    could be a real title): [include_single] lifts that. A rename that would give an album the title another album of that
    artist already has, or that another renamed album gets, is skipped: [allow_clash] lifts that. skipped = {"single": [...],
    "clash": [...]} of ratingKeys."""
    candidates = []
    for a in albums:
        new = prefix_free(a.get("title") or "")
        if new:
            candidates.append((a["ratingKey"], artist(a), new))
    per_artist = Counter(who for _, who, _ in candidates)
    skipped = {"single": [], "clash": []}
    kept = []
    for key, who, new in candidates:
        if per_artist[who] < 2 and not include_single:
            skipped["single"].append(key)
        else:
            kept.append((key, who, new))
    existing = Counter((artist(a), (a.get("title") or "").strip().lower()) for a in albums)
    planned = Counter((who, new.lower()) for _, who, new in kept)
    plan = []
    for key, who, new in kept:
        if (existing[(who, new.lower())] or planned[(who, new.lower())] > 1) and not allow_clash:
            skipped["clash"].append(key)
        else:
            plan.append((key, new))
    return plan, skipped


def looks_like_a_sort_key(title):
    """A titleSort that is probably not the title as written: all lower case, or an article moved to the end ("Hobbit, The")."""
    letters = [c for c in title if c.isalpha()]
    lowered = bool(letters) and all(c.islower() for c in letters)
    return lowered or title.lower().endswith((", the", ", a", ", an"))


def lacks_art(album):
    return not (album.get("thumb") or "").strip()


def artist(album):
    return album.get("parentTitle") or "(no artist)"


# --- commands ---------------------------------------------------------------------------------------------------

def cmd_sections(plex, args, out, confirm):
    sections = plex.sections()
    if not sections:
        out("No music sections found. Audiobooks live in a Plex music library.")
        return 1
    for s in sections:
        out(f"  section {s.get('key')}: {s.get('title')}")
    return 0


def cmd_report(plex, args, out, confirm):
    albums = plex.albums(args.section)
    blank = [a for a in albums if blank_title(a)]
    fixable = plan_titles(albums)
    no_art = [a for a in albums if lacks_art(a)]
    out(f"{len(albums)} albums in section {args.section}")
    out(f"  empty title: {len(blank)} ({len(fixable)} can be fixed from titleSort, {len(blank) - len(fixable)} cannot)")
    out(f"  no cover:    {len(no_art)}")
    for a in blank[:10]:
        out(f"    blank title, titleSort={sort_title(a)!r}, by {artist(a)} (key {a['ratingKey']})")
    if len(blank) > 10:
        out(f"    ... and {len(blank) - 10} more")
    if args.csv:
        with open(args.csv, "w", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            w.writerow(["ratingKey", "artist", "title", "titleSort", "hasCover", "addedAt"])
            for a in albums:
                w.writerow([a["ratingKey"], artist(a), a.get("title", ""), a.get("titleSort", ""), not lacks_art(a), a.get("addedAt", "")])
        out(f"Wrote {args.csv} (your own data: keep it out of any repository).")
    return 0


def _confirmed(args, n, what, out, confirm):
    """True when the person has agreed to change n items: --yes, or typing 'APPLY n'."""
    if args.yes:
        return True
    answer = confirm(f"Type APPLY {n} to {what} (anything else cancels): ")
    if answer.strip() != f"APPLY {n}":
        out("Cancelled; nothing was changed.")
        return False
    return True


def _limited(items, args):
    return items[:args.limit] if args.limit else items


def write_backup(path, args, items):
    """The values that are about to change, written before the first change. Holds titles, never the token."""
    body = {"created": datetime.datetime.now(datetime.timezone.utc).isoformat(), "section": str(args.section), "items": items}
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(body, f, indent=1, ensure_ascii=False)
    os.replace(tmp, path)


def _apply_titles(plex, args, plan, still_current, out):
    """Changes the titles in plan [(ratingKey, new title)]: re-read first, backup, write, read back; stops at the first problem."""
    # Read each album again just before changing it: it must still be as listed, and the detail says whether its title was locked.
    current = {}
    for key, _ in plan:
        now = plex.album(key)
        if not now or not still_current(now, key):
            out(f"STOPPED before changing anything: album {key} changed since the list was read. Run again.")
            return 1
        current[key] = now
    backup = args.backup or f"plex-fixer-backup-{datetime.datetime.now().strftime('%Y%m%d-%H%M%S')}.json"
    write_backup(backup, args, [
        {"ratingKey": key, "oldTitle": current[key].get("title", ""), "newTitle": new, "oldTitleLocked": title_locked(current[key])}
        for key, new in plan
    ])
    out(f"Backup written to {backup}")
    done = 0
    for key, new in plan:
        try:
            plex.set_title(args.section, key, new)
            after = plex.album(key)
        except PlexError as e:
            out(f"STOPPED after {done} changes: {e}")
            return 1
        if not after or (after.get("title") or "").strip() != new:
            out(f"STOPPED after {done} changes: Plex did not keep the new title for {key}. The server may not accept this edit; "
                f"nothing else was touched. `restore --backup {backup}` puts the changed ones back.")
            return 1
        if "Field" in after and not title_locked(after):
            out(f"STOPPED after {done + 1} changes: the title of {key} changed but Plex did not lock it, so a rescan may blank it again. "
                f"`restore --backup {backup}` puts the changed ones back.")
            return 1
        done += 1
        time.sleep(args.delay)
    out(f"Done: {done} titles set and checked. Run `report` again, then rescan in the app (Sync now).")
    return 0


def cmd_fix_titles(plex, args, out, confirm):
    albums = plex.albums(args.section)
    by_key = {a["ratingKey"]: a for a in albums}
    full_plan = plan_titles(albums)
    skipped = sum(1 for a in albums if blank_title(a)) - len(full_plan)
    suspicious = [k for k, new in full_plan if looks_like_a_sort_key(new)]
    if args.only_clean:
        full_plan = [(k, new) for k, new in full_plan if k not in set(suspicious)]
    plan = _limited(full_plan, args)
    out(f"{len(plan)} album titles would be set from titleSort" + (f" ({skipped} blank ones have no titleSort and are left alone)" if skipped else ""))
    for key, new in plan[:15]:
        out(f"    {key}: '' -> {new!r}  (by {artist(by_key[key])})")
    if len(plan) > 15:
        out(f"    ... and {len(plan) - 15} more")
    if suspicious:
        out(f"  Careful: {len(suspicious)} of the sort titles look like a sort key, not a title (all lower case, or 'Name, The'), e.g. "
            + ", ".join(repr(by_key[k]["titleSort"]) for k in suspicious[:3])
            + (". They are SKIPPED (--only-clean)." if args.only_clean else ". Use --only-clean to skip them."))
    if not plan:
        return 0
    if not args.apply:
        out("Dry run: nothing was changed. Add --apply to do it (try --limit 3 first).")
        return 0
    if not _confirmed(args, len(plan), "change these titles", out, confirm):
        return 1

    return _apply_titles(plex, args, plan, lambda album, key: blank_title(album), out)


def cmd_strip_prefix(plex, args, out, confirm):
    albums = plex.albums(args.section)
    by_key = {a["ratingKey"]: a for a in albums}
    full_plan, skipped = plan_prefixes(albums, args.include_single, args.allow_clash)
    plan = _limited(full_plan, args)
    out(f"{len(plan)} album titles would lose a zero-padded number prefix")
    if skipped["single"]:
        out(f"  {len(skipped['single'])} numbered titles are left alone because their artist has no other numbered album (a real title "
            "like '04 Seasons' looks the same); --include-single includes them: "
            + ", ".join(repr(by_key[k]["title"]) for k in skipped["single"][:3]))
    if skipped["clash"]:
        out(f"  {len(skipped['clash'])} are left alone because the new title would match another album of that artist; --allow-clash includes them: "
            + ", ".join(repr(by_key[k]["title"]) for k in skipped["clash"][:3]))
    other = [a for a in albums if re.match(r"^\W*[0-9]", a.get("title") or "")]
    left = len(other) - len(full_plan) - len(skipped["single"]) - len(skipped["clash"])
    if left > 0:
        out(f"  {left} other titles that start with a number are left alone, e.g. "
            + ", ".join(repr(a["title"]) for a in [x for x in other if prefix_free(x.get("title") or "") is None][:3]))
    for key, new in plan[:20]:
        out(f"    {key}: {by_key[key]['title']!r} -> {new!r}")
    if len(plan) > 20:
        out(f"    ... and {len(plan) - 20} more")
    if not plan:
        return 0
    if not args.apply:
        out("Dry run: nothing was changed. Add --apply to do it (try --limit 3 first).")
        return 0
    if not _confirmed(args, len(plan), "rename these albums", out, confirm):
        return 1
    return _apply_titles(plex, args, plan, lambda album, key: (album.get("title") or "").strip() == by_key[key]["title"].strip(), out)


def cmd_restore(plex, args, out, confirm):
    with open(args.backup, encoding="utf-8") as f:
        backup = json.load(f)
    section = key_of(backup["section"])
    todo = []
    for item in backup["items"]:
        key_of(item["ratingKey"])
        current = plex.album(item["ratingKey"])
        # Only undo what this tool did: a title edited by hand since then stays.
        if current and (current.get("title") or "").strip() == item["newTitle"]:
            todo.append(item)
    out(f"{len(todo)} of {len(backup['items'])} titles can be restored (the rest changed since).")
    if not todo:
        return 0
    if not args.apply:
        out("Dry run: nothing was changed. Add --apply to restore.")
        return 0
    if not _confirmed(args, len(todo), "restore these titles", out, confirm):
        return 1
    done = 0
    for item in todo:
        try:
            plex.set_title(section, item["ratingKey"], item["oldTitle"], lock=item.get("oldTitleLocked", False))
            after = plex.album(item["ratingKey"])
        except PlexError as e:
            out(f"STOPPED after {done} restores: {e}")
            return 1
        if not after or (after.get("title") or "").strip() != item["oldTitle"].strip():
            out(f"STOPPED after {done} restores: Plex did not take the old title back for {item['ratingKey']} "
                "(Plex may ignore an empty title; set it by hand in Plex if so).")
            return 1
        done += 1
        time.sleep(args.delay)
    out(f"Restored {done} titles.")
    return 0


def cmd_refresh_art(plex, args, out, confirm):
    albums = plex.albums(args.section)
    todo = _limited([a for a in albums if lacks_art(a)], args)
    out(f"{len(todo)} albums have no cover; Plex would be asked to refresh each one (it re-reads covers from the files and folders).")
    if not todo:
        return 0
    if not args.apply:
        out("Dry run: nothing was changed. Add --apply (try --limit 3 first).")
        return 0
    if not _confirmed(args, len(todo), "ask Plex to refresh these albums", out, confirm):
        return 1
    for i, a in enumerate(todo, 1):
        try:
            plex.refresh(a["ratingKey"], force=args.force)
        except PlexError as e:
            out(f"STOPPED after {i - 1} refreshes: {e}")
            return 1
        time.sleep(args.delay)
    out(f"Asked Plex to refresh {len(todo)} albums. It works in the background: run `report` in a few minutes to see how many still have no cover. "
             "If the files hold no cover, supply images with `set-posters`.")
    return 0


def poster_files(directory):
    """{ratingKey: path} for files named <ratingKey>.jpg, .jpeg or .png in the directory."""
    found = {}
    for name in sorted(os.listdir(directory)):
        stem, ext = os.path.splitext(name)
        if ext.lower() in IMAGE_TYPES and stem.isdigit():
            found[stem] = os.path.join(directory, name)
    return found


def cmd_set_posters(plex, args, out, confirm):
    files = poster_files(args.poster_dir)
    albums = {a["ratingKey"]: a for a in plex.albums(args.section)}
    todo = [(key, path) for key, path in files.items() if key in albums and (args.replace or lacks_art(albums[key]))]
    todo = _limited(todo, args)
    unknown = [key for key in files if key not in albums]
    out(f"{len(todo)} covers would be uploaded ({len(unknown)} files name no album in this section"
             + ("" if args.replace else "; albums that already have a cover are skipped, use --replace to overwrite") + ")")
    if not todo:
        return 0
    if not args.apply:
        out("Dry run: nothing was changed. Add --apply (try --limit 3 first).")
        return 0
    if not _confirmed(args, len(todo), "upload these covers", out, confirm):
        return 1
    done = 0
    for key, path in todo:
        with open(path, "rb") as f:
            data = f.read()
        before = (albums[key].get("thumb") or "").strip()
        try:
            plex.upload_poster(key, data, IMAGE_TYPES[os.path.splitext(path)[1].lower()])
            after = plex.album(key)
        except PlexError as e:
            out(f"STOPPED after {done} covers: {e}")
            return 1
        now = ((after or {}).get("thumb") or "").strip()
        if not now or now == before:
            out(f"STOPPED after {done} covers: Plex shows no new cover for {key} after the upload.")
            return 1
        done += 1
        time.sleep(args.delay)
    out(f"Done: {done} covers uploaded and checked.")
    return 0


# --- command line -----------------------------------------------------------------------------------------------

def key_of_arg(value):
    if not value.isdigit():
        raise argparse.ArgumentTypeError("the section key is a number (see `sections`)")
    return value


def build_parser():
    p = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = p.add_subparsers(dest="command", required=True)

    def common(sp, writes):
        sp.add_argument("--section", required=True, type=key_of_arg, help="the music section's key (see `sections`)")
        if writes:
            sp.add_argument("--apply", action="store_true", help="really change things (the default is a dry run)")
            sp.add_argument("--yes", action="store_true", help="do not ask for the typed confirmation")
            sp.add_argument("--limit", type=int, default=0, help="only the first N changes (try 3 first)")
            sp.add_argument("--delay", type=float, default=0.2, help="seconds between changes")

    sub.add_parser("sections", help="list the music sections")
    r = sub.add_parser("report", help="count what is wrong, change nothing")
    common(r, False)
    r.add_argument("--csv", help="also write every album to this CSV file")
    f = sub.add_parser("fix-titles", help="set an empty title from titleSort")
    common(f, True)
    f.add_argument("--backup", help="where to write the backup (default: plex-fixer-backup-<time>.json here)")
    f.add_argument("--only-clean", action="store_true", help="skip sort titles that look like a sort key (all lower case, 'Name, The')")
    sx = sub.add_parser("strip-prefix", help="remove a zero-padded number from the front of titles (01 The Eye of the World)")
    common(sx, True)
    sx.add_argument("--backup", help="where to write the backup (default: plex-fixer-backup-<time>.json here)")
    sx.add_argument("--include-single", action="store_true", help="also strip when the artist has only one numbered album")
    sx.add_argument("--allow-clash", action="store_true", help="also rename when the new title matches another album of that artist")
    rs = sub.add_parser("restore", help="put titles back from a backup")
    rs.add_argument("--backup", required=True)
    for flag, kw in (("--apply", dict(action="store_true")), ("--yes", dict(action="store_true"))):
        rs.add_argument(flag, **kw)
    rs.add_argument("--delay", type=float, default=0.2)
    a = sub.add_parser("refresh-art", help="ask Plex to refresh albums that have no cover")
    common(a, True)
    a.add_argument("--force", action="store_true", help="a forced refresh (re-reads everything)")
    sp = sub.add_parser("set-posters", help="upload covers named <ratingKey>.jpg from a folder")
    common(sp, True)
    sp.add_argument("--poster-dir", required=True)
    sp.add_argument("--replace", action="store_true", help="also replace covers that exist")
    return p


COMMANDS = {
    "sections": cmd_sections, "report": cmd_report, "fix-titles": cmd_fix_titles, "strip-prefix": cmd_strip_prefix,
    "restore": cmd_restore,
    "refresh-art": cmd_refresh_art, "set-posters": cmd_set_posters,
}


def main(argv=None, env=None, out=print, confirm=input):
    args = build_parser().parse_args(argv)
    env = os.environ if env is None else env
    try:
        plex = Plex(env.get("PLEX_URL", ""), env.get("PLEX_TOKEN", ""))
        return COMMANDS[args.command](plex, args, out, confirm)
    except PlexError as e:
        out(f"Error: {e}")
        return 2


if __name__ == "__main__":
    sys.exit(main())
