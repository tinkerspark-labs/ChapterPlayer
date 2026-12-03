"""Applies the title plan of metadata_sync to Plex or Jellyfin, and restores it.

Every command here is a DRY RUN until you add --apply. Before the first change the values about to change are written to a
backup file; just before each change the item is read again (it must still hold the title the plan listed); each change is read
back and the title field must be locked (so a library scan does not undo it); the run stops at the first problem.
`restore` puts the old titles back. The token is read from the environment and never printed or saved.
"""
import datetime
import json
import os
import time
import urllib.error
import urllib.parse
import urllib.request

import metadata_sync as ms

DEFAULT_KINDS = ("add (Unabridged)", "add The/A/An", "add subtitle or series", "drop number prefix", "punctuation or case")


class WriteError(Exception):
    pass


def _send(base, method, path, headers, params=None, body=None, content_type=None):
    url = base.rstrip("/") + path
    if params:
        url += "?" + urllib.parse.urlencode(params, quote_via=urllib.parse.quote)
    h = {"User-Agent": ms.USER_AGENT, **headers}
    if content_type:
        h["Content-Type"] = content_type
    request = urllib.request.Request(url, data=body, method=method, headers=h)
    try:
        with urllib.request.build_opener(ms._NoRedirect).open(request, timeout=ms.TIMEOUT) as response:
            return response.read()
    except urllib.error.HTTPError as e:
        raise WriteError(f"{method} {ms.path_shape(path)} answered HTTP {e.code}{_reply_hint(e, headers)}") from None
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        raise WriteError(f"{method} {ms.path_shape(path)} failed: {type(e).__name__}") from None


def _reply_hint(error, headers):
    """The start of the server's reply text, with any secret from the request headers removed (for a local console)."""
    try:
        text = error.read(300).decode("utf-8", "replace")
    except Exception:
        return ""
    for value in headers.values():
        if len(str(value)) >= 8:
            text = text.replace(str(value), "***")
    text = " ".join(text.split())
    return f": {text[:200]}" if text else ""


class PlexWriter:
    name = "plex"

    def __init__(self, base, token, section):
        self.base, self.section = base, int(section)
        self._h = {"X-Plex-Token": token, "Accept": "application/json", "X-Plex-Client-Identifier": "metadata-sync"}

    def get(self, item_id):
        raw = _send(self.base, "GET", f"/library/metadata/{int(item_id)}", self._h)
        items = json.loads(raw).get("MediaContainer", {}).get("Metadata", [])
        return items[0] if items else None

    @staticmethod
    def title_of(item):
        # An album with an empty title shows its titleSort (the same fallback the list read used).
        return (item.get("title") or item.get("titleSort") or "").strip()

    @staticmethod
    def locked(item):
        return any(f.get("name") == "title" and str(f.get("locked")).lower() in ("1", "true") for f in item.get("Field", []))

    def set_title(self, item_id, title, lock=True):
        flags = {"title.value": title, "title.locked": 1 if lock else 0}
        try:
            # The edit call Plex Web makes for an album.
            _send(self.base, "PUT", f"/library/sections/{self.section}/all", self._h,
                  {"type": 9, "id": int(item_id), "includeExternalMedia": 1, **flags})
        except WriteError as first:
            if "HTTP 400" not in str(first) and "HTTP 404" not in str(first):
                raise
            # Another form the server accepts on many versions: the item's own address.
            try:
                _send(self.base, "PUT", f"/library/metadata/{int(item_id)}", self._h, flags)
            except WriteError as second:
                raise WriteError(f"{first}; then {second}") from None

    def lock_visible(self, item):
        return "Field" in item  # a server that does not report fields cannot be checked


