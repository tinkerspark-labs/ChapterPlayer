package com.chapterplayer.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chapterplayer.data.DownloadStates
import com.chapterplayer.data.connectivity.ConnectivityMonitor
import com.chapterplayer.data.merge.SourceMerging
import com.chapterplayer.data.favourites.FavouritesRepository
import com.chapterplayer.data.favourites.NoFavourites
import com.chapterplayer.data.upnext.NoUpNext
import com.chapterplayer.data.upnext.UpNextRepository
import com.chapterplayer.domain.playback.resolveUpNext
import com.chapterplayer.domain.browse.favouritesShelf
import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.playback.PlaybackStartException
import com.chapterplayer.data.playback.PlaybackStarter
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.data.sync.LibrarySyncCoordinator
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.browse.BrowseQuery
import com.chapterplayer.domain.browse.BrowseQueryStore
import com.chapterplayer.domain.browse.FilterHint
import com.chapterplayer.domain.browse.filterHintFor
import com.chapterplayer.domain.browse.withoutFilters
import com.chapterplayer.domain.browse.BrowseSort
import com.chapterplayer.domain.browse.ResumeInfo
import com.chapterplayer.domain.browse.SeriesRemoval
import com.chapterplayer.domain.browse.AudibleStore
import com.chapterplayer.domain.browse.KnownBook
import com.chapterplayer.domain.browse.NextToGet
import com.chapterplayer.domain.browse.nextToGet
import com.chapterplayer.domain.browse.startedSeries
import com.chapterplayer.data.series.NoSeriesCatalog
import com.chapterplayer.data.series.SeriesCatalogLookup
import com.chapterplayer.data.series.SeriesCatalogRepository
import com.chapterplayer.domain.browse.continueSeries
import com.chapterplayer.domain.browse.continueSeriesRemoval
import com.chapterplayer.data.series.HiddenSeriesRepository
import com.chapterplayer.data.stats.ListeningClock
import com.chapterplayer.data.stats.ListeningLog
import com.chapterplayer.domain.stats.DayZone
import com.chapterplayer.domain.stats.StatsInput
import com.chapterplayer.domain.stats.epochDayOf
import com.chapterplayer.domain.stats.homeRecapYear
import com.chapterplayer.domain.stats.recapYears
import com.chapterplayer.data.series.NoHiddenSeries
import com.chapterplayer.domain.browse.resumeCandidate
import com.chapterplayer.domain.browse.FilterChip
import com.chapterplayer.domain.browse.chipFor
import com.chapterplayer.domain.browse.applyQuery
import com.chapterplayer.domain.browse.pruneServerFilter
import com.chapterplayer.domain.browse.isDimmed
import com.chapterplayer.domain.browse.MergeContext
import com.chapterplayer.domain.browse.chosenPlaySource
import com.chapterplayer.domain.browse.hasCopy
import com.chapterplayer.domain.browse.serverDisplayNames
import com.chapterplayer.domain.browse.sourceOptions
import com.chapterplayer.ui.details.SourceAction
import com.chapterplayer.ui.details.SourceSheetUi
import com.chapterplayer.ui.details.noCopyText
import com.chapterplayer.ui.details.sourceRow
import com.chapterplayer.data.merge.MergedLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/**
 * @param resume the most recently played unfinished book, for the Resume card; never hidden by a browse filter.
 * @param continueSeries the next book of each series being read; never hidden by a browse filter.
 * @param inProgress started, unfinished books other than [resume], last played first.
 * @param playError a safe message when Resume could not start the book.
 * @param starting a Resume start is under way.
 * @param recentlyAdded the newest books (unknown dates last).
 * @param isSyncing a library sync is running (so an empty Home means "loading", not "nothing").
 * @param hasBooks whether any book is cached, before the filters; tells "nothing yet" from "filtered out".
 */
