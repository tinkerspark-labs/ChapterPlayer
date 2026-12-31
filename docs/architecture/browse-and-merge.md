# Browsing, favourites, selection, merging and source choice

Library views, filters, A to Z scroller, favourites, selection mode, one entry per book across servers, progress mirroring between copies.

Keep it current when this area changes.

## Browsing and filters

- Browsing: pure rules live in `domain/browse` (filters, sort, search, grouping by author/narrator/series/collection, offline rules; tested without Android).

## Favourites and the long-press menu

- Favourites (local only: Audiobookshelf has no favourites, so they do not follow the person to another device) are the `favourites` table (Room v14, auto-migration; bookId, addedAt) behind `FavouritesRepository` (`data/favourites`, commonMain, Koin single in `commonServerModule`; `NoFavourites` / `InMemoryFavourites` for tests);
  - rules in `domain/browse/Favourites.kt`: an entry is a favourite when ANY copy's id is stored (`isFavourite`), marking and unmarking write every copy's id (`favouriteRowIds`, `toggle` removes all when any is set), `favouritesShelf` (Home, by title, hidden when empty);
  - `BrowseQuery.favouritesOnly` (the Favourites chip after All and the Filter sheet's "Favourites only", kept across launches with the other filters) takes the ids through `applyQuery(items, query, favouriteIds)` in every browse view model;
  - a removed server's rows go with it, rows of books that only vanished are ignored.
- Book details has a heart under the download control.
- The book long-press menu:
  - `Modifier.bookPress` (`ui/components/BookPress.kt`: `combinedClickable`, haptics through `LocalHaptics.longPress`, a "More options" custom accessibility action) on tiles and rows of Library, Home (Resume card and every shelf), Search and group pages opens `BookActionsHost` / `BookActionsSheet` (`ui/details`),
  - which runs on a `BookActionsViewModel` built with `parametersOf(bookId)` (shares `BookControls` with the details page: no details fetch, results through `message` for the screen's snackbar; one per long-pressed book in the screen's store),
  - so Play, the download actions, the source sheets and offline/platform rules are the details page's own;
  - the rows are pure (`bookActionItems`);
  - Mark as finished uses `BookRepository.markFinished` on the entry's copy played last and the shared `markResultText`.

## Series corrections
- "Series and number" (book menu and details ⋮): `SeriesCorrector` keeps a `SeriesFix` per copy (`series_fixes` in the settings store, so the full backup carries it), applied in `LibraryCache` to every book list and to the details; it wins until "Use the server's".
- Audiobookshelf is written too (`PATCH api/items/{id}/media`). It removes every series left out, so the current list is read first and sent back with at most one changed (`seriesWrite`); no list, or a series the server does not name (two unnumbered series arrive joined as "A, B"), means no write. Jellyfin and Plex are never written.
- A merged book takes a missing number from another copy of the same series.
- The dialog offers the library's series names (`SeriesShelf.kt`, this author's first). A number another book of the series already has is named, with "Same book: merge them" (`SeriesCorrector.merge`: an app-only merge, then this book's series; the other is not written) or "Keep both". Only an exact number clashes, not a box set's range.

The book page names the source of a book with one copy ("Source", type and server name).
A manual merge also pins the copies already joined automatically, until "Not the same book".

## Missing books in a series
- Setting `missingBooksLookup` (Settings, Library; off by default). `SeriesCatalogLookup` asks the person's Audiobookshelf server (`/api/search/books`, provider audible) for a series, at most weekly per series, failures silent; `knownBooksOf` reads the results; `SeriesCatalogRepository` keeps them in the settings DataStore.
- Store: Settings, Library has an Audible store picker (`AudibleStore`, default United States): it names the server's metadata provider (`audible.uk` and so on) and the search link's address; changing it clears the saved lists. Backup: a store that finds nothing falls back to the United States one; a gap in the numbers is searched as "<series> book N" (six at most).
- Chain: `SeriesCatalogLookup` runs the Audiobookshelf search (ABS servers only), then each fallback `SeriesSource`: `AudibleCatalogSource` asks Audible's public catalogue (anonymous GET `api.<store>/1.0/catalog/products`, series name only, no sign-in). A step runs only if the one before found nothing; a failing step moves on; all failing retries in a day.
- Jellyfin and Plex servers use the fallbacks alone. Open Library is not wired (its search has no series numbers).
- `seriesView` (`domain/browse/MissingBooks.kt`) merges them with the owned books (by number or title; doubt means owned; a boxed set "Books 1-3" stands for each book in its title). The Next card shows only once a book of the series has progress. `GroupDetailScreen` draws `SeriesWithMissing` for a series with missing books; each missing book opens `audibleSearchUrl`.

- Home shelf "Next in your series" (`NextToGetShelf`, `nextToGet` in `domain/browse/NextToGet.kt`): one missing book per started series that has a saved list, the series played most recently first, each opening its Audible search; hidden while the setting is off.
  - Long-press a tile for "Hide from Next in your series": off until something in the series is played later. Its own list (`next_in_series_hidden`), apart from Continue Series; `HomeViewModel.hideNextToGet` and `undoHideNextToGet`.
- When Home opens, `HomeViewModel` asks `SeriesCatalogLookup` to refresh the saved lists of the five most recently played started series (each at most weekly), so the shelf fills without opening every series page.

## Home's Continue Series shelf

- The rule is `continueSeries` (`domain/browse/ContinueSeries.kt`): one tile per series, the first untouched book after the last touched one, and only when that last touched book is finished. Series are grouped per server by `seriesServerId`, so a merged book counts on the server whose copy gave its series. Only Home uses it.
- "Remove from Continue Series" (the book menu's row after Mark, shown only for a book that is a tile of the shelf) takes the series off the shelf on this phone only: no server is told and no progress changes.
  - `HiddenSeriesRepository` (`data/series`, Koin single in `commonStoreModule`; `NoHiddenSeries` / `InMemoryHiddenSeries` for tests) keeps one JSON value (`continue_series_hidden`) in the settings DataStore: series key to the series' latest `lastPlayedAt` at the removal. An unreadable value counts as nothing hidden.
  - The key is `<seriesServerId>|<trimmed lower-case series name>`, the grouping key the shelf already uses. `continueSeriesRemoval(items, bookId)` gives the key, title and time for a tile.
  - A series stays hidden while its latest `lastPlayedAt` is not newer than the stored time (`<=`, so a series with no recorded time can still be hidden). Any later play or mark brings it back by the usual rule.
  - `HomeViewModel.removeFromContinue` and `undoRemoval`; Home shows "Removed <series> from Continue Series" with Undo on its own snackbar.
  - Back up and restore does not carry the map yet. Entries for series that left the library are kept (a few bytes each).

## Libraries, collections and sync

- `libraries`, `collections` and `collection_books` tables hold the server's library list and collections (Room v3, auto-migration).
- `LibrarySyncCoordinator` (`data/sync`, an app-scoped Koin single) is the only thing that syncs: it keeps one sync per server at a time, queues one follow-up when libraries change, and survives cancellation.
- Library views, layouts and filters are in `ui/library`; the Libraries check-list is `LibrariesSheet`.

## Server filter, scroller and sort keys

- `BrowseQuery.serverIds` filters by server:
  - empty = all;
  - rules in `domain/browse/ServerFilter.kt`;
  - `BrowseQueryStore` follows the server list so deleted servers drop out, and the choice is dropped below two servers;
  - the whole query (progress, download, sort, servers, favourites only; never the search text) is kept across launches:
    - `BrowseQueryStore.persist` restores `AppSettings.browseFilters` at start unless the person changed something first and saves each change
    - (the lists read `settledQuery`, which waits for that read, at most `BROWSE_RESTORE_WAIT_MS` = 1.5 s, so the defaults never flash; the Library view waits the same way),
    - as a small versioned JSON object (`domain/browse/BrowseQueryCodec.kt`, read field by field: garbage, unknown and removed values fall back to defaults; stored servers that no longer exist are pruned as before),
    - and the Library tab's view (Library, Authors, ...) is `AppSettings.libraryView` (the saved state still wins after a process death);
  - "Clear filters" is the Filter sheet's Reset and the empty-state button;
  - Home and Search show a hint whenever any filter is on: "Server filter on" / "Show all servers" for a server filter alone, else "Filters on" / "Clear filters" (`filterHintFor`, `withoutFilters` keeps the sort; `ui/components/FilterHintRow.kt`), and their empty states say filters may be hiding books with a Clear filters button
- The A to Z scroller is `ui/components/FastScroller` over rules in `domain/browse/FastScroll.kt`:
  - index from the list as shown;
  - offered by `fastScrollKeys` for Title/Author sorts and the Authors, Narrators, Series and Collections lists, 20 items or more;
  - `groupByCollection` lists collections by name with the title rule, equal names by key, each collection keeping its own book order, also in the car
  - haptics go through `LocalHaptics` (no-op default).
- Alphabetical keys live in `domain/browse/AlphaKeys.kt`: accents fold to their letter, titles skip a leading article and names do not (`titleLetterOf`/`personLetter`, with matching sort keys), and the '#' group sorts as one block first; the car's `titleLetter` uses the same rule.
- The Library's Sort button (`SortAction`, `ui/library/SortMenu.kt`, next to Filter in the chip row; the books list only, the grouped views stay alphabetical):
  - the menu lists `BrowseSort` (Recently added, Recently played, Title, Author, Length, Release year, Date downloaded) with a tick on the one in use, and "Reverse order" (`BrowseQuery.sortReversed`, stored with the query). The icon is amber while the order is not the default.
  - each sort has a natural order (newest first for the dates, longest first for length, A to Z for names); a book with nothing for the sort (never played, no release year, not downloaded, no known length) stays last either way, by title (`sortItems`).
  - Date downloaded is offered only where books can be downloaded (`offeredSorts`). The Filter sheet no longer has a Sort group, and its Reset keeps the sort and its direction (`withoutFilters`).
- Release year is `AudioBook.publishedYear` (Room version 16, `books.publishedYear`, 0 when unknown), read from the list responses: Audiobookshelf `metadata.publishedYear`, Plex `year`, Jellyfin `ProductionYear`. Books synced before version 16 have 0 until the next library sync. A merged entry uses its first copy that has a year.
- Date downloaded is `BrowseItem.downloadedAt`, from `DownloadStates.observeDownloadedAt()` (the `updatedAt` of a DONE row in `downloads`, so the time the download finished); a merged entry uses its latest copy.

## One entry per book (merging)

- A book several servers have is ONE entry:
  - `domain/browse/MergedSources.kt`:
    - `mergeDuplicates`: same normalised title and agreeing authors (`authorsAgree`: the same first author, or the same name parts in any order or format, or a whole author list inside another; never one shared surname), lengths within 2% or 5 min, never two books of one server (only the user's own "Merge with…" joins those, for a duplicate);
    - `BrowseItem.sources` holds the members, primary first: the copy `chosenPlaySource` picks when it decides, else downloaded, the play choice's copy when reachable, reachable, the play choice's copy, ABS;
    - series, author and narrator come from any member, ABS first;
    - the entry's progress is the member played last, and Android Auto, the widgets and the notification (which cannot ask) resume that copy via `resumeCopy`, except that a downloaded copy that can play is always resumed first (no stream when a copy is on the phone);
    - wherever the person taps Play or Resume in the app (Book details, Home's Resume card: `HomeViewModel.resume`) the Play rule applies: a downloaded copy at once, else the "Play from" choice's copy when it can play, else the same "Play from" sheet (`SourceSheet`, the copy played last marked "Last played"; with no copy able to play, the error says why);
    - car and widget ids resolve through `entryContaining`

## Selection mode and bulk actions

- Selection mode (host-tested only):
  - the Library book view and the group pages (not Home or Search) have "Select books" (Library: in the top bar's More menu with Statistics, so the bar keeps five buttons; group pages: a button; the checklist icon stays the Libraries sheet) and the long-press menu's first row "Select" (`BookActionKind.SELECT`, only where the host passes `onSelect`);
  - `BookSelectionViewModel` (`ui/library`, one per screen, fed the list as shown through `SelectionEffects`) holds the selection by primary id (`pruneSelection` keeps an entry selected through any copy's id and drops entries that left the list);
  - tiles use `selectionPress` (a check box with a state description) and `SelectionMark`;
  - `SelectionTopBar` shows "N selected", Close, Select all and the actions.
- Bulk rules are pure in `domain/browse/BulkActions.kt`:
  - each book goes through its own menu's calls:
    - `markTarget` = the copy played last, also used by `ListHandlers` (the details page and the long-press menu);
    - a mark skips books already in that state, so Not finished never resets a book in progress;
    - favourites Add unless every selected book is one;
    - Up next through `editUpNext` in the order shown;
    - Download reads each copy's real `DownloadStatus` from `DownloadOverview` (not the list's DOWNLOADING-for-everything), resumes a paused or failed copy, queues only `chosenDownloadSource` copies (waiting up to 5 s for the merging context; without it merged books are skipped), and skips books needing a choice or with a copy done, queued or running;
    - Remove download every copy with a download row, finished or not;
    - `bulkNeedsConfirmation`: Remove download always, Mark as not finished above five books;
    - favourites in one repository write
  - `runBounded` runs them one at a time (marks `BULK_MARK_PARALLELISM` = 3) on the IO dispatcher, Cancel starts no further book, the top bar shows `bulkProgressText` (TalkBack hears only `bulkMilestoneText`: start and every tenth), the result is one `bulkResultText` snackbar and the mode closes;
  - Back closes it or cancels a running action.

## The merged list

- `MergedLibrary` (`data/merge`, an app-scoped Koin single) is the one merged list: Library, Home, Search, group pages, details, the player menu, Up next (sheet and advancer), stats, Diagnostics, the car and the widgets read its `items` (review R10).
- It is worked out once per change on the default dispatcher and shared (`shareIn`, `WhileSubscribed` with a 5 s stop timeout, replay 1, forgotten when the share stops, so a later `first()` never gets an old list).
- The merge is split in two (`domain/browse/MergedSources.kt`): `duplicateGroups(books, overrides)` decides which books are one entry (books and corrections only; the costly part: normalised titles, candidate pairs, union-find) and `MergeGroups.entries(items, playChoice, online)` builds each entry (primary, member order, newest progress; cheap).
- `mergedBrowseItems` keeps the groups while the books list is equal and the corrections are the same, so a progress save (every 10 s while playing), a download change or a source choice only rebuilds the entries;
  - `mergeDuplicates` is both steps at once and gives the same results as before (`MergedLibraryTest` compares them with the old code on synthetic libraries, counts merges per change for many readers, and times 5,000 books).
- `observeBrowseItems` stays as the cold, unshared form for tests; a view model built without Koin gets its own unshared `MergedLibrary`; `SourceMerging` (`data/merge`, Koin single in `browseModule`) supplies the corrections, the two source choices and the reachable servers (`reachableServerIds`).

## Corrections and which copy is used

- The user's "Not the same book" / "Merge with…" corrections are the `book_merges` table (Room v10, `BookMergeRepository`).
- "Merge with…" ranks the other books by how likely each is the same book (`rankedMergeCandidates`, `domain/browse/MergeSuggestions.kt`; the details view model feeds `MergeSheetUi`):
  - The title score is the share of words and letter pairs two titles have in common after `normalisedTitle` (article, "(Unabridged)", accents, punctuation gone). One title inside the other as a whole-word run scores 0.8 to 1 only when the longer one marks the extra part with a colon, dash or bracket ("Name: A Subtitle", "Series 2: Name"); "Dune" in "Dune Messiah" does not.
  - A different volume number is capped at 0.55, so another volume never reads as likely: both titles numbered and different ("Name 2" and "Name 3"), or "Name" and "Name 2" with nothing else to tell them apart. "Series 2: Title" against "Title" is a prefix, not a mismatch. A year such as 2019 is not a volume number.
  - The same author multiplies the score by 1.15, a different one by 0.85, a length within 5% by 1.1, and the same author at the same length is at least 0.45. A merged candidate takes its best copy's score, and says which copy matched when its title differs from the row's.
  - From 0.7 the row says "Likely the same book · same author · similar length"; from 0.4 it is listed above the alphabetical rest without a label; the rest stay by title. A typed search still narrows the list first. 5,000 books rank in about 0.2 s (host test).
- Which copy is used is two settings (`domain/browse/SourceChoice.kt`: `SourceChoice` = `Ask`, `OfType(ABS|PLEX)` or `OfServer(id)`, stored as one string `ask` / `type:ABS` / `server:<id>`): `AppSettings.downloadSourceChoice` ("Download from") and `playSourceChoice` ("Play from (when not downloaded)"), both Ask by default;
  - the old single `source_preference` migrates once to both on the first save (Prefer ABS/Plex to that type, Ask and Prefer downloaded to Ask; read through until then).
- A downloaded copy ALWAYS plays first (`chosenPlaySource`: of several, the one played last); otherwise the play choice's copy when its server answers; `chosenDownloadSource` takes the download choice's copy when its server answers and it is not on the phone or on its way; anything else asks (no silent fallback).
- `SourceMerging` reads a removed server's choice as Ask.
- Servers go by `serverDisplayNames` (`domain/browse/ServerNames.kt`) in the sheets and settings: a blank name is the type, the same name gets the address host or `#n`, never an id or token.
- The details page lists Sources and asks through a source sheet; tiles show a "2 sources" pill.

## Unknown lengths (Plex)

- An unknown length (0: Plex album lists carry none) matches only when every author agrees, and a merged entry shows a known length.
- `PlexLengthFiller` (`data/sync`, started by `LibrarySyncCoordinator` after a Plex sync, in the background, one pass per server) fills unknown Plex lengths by summing each section's tracks (`type=10`, every page or nothing; only unknown lengths are written); the Servers page shows "Reading lengths… N%".

## Progress mirroring between copies

- Progress is mirrored between copies (Phase 2):
  - pure rules in `domain/playback/MirrorProgress.kt` (`mirroredProgress`: map by fraction of the whole book, whole seconds, never past the end, a finished copy mirrors as finished; newest wins, a copy's own row as new or within 15 s (an echo) stays; a mirrored row never mirrors on; `mirrorGroups` = the same grouping as the lists with the corrections, so a split stops it).
- `ProgressMirrorPeers` (`data/merge`, `MergedProgressPeers`, reads the corrections and the `AppSettings.mirrorProgress` switch on every call, default on) gives a book's other copies.
- `BookRepositoryImpl.savePlaybackProgress` and `saveServerProgress` write the other copies' local rows in the same lock and transaction, flagged `progress.mirrored` (Room v12, auto-migration), never the copy loaded in the player (`loadedBookId`) nor a copy whose row is the user's finished mark of this session (`userMarks`, so the pin holds);
  - `markFinished` marks the book locally first (its failure is the result, no other copy is touched), then the other copies locally, then every server at once, each waited for at most 8 s on the wall clock (then queued);
  - `MarkOutcome.PARTIAL` / `PARTIAL_QUEUED` when a copy failed (`combinedMarkOutcome`).
- `saveServerProgress` stores a server time in the future as now and keeps a mirrored row the server only echoes (`mergeServerProgress`); a queued mirror older than the server's progress (a future server time counts as now) is removed so the merge goes ahead (`mirrorRowYields`).
- `ProgressMirrorPusher` (`data/progress`, started by the Application) queues the mapped position in `pending_progress` for the other copies with `mirrorOf` = the source copy (Room v13): at most once per 60 s per copy while playing, once on a real pause/stop/book change (buffering does not count);
  - while the source copy is finished it sends `markedFinished = true` once instead of a position;
  - never the loaded copy or a server whose last sync failed (`unreachableServerIds`);
  - no session on the other server.
- The flusher drops a queued mirror (`mirrorFlushDecision`) when
  - the pair is no longer grouped (split or setting off: at once, even offline, through `ProgressMirrorPeers.changes`),
  - when the copy has newer listening here,
  - when the source copy moved elsewhere,
  - or when the source copy's server holds listening the phone does not have (a server holding the phone's own place and finished state is the phone's own delivery, not news);
  - it leaves a mirror aimed at the loaded book waiting (`loadedBookId`), and when `peersOfAll` returns null (lookup failed) it neither drops nor sends.
- `ProgressSyncer`'s live sync removes a queued mirror of its book, finished or not.
- Coalescing keeps the user's own mark and keeps a row a mirror only when both rows are mirrors (a copy's own queued listening never becomes one); a mirrored finished state yields to newer rows.
- `PlaybackStarter` weighs the other copies' own rows and, online, their server progress (in parallel, same 4 s wait), mapped (`progressOnCopy`, `newestAcrossCopies`).
- On a tie in `lastPlayedAt` a merged entry's progress is the copy's own row, not a mirrored one.
- Server merges mirror locally only (no push).
- Bookmarks and history stay per copy.
- Host-tested only

## Known limits

Accepted in a review and left as they are; each project review decides for each line: fix, accept or drop (review R40).

- Progress mirroring still groups copies by itself, apart from the merged library the lists share (R10 review).
- A list read by the car or a widget can be a few milliseconds behind a write (R10 review).
