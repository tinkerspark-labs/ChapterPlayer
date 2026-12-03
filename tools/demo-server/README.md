# Demo server

An Audiobookshelf-compatible server with an **invented** library, so ChapterPlayer can be shown, screenshotted and smoke
tested with no real data (review R41). Python 3 standard library only; state is kept in memory.

```
python3 tools/demo-server/demo_server.py                  # http://127.0.0.1:13378
python3 tools/demo-server/demo_server.py --host 0.0.0.0   # also reachable from a phone on the same network
python3 tools/demo-server/demo_server.py --fresh          # no listening progress to start with
```

Add it in the app as an Audiobookshelf server: address `http://10.0.2.2:13378` from the Android emulator (or the PC's
address for a phone), user `demo`, password `demo` (synthetic; never reuse a real password).

## What it serves
- Eight made-up books by four made-up authors (two series, one book in two files), 100 to 200 seconds each, with chapters.
- Covers are generated pictures with no text and no real artwork. The audio is generated tones (8 kHz mono WAV), a different
  pitch for each chapter so a chapter change can be heard. Audio supports `Range`, as playback and downloads need.
- Seeded progress (a book in progress, a book just started, a finished one) so Home shows a Resume card and Continue Reading.
- The calls the app makes: `status`, `login`, `auth/refresh`, libraries, library items (paged), collections, an item, its cover,
  `play` sessions with `sync` and `close`, the audio files, `me`, `me/progress`, bookmarks and `me/listening-stats`.
- Everything except status and sign-in needs `Authorization: Bearer ...`.

## Keeping it honest
`tests/test_demo_server.py` starts the server and checks every answer against the app's own fixtures
(`shared/src/androidHostTest/resources/fixtures/abs`): the demo must carry every key those fixtures have. Run
`python3 -m unittest discover -s tools/demo-server/tests` (CI runs it in `tools.yml` when `tools/` changes).

## Checked, and not
- Checked on 22 Nov 2026 on an emulator: add the server (`http://10.0.2.2:13378`, `demo`/`demo`), pick the library, sync (8 books),
  Home with the Resume card and Continue Series.
- Not checked: playing a book from the demo server, downloads from it, and the covers. In that run the app asked for covers and
  most requests were answered 401; the cause is not found (the first run of `--verbose` shows what each refused request sent,
  see `_authorized`). The tests prove the server answers a correct request; they cannot say what the app sent.

Not covered: Plex and Jellyfin (the app's other sources), more than one user, and anything the app does not call.