class JellyfinWriter:
    name = "jellyfin"

    def __init__(self, base, token, user_id=None):
        self.base = base
        self._h = {"Authorization": f'MediaBrowser Token="{token}"', "Accept": "application/json"}
        self._user_id = user_id

    def user_id(self):
        """The user an item is read as. An API key belongs to no user, and reading one item needs a user: use JELLYFIN_USER_ID
        when set, else the signed-in user (a user token), else the first administrator."""
        if self._user_id:
            return self._user_id
        try:
            self._user_id = json.loads(_send(self.base, "GET", "/Users/Me", self._h)).get("Id")
        except WriteError:
            users = json.loads(_send(self.base, "GET", "/Users", self._h))
            admins = [u for u in users if (u.get("Policy") or {}).get("IsAdministrator")]
            pick = (admins or users or [{}])[0]
            self._user_id = pick.get("Id")
        if not self._user_id:
            raise WriteError("could not find a Jellyfin user to read items as: set JELLYFIN_USER_ID")
        return self._user_id

    def get(self, item_id):
        path = f"/Items/{urllib.parse.quote(str(item_id), safe='')}"
        if self._user_id is None:
            try:
                return json.loads(_send(self.base, "GET", path, self._h))
            except WriteError:
                pass  # an API key has no user: read the item as one
        return json.loads(_send(self.base, "GET", path, self._h, {"userId": self.user_id()}))

    @staticmethod
    def title_of(item):
        return (item.get("Name") or "").strip()

    @staticmethod
    def locked(item):
        return "Name" in (item.get("LockedFields") or [])

    def set_title(self, item_id, title, lock=True):
        item = self.get(item_id)
        item["Name"] = title
        fields = [f for f in (item.get("LockedFields") or []) if f != "Name"]
        item["LockedFields"] = sorted(fields + (["Name"] if lock else []))
        _send(self.base, "POST", f"/Items/{urllib.parse.quote(str(item_id), safe='')}", self._h,
              body=json.dumps(item).encode("utf-8"), content_type="application/json")

    def set_fields(self, item_id, fields):
        """Writes plain item fields ([fields]: name -> value; None removes the field) and posts the item back."""
        item = self.get(item_id)
        for name, value in fields.items():
            if value is None:
                item.pop(name, None)
            else:
                item[name] = value
        _send(self.base, "POST", f"/Items/{urllib.parse.quote(str(item_id), safe='')}", self._h,
              body=json.dumps(item).encode("utf-8"), content_type="application/json")

    def lock_visible(self, item):
        return True


def writer_for(server, env, plex_section):
    if server == "plex":
        if not (env.get("PLEX_URL") and env.get("PLEX_TOKEN")):
            raise ms.SyncError("PLEX_URL and PLEX_TOKEN must be set")
        if plex_section is None:
            raise ms.SyncError("add --plex-section KEY")
        return PlexWriter(env["PLEX_URL"], env["PLEX_TOKEN"], plex_section)
    if not (env.get("JELLYFIN_URL") and env.get("JELLYFIN_TOKEN")):
        raise ms.SyncError("JELLYFIN_URL and JELLYFIN_TOKEN must be set")
    return JellyfinWriter(env["JELLYFIN_URL"], env["JELLYFIN_TOKEN"], env.get("JELLYFIN_USER_ID") or None)


def _confirmed(args, n, what, out, confirm):
    if args.yes:
        return True
    if confirm(f"Type APPLY {n} to {what} (anything else cancels): ").strip() != f"APPLY {n}":
        out("Cancelled; nothing was changed.")
        return False
    return True


def write_backup(path, server, items):
    body = {"created": datetime.datetime.now(datetime.timezone.utc).isoformat(), "server": server, "items": items}
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(body, f, indent=1, ensure_ascii=False)
    os.replace(tmp, path)


def chosen_changes(changes, kinds, limit):
    picked = [c for c in changes if c["kind"] in kinds]
    return picked[:limit] if limit else picked


