"""Matches the books of Audiobookshelf, Plex and Jellyfin by the FOLDER they sit in (read only), and a one-book experiment that
writes a series name and number to Jellyfin.

When all three servers read the same folders of one NAS, every book should be on all three. Matching by folder is exact where
matching by title is a guess, so this lists every book that is missing from a server or that a server has more than once.
"""
import csv
import datetime
import json
import posixpath
import re

import metadata_apply as ma
import metadata_sync as ms

AUDIO = re.compile(r"\.(m4b|m4a|mp3|flac|ogg|opus|aac|wma|wav)$", re.I)
NAMES = ("abs", "plex", "jellyfin")


# --- folders ------------------------------------------------------------------------------------------------------------

def _parts(path):
    return [p for p in (path or "").replace("\\", "/").split("/") if p]


def _key(parts, depth=2):
    """The last [depth] names, accents folded and only letters and digits: the same on every server whatever the mount."""
    text = "/".join(re.sub(r"[^a-z0-9]+", "", ms.fold(p).lower()) for p in parts[-depth:])
    return text if text.strip("/") else ""


def keys_of_path(path):
    """The keys of a book at [path]: a file gives its name without the extension, a folder gives the folder."""
    parts = _parts(path)
    if not parts:
        return set()
    if AUDIO.search(parts[-1]):
        parts = parts[:-1] + [AUDIO.sub("", parts[-1])]
    k = _key(parts)
    return {k} if k else set()


def keys_of_files(files):
    """A book given as the files it is made of (Plex): one file is keyed by its name (many books can share a folder), several
    files by the folder they share (a disc or part folder below it is dropped)."""
    files = [f for f in files if f]
    if not files:
        return set()
    if len(files) == 1:
        return keys_of_path(files[0])
    dirs = [_parts(posixpath.dirname(f.replace("\\", "/"))) for f in files]
    common = []
    for names in zip(*dirs):
        if len(set(names)) != 1:
            break
        common.append(names[0])
    if common and re.match(r"(?i)^(cd|disc|disk|part)\s*\d+$", common[-1]):
        common = common[:-1]
    k = _key(common)
    return {k} if k else set()


def plex_album_files(base, token, section):
    """album rating key -> the files of its tracks, from the tracks of the section (one paged list, not a call per album)."""
    headers = {"X-Plex-Token": token, "Accept": "application/json", "X-Plex-Client-Identifier": "metadata-sync"}
    files, start = {}, 0
    while True:
        h = dict(headers, **{"X-Plex-Container-Start": str(start), "X-Plex-Container-Size": str(ms.PAGE)})
        data = ms._get_json(base, f"/library/sections/{int(section)}/all", h, {"type": 10})
        container = data.get("MediaContainer", {})
        items = container.get("Metadata", [])
        for t in items:
            for media in t.get("Media", []):
                for part in media.get("Part", []):
                    files.setdefault(str(t.get("parentRatingKey", "")), []).append(part.get("file", ""))
        start += len(items)
        if not items or start >= container.get("totalSize", container.get("size", len(items))):
            return files


# --- grouping -----------------------------------------------------------------------------------------------------------

