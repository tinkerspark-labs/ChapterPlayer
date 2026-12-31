package com.chapterplayer.ui.details

import com.chapterplayer.data.series.SeriesCorrector
import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.connectivity.ConnectivityMonitor
import com.chapterplayer.data.downloads.DownloadController
import com.chapterplayer.data.downloads.DownloadOverview
import com.chapterplayer.data.permissions.NotificationPermission
import com.chapterplayer.data.playback.PlaybackController
import com.chapterplayer.data.PlatformFeatures
import com.chapterplayer.data.playback.PlaybackStartException
import com.chapterplayer.data.playback.PlaybackStarter
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.merge.BookMergeRepository
import com.chapterplayer.data.merge.SourceMerging
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.browse.SeriesShelf
import com.chapterplayer.domain.browse.chosenPlaySource
import com.chapterplayer.domain.browse.entryContaining
import com.chapterplayer.domain.browse.rankedMergeCandidates
import com.chapterplayer.domain.browse.BookLinks
import com.chapterplayer.domain.browse.bookLinks
import com.chapterplayer.domain.browse.seriesNeighbours
import com.chapterplayer.domain.playback.isFinishedAt
import com.chapterplayer.data.favourites.FavouritesRepository
import com.chapterplayer.data.upnext.UpNextRepository
import com.chapterplayer.data.merge.MergedLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import com.chapterplayer.domain.browse.member
import com.chapterplayer.domain.browse.serverDisplayNames
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * What a book's controls show and do (play, download, favourite, mark, Up next), for the view model that owns it.
 * Split out of [BookDetailsViewModel] (review R13). The owner passes in its scope, the server details and the tab it
 * shows, and the two ways to tell the person a result.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class BookControls(
    private val scope: CoroutineScope,
    private val bookId: String,
    private val books: BookRepository,
    private val controller: PlaybackController,
    private val starter: PlaybackStarter,
    connectivity: ConnectivityMonitor,
    settings: AppSettings,
    dispatcher: CoroutineDispatcher,
    overview: DownloadOverview,
    downloadController: DownloadController,
    notifications: NotificationPermission,
    merging: SourceMerging,
    private val merges: BookMergeRepository?,
    servers: ServerRepository?,
    private val features: PlatformFeatures,
    favourites: FavouritesRepository,
    upNext: UpNextRepository,
    library: MergedLibrary,
    private val live: StateFlow<LiveDetails>,
    private val selectedTab: StateFlow<DetailsTab>,
    private val report: (String) -> Unit,
    announce: (String) -> Unit,
    private val corrector: SeriesCorrector? = null,
) {

    private val local = MutableStateFlow(BookLocal())
    private val confirmingRemove = MutableStateFlow<String?>(null)

    // Series and links come from every book of the library, never from the filtered lists.
    private val whole = library.items.map { all ->
        // This page shows its own copy, also when the list shows a merged book as another server's copy.
        val entry = entryContaining(all, bookId)
        val item = entry?.allSources?.firstOrNull { it.book.id == bookId }
        val book = item?.book
        if (book == null) BookWhole(null, emptyList(), BookLinks(null, emptyList(), emptyList()))
        else BookWhole(book, seriesNeighbours(all, book), bookLinks(all, book), item.downloadState, entry, all)
    }.flowOn(dispatcher)

    val sourceSheet = MutableStateFlow<SourceAction?>(null)
    private val copySizes = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val sheetAndSizes = combine(sourceSheet, copySizes) { sheet, sizes -> sheet to sizes }
    val mergeQuery = MutableStateFlow<String?>(null)
    val notice = MutableStateFlow<String?>(null)
    // Servers with the same or no name are told apart ("Home (books.example)", "Home #2").
    private val serverNames = servers?.observeAll()?.map(::serverDisplayNames) ?: flowOf(emptyMap())

    // The "Merge with" list is worked out off the main thread, only when the search or the library changes.
    private val mergeSheet = combine(whole, mergeQuery, serverNames, merging.context) { w, query, names, context ->
        val entry = w.entry
        if (query == null || context == null || entry == null) null
        else MergeSheetUi(query, rankedMergeCandidates(w.all, entry, query).map { candidateRow(it.entry, names, it.note) })
    }.distinctUntilChanged().flowOn(dispatcher)

    private val extras = combine(merging.context, serverNames, sheetAndSizes, mergeSheet, notice) { context, names, sheetSizes, merge, text ->
        BookExtras(context, names, sheetSizes.first, merge, text, sheetSizes.second)
    }

    /*
     * Every copy that has a download row, this page's copy first: the first is the main download control, the others
     * get a control each (a merged book can have a copy on the phone and another one on its way). With none, the main
     * control is this page's Download (a merged book picks its copy when Download is tapped).
     */
    private val downloadRowsOfCopies = whole
        .map { w -> w.entry?.let(::downloadableMembers)?.map { it.book.id }.orEmpty() }
        .distinctUntilChanged()
        .flatMapLatest { copyIds ->
            val ids = (listOf(bookId) + copyIds).distinct()
            combine(ids.map { id -> overview.observeBook(id).map { row -> id to row } }) { rows ->
                rows.mapNotNull { (id, row) -> row?.let { id to it } }
            }
        }

    private val downloadRow = combine(downloadRowsOfCopies, confirmingRemove) { rows, confirming -> rows to confirming }

    private val env = combine(
        controller.state, local, connectivity.isOnline, settings.downloadedOnly, downloadRow
    ) { player, local, online, downloadedOnly, download ->
        BookEnv(player, local, online, downloadedOnly, download.first, download.second)
    }

    private val wholeAndExtras = combine(whole, extras, combine(favourites.favouriteIds, upNext.queue, ::BookMarks)) { w, x, m -> Triple(w, x, m) }

    /** This book's own copy and the list entry it belongs to, as the library changes. */
    val ownBook: Flow<AudioBook?> = whole.map { it.book }
    val entry: Flow<BrowseItem?> = whole.map { it.entry }

    val lists = ListHandlers(scope, bookId, books, favourites, upNext, controller, { uiState.value }, report, announce, corrector)
    val downloads = DownloadHandlers(
        scope, bookId, books, downloadController, notifications, { uiState.value }, sourceSheet, copySizes, confirmingRemove, report,
    )

    /** Whether any copy of this book carries a series correction (the dialog then offers the server's). */
    val seriesCorrected: Flow<Boolean> = combine(whole, corrector?.corrected ?: flowOf(emptyMap())) { w, fixes ->
        (w.entry?.allSources?.map { it.book.id } ?: listOf(bookId)).any { it in fixes }
    }

    val seriesShelf: Flow<SeriesShelf> = whole.map { SeriesShelf(it.all, it.entry) }

    val uiState: StateFlow<BookDetailsUiState> = combine(
        wholeAndExtras, books.observeProgress(bookId), live, selectedTab, env
    ) { (whole, extras, marks), progress, live, tab, env ->
        bookDetailsState(bookId, features, merges != null, whole, extras, marks, progress, live, tab, env)
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), BookDetailsUiState())

    init {
        // When the player error goes away, a dismissal is forgotten so the same text can show again.
        scope.launch {
            controller.state.map { it.error }.distinctUntilChanged().collect { error ->
                val now = local.value
                if (error == null && now.dismissedPlayerError != null) local.value = BookLocal(now.starting, now.error)
            }
        }
    }

    /** The play control: starts, pauses or resumes this book. */
    fun onResumeClicked() {
        if (local.value.starting) return
        val state = uiState.value
        val book = state.book ?: return
        when (state.playback) {
            DetailsPlayback.STARTING -> Unit
            DetailsPlayback.PLAYING -> controller.pause()
            DetailsPlayback.PAUSED -> {
                if (!state.canPlay) return
                local.value = BookLocal()
                // A book that played to its end starts again from the beginning of the whole book (only this
                // page's copy: another copy's position is not measured against this book's length).
                if (state.playingFrom == null && (state.finished || isFinishedAt(state.currentPositionMs, book.durationMs))) controller.seekTo(0L)
                controller.play()
            }
            DetailsPlayback.NOT_PLAYING -> if (state.canPlay) playChosenCopy(state, book)
        }
    }

    // A merged book plays a downloaded copy, else the copy the "Play from" choice picks, or asks with the source sheet.
    private fun playChosenCopy(state: BookDetailsUiState, book: AudioBook) {
        val entry = state.entry
        val context = state.mergeContext
        if (entry == null || context == null) return start(book, state.resumePositionMs)
        val chosen = chosenPlaySource(entry, context.playChoice, context.onlineServerIds)
        when {
            chosen != null -> playCopy(state, chosen.book.id)
            // No copy can play: say why instead of a sheet of greyed rows.
            state.sources.none { it.enabled } -> noCopyText(state).let { text ->
                local.value = BookLocal(error = text)
                report(text)
            }
            else -> sourceSheet.value = SourceAction.PLAY
        }
    }

    private fun noCopyText(state: BookDetailsUiState): String = noCopyText(state.sources.firstNotNullOfOrNull { it.reason })

    /*
     * A chapter tap with nothing playing: this page's chapters, started in the copy Play would pick, else
     * this page's copy, else any copy that can play (the copies' lengths agree within 2%).
     */
    private fun startAtChapter(state: BookDetailsUiState, book: AudioBook, startMs: Long) {
        val entry = state.entry
        val context = state.mergeContext
        if (entry == null || context == null) return start(book, startMs)
        val usable = state.sources.filter { it.enabled }.map { it.bookId }
        val target = chosenPlaySource(entry, context.playChoice, context.onlineServerIds)
            ?: entry.member(bookId)?.takeIf { it.book.id in usable }
            ?: entry.sources.firstOrNull { it.book.id in usable }
        if (target == null) local.value = BookLocal(error = noCopyText(state)) else start(target.book, startMs)
    }

    private fun playCopy(state: BookDetailsUiState, copyId: String) {
        val book = state.book ?: return
        if (copyId == bookId) return start(book, state.resumePositionMs)
        val copy = state.entry?.allSources?.firstOrNull { it.book.id == copyId } ?: return
        // Another copy starts where this phone left off in that copy (progress is not mirrored between copies yet).
        start(copy.book, null)
    }

    /** A row of the source sheet was chosen. */
    fun onSourceChosen(copyId: String) {
        val state = uiState.value
        val sheet = state.sourceSheet ?: return
        val row = sheet.rows.firstOrNull { it.bookId == copyId } ?: return
        if (!row.enabled) return
        sourceSheet.value = null
        when (sheet.action) {
            SourceAction.PLAY -> if (!local.value.starting) playCopy(state, copyId)
            // A paused or failed download of that copy goes on where it stopped.
            SourceAction.DOWNLOAD -> downloads.downloadCopy(copyId, row.resumes)
        }
    }

    fun onSourceSheetDismissed() {
        sourceSheet.value = null
    }

    /** Jumps to a chapter of the loaded book, or starts the book at that chapter. */
    fun onChapterClicked(index: Int) {
        if (local.value.starting) return
        val state = uiState.value
        val book = state.book ?: return
        val row = state.chapters.getOrNull(index) ?: return
        if (!chapterTapsEnabled(state.playback, state.canPlay) || state.playingFrom != null) return
        when (state.playback) {
            DetailsPlayback.PLAYING, DetailsPlayback.PAUSED -> controller.seekTo(row.startMs)
            DetailsPlayback.NOT_PLAYING -> startAtChapter(state, book, row.startMs)
            DetailsPlayback.STARTING -> Unit
        }
    }

    fun dismissPlayError() {
        if (local.value.starting) return
        // A start failure is cleared; a player error is remembered as dismissed.
        val playerError = uiState.value.playError.takeIf { local.value.error == null }
        local.value = BookLocal(dismissedPlayerError = playerError)
    }

    // `starting` is set before the coroutine runs, so a second tap cannot start a second load.
    private fun start(book: AudioBook, startMs: Long?) {
        local.value = BookLocal(starting = true)
        scope.launch {
            local.value = try {
                starter.start(book, startMs).fold(
                    onSuccess = { BookLocal() },
                    onFailure = { error ->
                        val text = error.message ?: PlaybackStartException.DEFAULT_MESSAGE
                        report(text)
                        BookLocal(error = text)
                    }
                )
            } catch (e: CancellationException) {
                local.value = BookLocal()
                throw e
            }
        }
    }
}
