# Metadata sync (discover, plan)

Compares the books on Plex and Jellyfin with Audiobookshelf (ABS), which is the source of truth, and writes a report of what
differs, so the copies merge and match better in ChapterPlayer. Python 3, standard library only.

**This step only reads.** It never changes a server. Fixing Plex and Jellyfin comes in a later step, after you have looked at
the report and agreed what it should do.

## Set up
Put the addresses and tokens in the environment (never on the command line):
- `ABS_URL`, `ABS_TOKEN` (an ABS API token)
- `PLEX_URL`, `PLEX_TOKEN` (optional) and `--plex-section KEY` (`tools/plex-fixer ... sections` lists the keys)
- `JELLYFIN_URL`, `JELLYFIN_TOKEN` (optional; an API key from Dashboard, API Keys, or a user token)

## Run
```
python3 tools/metadata-sync/metadata_sync.py discover --plex-section 4 --out metadata-sync-report.csv
```
It prints, per server, how many books are the same, differ, are not in ABS, are ambiguous, or are in ABS but missing there,
and any book that is on one server twice. The CSV has one row per book with both titles, authors and narrators side by side
and which fields differ (`title`, `author`, `narrator`, `series`, `year`).

## How books are matched
In order: the same ASIN; the same title and first author (ignoring `(Unabridged)`, `[...]`, leading numbers, a leading
"The/A/An", accents and punctuation; lengths within 2% or 5 minutes, an unknown length never blocks); the same title with a
different author (flagged "check"); a close title with the same author. Two or more candidates is `AMBIGUOUS`, never a guess.

## Limits
- Plex albums have no narrator or series field, and Plex can only rename an album, not move it to another author, here.
- The report holds real titles. It is git-ignored (`metadata-sync-*.csv`); keep it out of commits and prompts.

## Step 2a: plan (still read only)
```
python3 tools/metadata-sync/metadata_sync.py plan --plex-section 4 --out metadata-sync-plan.csv
```
Lists the titles that would change so Plex and Jellyfin read as Audiobookshelf does, grouped by why (add "(Unabridged)", add
"The/A/An", add a subtitle or series, drop a number prefix, other), and how many books it leaves alone and why. The CSV has the
current and proposed title of each. It changes nothing. Applying the plan (a backed-up, limited, read-back change with a
restore) comes only after you have read the plan.

Only safe matches are planned: the same ASIN, an exact title, or a subtitle/series-prefix match, always with the same first
author and a close length. Never a title-only or fuzzy match, an ambiguous one, two server books for one ABS book (duplicates),
or an ABS title that is a web address or empty.

## Step 2b: apply (changes ONE server, a dry run unless you add --apply)
```
python3 tools/metadata-sync/metadata_sync.py apply --server plex --plex-section 4                  # the list, changes nothing
python3 tools/metadata-sync/metadata_sync.py apply --server plex --plex-section 4 --apply --limit 3 # try three; look at them
python3 tools/metadata-sync/metadata_sync.py apply --server plex --plex-section 4 --apply           # the rest (type APPLY n)
python3 tools/metadata-sync/metadata_sync.py restore --backup metadata-sync-backup-plex-....json --plex-section 4 --apply
```
Same for `--server jellyfin` (it needs an API key of an administrator, since it edits items). Before changing anything it re-reads
every item (each must still hold the title the plan listed), writes a backup, then changes the titles one at a time, reading
each back and checking the title is **locked** (so a library scan does not undo it). It stops at the first problem. `restore`
puts back the old titles, and leaves alone any title you edited by hand since.

By default the kinds `add (Unabridged)`, `add The/A/An`, `add subtitle or series`, `drop number prefix` and `punctuation or case`
are changed. The kind `other` (for example ABS has a shorter title than the server) is held back: add it with
`--kinds "other"` only after you have read those rows in the plan.

## Which books are not on all three servers: sources (read only)
```
python3 tools/metadata-sync/metadata_sync.py sources --plex-section 4 --out metadata-sync-sources.csv
```
When the three servers read the same folders of one NAS, every book should be on all three. This matches ABS, Plex and Jellyfin
by the **folder** each book sits in (the last two names of the path, so a different mount point does not matter; a single audio
file is keyed by its file name, several files by the folder they share), not by title, and lists each folder that is missing from a
server or that a server has more than once, and each entry whose folder path could not be read. It changes nothing.

## Series on Jellyfin: series-test (writes ONE book)
```
python3 tools/metadata-sync/metadata_sync.py series-test                      # which book, what it would write
python3 tools/metadata-sync/metadata_sync.py series-test --apply              # write it, read it back, keep a backup
python3 tools/metadata-sync/metadata_sync.py series-test --check <backup>     # after a Jellyfin library scan: still there?
python3 tools/metadata-sync/metadata_sync.py series-test --restore <backup> --apply
```
An experiment to learn whether Jellyfin keeps a series name and number written through its API for an audiobook. It picks the first
book that has an ABS series and a safe Jellyfin match with no series, writes `SeriesName` and `IndexNumber`, and reads them back.