def group_by_folder(entries):
    """[entries]: (server name, book dict, set of keys). Returns (groups, entries with no usable folder), where a group is
    {name: [books]}; two entries share a group when they share a key (union-find over the keys)."""
    parent = list(range(len(entries)))

    def find(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    first = {}
    nokey = []
    for i, (name, book, keys) in enumerate(entries):
        if not keys:
            nokey.append((name, book))
            continue
        for k in keys:
            if k in first:
                parent[find(i)] = find(first[k])
            else:
                first[k] = i
    groups = {}
    for i, (name, book, keys) in enumerate(entries):
        if not keys:
            continue
        groups.setdefault(find(i), {n: [] for n in NAMES})[name].append(book)
    return list(groups.values()), nokey


def classify(group, present):
    """'complete', or what is wrong: 'missing from plex', 'jellyfin has it twice', ..."""
    problems = [f"missing from {n}" for n in present if not group[n]]
    problems += [f"{n} has it {len(group[n])} times" for n in present if len(group[n]) > 1]
    return "; ".join(problems) if problems else "complete"


SOURCE_HEADER = ["status", "abs_titles", "plex_titles", "jellyfin_titles", "abs_ids", "plex_ids", "jellyfin_ids"]


def cmd_sources(args, env, out):
    truth, servers = ms.read_all(args, env, out)
    entries = [("abs", b, keys_of_path(b.get("path", ""))) for b in truth]
    if "plex" in servers:
        files = plex_album_files(env["PLEX_URL"], env["PLEX_TOKEN"], args.plex_section)
        entries += [("plex", b, keys_of_files(files.get(b["id"], []))) for b in servers["plex"]]
    if "jellyfin" in servers:
        entries += [("jellyfin", b, keys_of_path(b.get("path", ""))) for b in servers["jellyfin"]]
    present = ["abs"] + [n for n in ("plex", "jellyfin") if n in servers]
    groups, nokey = group_by_folder(entries)
    counts = {}
    rows = []
    for g in groups:
        status = classify(g, present)
        counts[status] = counts.get(status, 0) + 1
        if status != "complete":
            rows.append([status] + [" | ".join(b["title"] for b in g[n]) for n in NAMES]
                        + [" | ".join(b["id"] for b in g[n]) for n in NAMES])
    for name, book in nokey:
        counts[f"{name}: no folder path"] = counts.get(f"{name}: no folder path", 0) + 1
        rows.append([f"{name}: no folder path"] + [book["title"] if n == name else "" for n in NAMES]
                    + [book["id"] if n == name else "" for n in NAMES])
    rows.sort(key=lambda r: r[0])
    with open(args.out, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(SOURCE_HEADER)
        w.writerows(rows)
    out(f"{len(groups)} folders in all, on {' / '.join(present)}:")
    for status, n in sorted(counts.items(), key=lambda kv: -kv[1]):
        out(f"  {n:5d}  {status}")
    out(f"List written to {args.out} (real titles: do not commit it). Nothing on any server was changed.")
    return 0


# --- the series experiment ----------------------------------------------------------------------------------------------

SERIES_RE = re.compile(r"^(.*?)\s*#\s*([0-9]+(?:\.[0-9]+)?)\s*$")


def parse_series(text):
    """ABS writes a series as "Name #2": (name, "2"); a name alone gives (name, None); nothing gives (None, None)."""
    text = (text or "").strip()
    if not text:
        return None, None
    m = SERIES_RE.match(text)
    return (m.group(1).strip() or None, m.group(2)) if m else (text, None)


def pick_test_book(truth, jelly_books):
    """The first ABS book with a series that is safely matched to a Jellyfin book with no series yet: (abs, jellyfin) or None."""
    pairs, _ = ms.match(truth, jelly_books)
    for o, t, how in pairs:
        if t is not None and how in ms.SAFE and parse_series(t["series"])[0] and not o["series"]:
            return t, o
    return None


def _fields(item):
    return {"SeriesName": item.get("SeriesName"), "IndexNumber": item.get("IndexNumber")}


def cmd_series_test(args, env, out, confirm=input, writer=None, books=None):
    writer = writer or ma.writer_for("jellyfin", env, None)
    if args.check:
        saved = _load(args.check)
        item = writer.get(saved["id"])
        out(f"Now: Name='{item.get('Name')}' SeriesName={item.get('SeriesName')!r} IndexNumber={item.get('IndexNumber')!r}")
        out(f"Was: SeriesName={saved['before']['SeriesName']!r} IndexNumber={saved['before']['IndexNumber']!r}; "
            f"written: SeriesName={saved['written']['SeriesName']!r} IndexNumber={saved['written']['IndexNumber']!r}")
        kept = (item.get("SeriesName") == saved["written"]["SeriesName"]
                and item.get("IndexNumber") == saved["written"]["IndexNumber"])
        out("The values were KEPT." if kept else "The values are NOT there any more (or were never kept).")
        return 0
    if args.restore:
        saved = _load(args.restore)
        out(f"Would put back SeriesName={saved['before']['SeriesName']!r} IndexNumber={saved['before']['IndexNumber']!r}.")
        if not args.apply:
            out("Dry run: nothing was changed. Add --apply to restore.")
            return 0
        writer.set_fields(saved["id"], saved["before"])
        out("Restored." if _fields(writer.get(saved["id"])) == saved["before"] else "STOPPED: the old values did not come back.")
        return 0
    if books is None:
        truth, servers = ms.read_all(args, env, out, only="jellyfin")
        books = (truth, servers["jellyfin"])
    pick = pick_test_book(*books)
    if pick is None:
        out("No book to test: none has an ABS series and a safe Jellyfin match without a series.")
        return 1
    t, o = pick
    name, number = parse_series(t["series"])
    index = int(float(number)) if number is not None and float(number) == int(float(number)) else None
    written = {"SeriesName": name, "IndexNumber": index}
    out(f"Test book: {o['title']}")
    out(f"Would write SeriesName={name!r} IndexNumber={index!r} (ABS says '{t['series']}').")
    if not args.apply:
        out("Dry run: nothing was changed. Add --apply to write it to this one book.")
        return 0
    item = writer.get(o["id"])
    before = _fields(item)
    path = args.backup or f"metadata-sync-series-test-{datetime.datetime.now().strftime('%Y%m%d-%H%M%S')}.json"
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"id": o["id"], "before": before, "written": written}, f, indent=1, ensure_ascii=False)
    out(f"Backup written to {path}")
    writer.set_fields(o["id"], written)
    after = _fields(writer.get(o["id"]))
    out(f"Read back: SeriesName={after['SeriesName']!r} IndexNumber={after['IndexNumber']!r}")
    out("Jellyfin KEPT both values for now." if after == written else "Jellyfin did NOT keep them: it ignores these fields on this type.")
    out(f"Next: look at the book in Jellyfin; then run a library scan (Dashboard, Libraries, Scan) and run `series-test --check {path}`.")
    return 0


def _load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)
