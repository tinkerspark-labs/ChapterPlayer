# Plex fixer

Fixes the **titles** and the **covers** of audiobooks in a Plex music library (an audiobook is an album there). Python 3,
standard library only. Written because a real library had 258 of 1,001 albums with an empty title (the real title sat in
`titleSort`) and many albums with no cover. ChapterPlayer itself now reads `titleSort` when the title is empty, so the app
is fine either way; this fixes the data for Plex's own apps and other clients too.

**It changes your server.** So: every command that changes something is a **dry run until you add `--apply`**, a backup is
written before the first change, each change is read back to check it took effect, the run **stops at the first problem**, and
`restore` undoes the title changes. It touches only albums of the section you name, and never an album that already has a title.

## Set up
1. Your server address and token. The token is in Plex Web: open any item, `...`, Get Info, View XML; the address bar then holds
   `X-Plex-Token=...`. Treat it like a password.
2. Put them in the environment (never on the command line, so they stay out of your shell history):
   - Git Bash / Linux: `export PLEX_URL=http://192.168.1.10:32400` and `export PLEX_TOKEN=...`
   - PowerShell: `$env:PLEX_URL = "http://192.168.1.10:32400"` and `$env:PLEX_TOKEN = "..."`
3. `python3 tools/plex-fixer/plex_fixer.py sections` lists your music sections; note the key of the audiobooks one (below: `4`).

## Titles
```
python3 tools/plex-fixer/plex_fixer.py report --section 4                       # counts, changes nothing
python3 tools/plex-fixer/plex_fixer.py fix-titles --section 4                   # the plan, changes nothing
python3 tools/plex-fixer/plex_fixer.py fix-titles --section 4 --apply --limit 3 # try three; look at them in Plex
python3 tools/plex-fixer/plex_fixer.py fix-titles --section 4 --apply           # the rest (asks you to type APPLY n)
python3 tools/plex-fixer/plex_fixer.py restore --backup plex-fixer-backup-....json --apply   # undo
```
- Sets an album's title from its `titleSort` only when the title is empty and `titleSort` is not, and locks the title field so a
  rescan does not blank it again. Albums with an empty title and no `titleSort` are listed and left alone.
- The backup (`plex-fixer-backup-<time>.json`, in the folder you run it from) holds titles, never the token. It is git-ignored.
- `restore` only undoes titles that still hold what this tool set: a title you edited by hand since stays.
- A sort title can differ slightly from the title (a leading article, case). The dry run warns about sort titles that look like a sort key
  (all lower case, or `Name, The`); `--only-clean` skips them. Check a few in Plex before the full run.
- Just before changing an album the tool reads it again: if it is no longer blank (you or a scan changed it meanwhile), it stops before
  changing anything. After each change it checks the title **and** that Plex locked it; `restore` is read back too.

## Number prefixes
```
python3 tools/plex-fixer/plex_fixer.py strip-prefix --section 4                    # the plan, changes nothing
python3 tools/plex-fixer/plex_fixer.py strip-prefix --section 4 --apply --limit 3  # try three
python3 tools/plex-fixer/plex_fixer.py strip-prefix --section 4 --apply            # the rest
```
- Removes a **zero-padded** two-digit number from the front of a title: `01 The Eye of the World`, `00 - New Spring`, `01_New Spring`
  become `The Eye of the World`, `New Spring`, `New Spring`. That is a series order typed into a file or folder name, and it stops
  the book matching the same book on Audiobookshelf or Jellyfin.
- Titles that really start with a number are left alone: `10 Things I Hate About Christmas`, `1984`, `007 Skyfall` do not fit the rule.
  Two more guards, because a real title like `04 Seasons` looks the same:
  - the number only counts when the **same artist has at least two numbered albums** (a series); a lone one is listed and skipped
    (`--include-single` strips it anyway);
  - a rename that would give an album the title another album of that artist already has, or that another renamed album gets, is
    skipped and listed (`--allow-clash` renames anyway).
- Same safety as `fix-titles`: dry run, typed confirmation, `--limit`, a backup first, re-read before and after each change (the title
  must still be what was listed), the title is locked, `restore` undoes it (it works for both commands).

## Covers
```
python3 tools/plex-fixer/plex_fixer.py refresh-art --section 4 --apply --limit 3   # ask Plex to look for covers again
python3 tools/plex-fixer/plex_fixer.py report --section 4                          # a few minutes later: how many still have none
python3 tools/plex-fixer/plex_fixer.py set-posters --section 4 --poster-dir covers --apply   # images you supply
```
- `refresh-art` only asks Plex to refresh albums that have no cover. Plex re-reads covers from the audio files and the album
  folder (`cover.jpg`, `folder.jpg`); if there is nothing there it finds nothing, and it works in the background.
- `set-posters` uploads covers you provide: files named `<ratingKey>.jpg` (or `.jpeg`, `.png`) in one folder. `report --csv albums.csv`
  lists every album with its rating key, so you can name files. Albums that already have a cover are skipped unless `--replace`.
- The tool does not download art from the internet. A Plex agent for Audible audiobooks (for example Audnexus) can fill titles
  and covers automatically; I have not tried one.

## What is and is not checked
- The tool follows no redirects (a redirect would carry your token to wherever it points) and only accepts numeric section and rating keys.
- `tests/test_plex_fixer.py` runs every command against a fake Plex server: dry runs change nothing, only blank titles change,
  the backup comes first, a server that ignores an edit stops the run at the first album, restore leaves hand edits alone, the
  token never appears in any output.
- **Not tried against a real Plex server.** The title edit uses `PUT /library/sections/{key}/all?type=9&id=...&title.value=...&title.locked=1`,
  the refresh `PUT /library/metadata/{id}/refresh` and the upload `POST /library/metadata/{id}/posters`. That is why the read-back
  check and `--limit 3` exist: if your Plex does not accept the edit, the run stops after the first album and nothing else is touched.

Run the tests: `python3 -m unittest discover -s tools/plex-fixer/tests`.