data class HomeUiState(
    val resume: ResumeInfo? = null,
    val continueSeries: List<BrowseItem> = emptyList(),
    val playError: String? = null,
    val starting: Boolean = false,
    val inProgress: List<BrowseItem> = emptyList(),
    val recentlyAdded: List<BrowseItem> = emptyList(),
    val hasServers: Boolean = false,
    val isLoading: Boolean = true,
    val hasBooks: Boolean = false,
    /** The Downloaded filter is on (and no other), so an empty Home means nothing is on the phone. */
    val downloadedFilterOn: Boolean = false,
    val online: Boolean = true,
    val downloadedOnly: Boolean = false,
    val isSyncing: Boolean = false,
    /** The Library's filters hide some books here too; Home says so and offers to clear them (null: nothing hidden). */
    val filterHint: FilterHint? = null,
    /** The "Play from" sheet Resume opened for a book on several servers; null when closed. */
    val sourceSheet: SourceSheetUi? = null,
    /** The merging inputs (null without merging), for Resume's choice of copy. */
    val mergeContext: MergeContext? = null,
    /** The person's favourites under the filters, by title; empty hides the shelf. */
    val favourites: List<BrowseItem> = emptyList(),
    /** The stored favourites (by book id), for the heart on the tiles. */
    val favouriteIds: Set<String> = emptySet(),
    /** Up next in queue order (never filtered: it is the person's own list); empty hides the shelf. */
    val upNext: List<BrowseItem> = emptyList(),
    /** The "Next in your series" shelf: a missing book of each started series (the missing-books setting is on); empty hides it. */
    val nextToGet: List<NextToGet> = emptyList(),
    /** The Audible store the shelf's links open. */
    val audibleStore: AudibleStore = AudibleStore.US,
    /** The year of the recap card on top of Home (December on, not dismissed); null hides it. */
    val recapYear: Int? = null,
) {
    /** Whether this book cannot play now (offline or Downloaded only, and not on the phone). */
    fun dimmed(item: BrowseItem): Boolean = isDimmed(item.downloadState, online, downloadedOnly)
}