def cmd_apply(args, env, out, confirm=input, writer=None, books=None):
    """[writer] and [books] (truth, server books) can be given by tests; otherwise read from the real servers."""
    if books is None:
        truth, servers = ms.read_all(args, env, out, only=args.server)
        books = (truth, servers[args.server])
    truth, server_books = books
    writer = writer or writer_for(args.server, env, args.plex_section)
    changes, skipped = ms.plan_titles(truth, server_books)
    kinds = tuple(k.strip() for k in args.kinds.split(",")) if args.kinds else DEFAULT_KINDS
    todo = chosen_changes(changes, kinds, args.limit)
    held = len(changes) - len([c for c in changes if c["kind"] in kinds])
    out(f"{len(changes)} titles could change on {args.server}; {len(todo)} are in this run"
        + (f" ({held} of other kinds are held back: add --kinds to include them)" if held else "") + ".")
    if not todo:
        return 0
    if not args.apply:
        for c in todo[:10]:
            out(f"  {c['current']}  ->  {c['proposed']}")
        if len(todo) > 10:
            out(f"  ... and {len(todo) - 10} more (see the plan CSV from the `plan` command)")
        out("Dry run: nothing was changed. Add --apply (try --limit 3 first).")
        return 0
    if not _confirmed(args, len(todo), "change these titles", out, confirm):
        return 1
    # Read each item again just before changing anything: it must still hold the title the plan listed.
    now = {}
    for c in todo:
        try:
            item = writer.get(c["id"])
        except WriteError as e:
            out(f"STOPPED before changing anything: {e}")
            return 1
        if not item or writer.title_of(item) != c["current"].strip():
            seen = writer.title_of(item) if item else "(not found)"
            out(f"STOPPED before changing anything: item {c['id']} no longer reads as the plan listed it.")
            out(f"  the plan listed: {c['current']}")
            out(f"  the server now has: {seen}")
            out("Nothing was changed. If you did not just edit it, tell me what the two lines are.")
            return 1
        now[c["id"]] = item
    backup = args.backup or f"metadata-sync-backup-{args.server}-{datetime.datetime.now().strftime('%Y%m%d-%H%M%S')}.json"
    write_backup(backup, args.server, [{"id": c["id"], "oldTitle": c["current"], "newTitle": c["proposed"],
                                        "oldLocked": writer.locked(now[c["id"]])} for c in todo])
    out(f"Backup written to {backup}")
    done = 0
    for c in todo:
        try:
            writer.set_title(c["id"], c["proposed"])
            after = writer.get(c["id"])
        except WriteError as e:
            out(f"STOPPED after {done} changes: {e}. `restore --backup {backup}` puts the changed ones back.")
            return 1
        if not after or writer.title_of(after) != c["proposed"].strip():
            out(f"STOPPED after {done} changes: {args.server} did not keep the new title for {c['id']}. "
                f"`restore --backup {backup}` puts the changed ones back.")
            return 1
        if writer.lock_visible(after) and not writer.locked(after):
            out(f"STOPPED after {done + 1} changes: the title of {c['id']} changed but was not locked, so a scan may undo it. "
                f"`restore --backup {backup}` puts the changed ones back.")
            return 1
        done += 1
        time.sleep(args.delay)
    out(f"Done: {done} titles set and checked. Rescan in ChapterPlayer (Sync now) to see them.")
    return 0


def cmd_restore(args, env, out, confirm=input, writer=None):
    with open(args.backup, encoding="utf-8") as f:
        backup = json.load(f)
    writer = writer or writer_for(backup["server"], env, args.plex_section)
    todo = []
    for item in backup["items"]:
        current = writer.get(item["id"])
        # Only undo what this tool did: a title edited by hand since then stays.
        if current and writer.title_of(current) == item["newTitle"].strip():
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
            writer.set_title(item["id"], item["oldTitle"], lock=item.get("oldLocked", False))
            after = writer.get(item["id"])
        except WriteError as e:
            out(f"STOPPED after {done} restores: {e}")
            return 1
        if not after or writer.title_of(after) != item["oldTitle"].strip():
            out(f"STOPPED after {done} restores: the server did not take the old title back for {item['id']}.")
            return 1
        done += 1
        time.sleep(args.delay)
    out(f"Restored {done} titles.")
    return 0