class HomeViewModel(
    books: BookRepository,
    servers: ServerRepository,
    downloads: DownloadStates,
    private val queryStore: BrowseQueryStore,
    connectivity: ConnectivityMonitor,
    private val settings: AppSettings,
    syncCoordinator: LibrarySyncCoordinator,
    private val starter: PlaybackStarter,
    dispatcher: CoroutineDispatcher,
    merging: SourceMerging = SourceMerging.None,
    favourites: FavouritesRepository = NoFavourites,
    upNext: UpNextRepository = NoUpNext,
    /** The series the person took off the Continue Series shelf (this phone only). */
    private val hiddenSeries: HiddenSeriesRepository = NoHiddenSeries,
    /** The series the person hid from the Next in your series shelf (this phone only; its own list). */
    private val hiddenNextToGet: HiddenSeriesRepository = NoHiddenSeries,
    /** The app's one merged library (one merge shared by every reader); without Koin (tests) a private one. */
    private val library: MergedLibrary = MergedLibrary(books, downloads, merging),
    /** The saved lists of each series' known books (see `SeriesCatalogLookup`). */
    catalog: SeriesCatalogRepository = NoSeriesCatalog,
    /** Fills the saved lists of the started series in the background (null in tests). */
    private val lookup: SeriesCatalogLookup? = null,
    /** The listening log, its clock and zone: the recap card needs them (null in tests that do not look at it). */
    log: ListeningLog? = null,
    clock: ListeningClock? = null,
    zone: DayZone = DayZone.UTC,
) : ViewModel() {

    private class Local(val starting: Boolean = false, val error: String? = null)

    private val local = MutableStateFlow(Local())
    private val sheetOpen = MutableStateFlow(false)
    // What runs once the copy picked in the sheet has started (opening the player).
    private var afterSheetStart: () -> Unit = {}

    /** The missing-books inputs: the setting, the store, and the saved lists by series key. */
    private class Missing(val on: Boolean, val store: AudibleStore, val known: Map<String, List<KnownBook>>, val hidden: Map<String, Long>)

    private class Extras(val local: Local, val context: MergeContext?, val sheetOpen: Boolean, val missing: Missing, val recapYear: Int?)

    // shortcut: worked out when the log or the dismissal changes, not at midnight; the card shows from the next change after 1 December.
    private val recapYear: Flow<Int?> = if (log == null || clock == null) flowOf(null) else
        combine(log.observeLog(), log.observeImportedDays(), settings.recapDismissedYear) { entries, days, dismissed ->
            val today = epochDayOf(clock.nowMs(), zone)
            val years = recapYears(StatsInput(entries, days, emptyList(), emptyList(), 0L, today, zone)).toSet()
            homeRecapYear(today, dismissed) { it in years }
        }.distinctUntilChanged()

    private val missing = combine(settings.missingBooksLookup, settings.audibleStore, catalog.lists, hiddenNextToGet.hidden) { on, store, lists, hidden ->
        Missing(on, store, lists.mapValues { it.value.books }, hidden)
    }

    /** The person's own lists and the saved filter: what the shelves are cut from. */
    private class Shelves(
        val query: BrowseQuery,
        val favouriteIds: Set<String>,
        val queue: List<String>,
        val hidden: Map<String, Long>,
    )

    init {
        // Once per visit, with the setting on: refresh the saved lists of the few series played most recently (each is asked
        // at most weekly, see SeriesCatalogLookup), so the Next in your series shelf has something to show.
        if (lookup != null) viewModelScope.launch {
            if (!settings.missingBooksLookup.first()) return@launch
            val items = library.items.first { it.isNotEmpty() }
            startedSeries(items).take(MAX_SERIES_PER_VISIT).forEach { lookup.refreshIfStale(it.serverId, it.seriesKey, it.title, it.author) }
        }
    }

    val uiState: StateFlow<HomeUiState> = combine(
        library.items,
        servers.observeAll(),
        combine(queryStore.settledQuery, favourites.favouriteIds, upNext.queue, hiddenSeries.hidden, ::Shelves),
        combine(connectivity.isOnline, settings.downloadedOnly, syncCoordinator.state) { online, downloadedOnly, sync ->
            Triple(online, downloadedOnly, sync.isSyncing)
        },
        combine(local, merging.context, sheetOpen, missing, recapYear) { local, context, open, missing, recap -> Extras(local, context, open, missing, recap) }
    ) { items, serverList, shelves, (online, downloadedOnly, syncing), extras ->
        val rawQuery = shelves.query
        val favouriteIds = shelves.favouriteIds
        val queue = shelves.queue
        val local = extras.local
        val context = extras.context
        val query = pruneServerFilter(rawQuery, serverList.mapTo(mutableSetOf()) { it.id })
        // The card and the series shelf come from every book, so a saved filter never hides them.
        val resume = resumeCandidate(items)
        // The entry's id: the card resumes one copy, but the shelves list the entry.
        val resumeId = resume?.entry?.book?.id
        val entry = resume?.entry?.takeIf { it.isMerged }
        // The sheet marks the copy played last; the position is the same in every copy (progress is mirrored).
        val sheet = if (extras.sheetOpen && entry != null && context != null) {
            val names = serverDisplayNames(serverList)
            SourceSheetUi(
                SourceAction.PLAY,
                sourceOptions(entry, context.onlineServerIds, context.deviceOnline)
                    .map { sourceRow(it, names, lastPlayedId = entry.progress?.bookId) },
            )
        } else null
        HomeUiState(
            resume = resume,
            continueSeries = continueSeries(items, excludeBookId = resumeId, hidden = shelves.hidden),
            playError = local.error,
            starting = local.starting,
            inProgress = inProgressShelf(items, query, favouriteIds).filter { it.book.id != resumeId },
            recentlyAdded = recentlyAddedShelf(items, query, favouriteIds),
            favourites = favouritesShelf(applyQuery(items, query, favouriteIds), favouriteIds),
            favouriteIds = favouriteIds,
            upNext = resolveUpNext(queue, items).entries.map { it.entry },
            nextToGet = if (extras.missing.on) nextToGet(items, extras.missing.known, extras.missing.hidden) else emptyList(),
            audibleStore = extras.missing.store,
            recapYear = extras.recapYear,
            hasServers = serverList.isNotEmpty(),
            isLoading = false,
            hasBooks = items.isNotEmpty(),
            downloadedFilterOn = chipFor(query) == FilterChip.DOWNLOADED && query.serverIds.isEmpty(),
            online = online,
            downloadedOnly = downloadedOnly,
            isSyncing = syncing,
            filterHint = filterHintFor(query),
            sourceSheet = sheet,
            mergeContext = context,
        )
    }.flowOn(dispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /** Closes the recap card for its year (it shows again next December). */
    fun dismissRecap() {
        val year = uiState.value.recapYear ?: return
        viewModelScope.launch { settings.setRecapDismissedYear(year) }
    }

    /**
     * "Remove from Continue Series": the series of the shelf tile [bookId] stays off the shelf until something in it is
     * played or marked later. Returns what was stored (for [undoRemoval]), or null when [bookId] is not a tile now or
     * the store failed; nothing else changes (no progress, no server).
     */
    suspend fun removeFromContinue(bookId: String): SeriesRemoval? {
        val removal = continueSeriesRemoval(library.items.first(), bookId) ?: return null
        return try {
            hiddenSeries.hide(removal.key, removal.playedAtMs)
            removal
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * "Hide from Next in your series": the series of the tile [key] stays off that shelf until something in it is played or
     * marked later. Returns what was stored (for [undoHideNextToGet]), or null when [key] is not a tile now or the store failed.
     */
    suspend fun hideNextToGet(key: String): SeriesRemoval? {
        val tile = uiState.value.nextToGet.firstOrNull { it.key == key } ?: return null
        return try {
            hiddenNextToGet.hide(tile.key, tile.playedAtMs)
            SeriesRemoval(tile.key, tile.seriesTitle, tile.playedAtMs)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Undo of [hideNextToGet]. */
    suspend fun undoHideNextToGet(removal: SeriesRemoval) {
        try {
            hiddenNextToGet.unhide(removal.key)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // It stays hidden until it is played again.
        }
    }

    /** Undo of [removeFromContinue]: the series shows again if it is on the shelf by its rule. */
    suspend fun undoRemoval(removal: SeriesRemoval) {
        try {
            hiddenSeries.unhide(removal.key)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // It stays hidden until it is played again.
        }
    }

    /**
     * Resume on the card for [book]. A book on one server starts at once. A book on several servers follows the Play
     * rule of the details page: a downloaded copy starts at once, else the "Play from" choice's copy when it can play,
     * else the "Play from" sheet asks (with no copy able to play, the error says why). [onStarted] runs when playback
     * began, so the caller can open the player; a failure shows as [HomeUiState.playError] with a safe message.
     */
    fun resume(book: AudioBook, onStarted: () -> Unit = {}) {
        if (local.value.starting) return
        val state = uiState.value
        val entry = state.resume?.entry?.takeIf { it.isMerged && it.hasCopy(book.id) }
        val context = state.mergeContext
        if (entry == null || context == null) return start(book, onStarted)
        val chosen = chosenPlaySource(entry, context.playChoice, context.onlineServerIds)
        if (chosen != null) return start(chosen.book, onStarted)
        val options = sourceOptions(entry, context.onlineServerIds, context.deviceOnline)
        if (options.none { it.playable }) {
            local.value = Local(error = noCopyText(options.firstNotNullOfOrNull { it.unavailableReason }))
            return
        }
        afterSheetStart = onStarted
        sheetOpen.value = true
    }

    /** A row of the "Play from" sheet was chosen: that copy starts where the book was left. */
    fun onSourceChosen(copyId: String) {
        val sheet = uiState.value.sourceSheet ?: return
        val row = sheet.rows.firstOrNull { it.bookId == copyId } ?: return
        if (!row.enabled || local.value.starting) return
        val copy = uiState.value.resume?.entry?.allSources?.firstOrNull { it.book.id == copyId } ?: return
        sheetOpen.value = false
        start(copy.book, afterSheetStart)
    }

    fun onSourceSheetDismissed() {
        sheetOpen.value = false
    }

    private fun start(book: AudioBook, onStarted: () -> Unit) {
        local.value = Local(starting = true)
        viewModelScope.launch {
            val result = try {
                starter.start(book, null)
            } catch (e: CancellationException) {
                local.value = Local()
                throw e
            }
            local.value = result.fold(
                onSuccess = { Local() },
                onFailure = { Local(error = it.message ?: PlaybackStartException.DEFAULT_MESSAGE) }
            )
            if (result.isSuccess) onStarted()
        }
    }

    /** Turns every filter off, the sort stays (the hint's button). */
    fun onFiltersCleared() = queryStore.update(::withoutFilters)

    fun dismissError() {
        if (!local.value.starting) local.value = Local()
    }

    private companion object {
        const val RECENT_LIMIT = 20

        /** Series asked about when Home opens; the rest wait for a later visit or the series page. */
        const val MAX_SERIES_PER_VISIT = 5

        // The user's filters apply; the shelves keep their own order whatever the Library sort is.
        fun inProgressShelf(items: List<BrowseItem>, query: BrowseQuery, favouriteIds: Set<String>) =
            applyQuery(items, query.copy(sort = BrowseSort.RECENTLY_PLAYED), favouriteIds)
                .filter { item -> item.progress.let { it != null && it.positionMs > 0 && !it.isFinished } }

        fun recentlyAddedShelf(items: List<BrowseItem>, query: BrowseQuery, favouriteIds: Set<String>) =
            applyQuery(items, query.copy(sort = BrowseSort.RECENTLY_ADDED), favouriteIds).take(RECENT_LIMIT)
    }
}
