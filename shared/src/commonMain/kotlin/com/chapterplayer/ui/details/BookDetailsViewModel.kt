package com.chapterplayer.ui.details

import com.chapterplayer.data.series.SeriesCorrector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chapterplayer.data.DownloadStates
import com.chapterplayer.data.auth.SignInRequiredException
import com.chapterplayer.data.connectivity.ConnectivityMonitor
import com.chapterplayer.data.downloads.DownloadController
import com.chapterplayer.data.downloads.DownloadOverview
import com.chapterplayer.data.permissions.NotificationPermission
import com.chapterplayer.data.model.BookDetails
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.playback.PlaybackController
import com.chapterplayer.data.PlatformFeatures
import com.chapterplayer.data.playback.PlaybackStarter
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.merge.BookMergeRepository
import com.chapterplayer.data.merge.SourceMerging
import com.chapterplayer.domain.browse.mergedDescription
import com.chapterplayer.data.favourites.FavouritesRepository
import com.chapterplayer.data.favourites.NoFavourites
import com.chapterplayer.data.upnext.NoUpNext
import com.chapterplayer.data.upnext.UpNextRepository
import com.chapterplayer.data.merge.MergedLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import com.chapterplayer.domain.browse.member
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** One book's details: the cached chapters at once, the live chapters and description when the server answers. */
@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailsViewModel(
    private val bookId: String,
    private val books: BookRepository,
    downloads: DownloadStates,
    private val controller: PlaybackController,
    private val starter: PlaybackStarter,
    connectivity: ConnectivityMonitor,
    settings: AppSettings,
    dispatcher: CoroutineDispatcher,
    overview: DownloadOverview,
    private val downloadController: DownloadController,
    private val notifications: NotificationPermission,
    merging: SourceMerging = SourceMerging.None,
    private val merges: BookMergeRepository? = null,
    servers: ServerRepository? = null,
    /** Without playback (iOS until Stage 5 step 4) Play is off with the reason; without downloads, Download is. */
    private val features: PlatformFeatures = PlatformFeatures.Full,
    private val favourites: FavouritesRepository = NoFavourites,
    /** Up next: Play next and Add to Up next. */
    private val upNext: UpNextRepository = NoUpNext,
    /** The other copies' descriptions, kept for the app session (one per app through Koin). */
    private val copyDescriptions: CopyDescriptions = CopyDescriptions(),
    /** The app's one merged library (one merge shared by every reader); without Koin (tests) a private one. */
    private val library: MergedLibrary = MergedLibrary(books, downloads, merging),
    corrector: SeriesCorrector? = null,
) : ViewModel() {

    private val live = MutableStateFlow(LiveDetails())
    private val selectedTab = MutableStateFlow(DetailsTab.CHAPTERS)
    private var loadJob: Job? = null
    private var descriptionJob: Job? = null

    private val _message = MutableStateFlow<String?>(null)

    private val controls = BookControls(
        viewModelScope, bookId, books, controller, starter, connectivity, settings, dispatcher, overview,
        downloadController, notifications, merging, merges, servers, features, favourites, upNext, library,
        live, selectedTab,
        // The page shows results in its own controls; only the long-press menu reports them ([BookActionsViewModel]).
        report = {}, announce = ::announce, corrector = corrector,
    )

    val uiState: StateFlow<BookDetailsUiState> = controls.uiState

    /** The result of an Up next action, for a snackbar; see [onMessageShown]. */
    val message: StateFlow<String?> = _message

    private val mergeActions = MergeHandlers(
        viewModelScope, bookId, merges, { uiState.value }, controls.entry, controls.mergeQuery, controls.notice,
    )

    init {
        loadJob = viewModelScope.launch { fetchIfCached() }
    }

    /** The play control: starts, pauses or resumes this book. */
    fun onResumeClicked() = controls.onResumeClicked()

    /** A row of the source sheet was chosen. */
    fun onSourceChosen(copyId: String) = controls.onSourceChosen(copyId)
    fun onSourceSheetDismissed() = controls.onSourceSheetDismissed()

    /** Jumps to a chapter of the loaded book, or starts the book at that chapter. */
    fun onChapterClicked(index: Int) = controls.onChapterClicked(index)
    fun dismissPlayError() = controls.dismissPlayError()

    /** "Not the same book": this copy leaves the merged book, for good. */
    fun onNotSameBookClicked() = mergeActions.onNotSameBookClicked()

    /** "Merge with": opens the search list of the other books. */
    fun onMergeWithClicked() = mergeActions.onMergeWithClicked()

    fun onMergeQueryChanged(text: String) = mergeActions.onMergeQueryChanged(text)
    fun onMergeSheetDismissed() = mergeActions.onMergeSheetDismissed()
    fun onMergeCandidateChosen(otherId: String) = mergeActions.onMergeCandidateChosen(otherId)
    fun onNoticeDismissed() = mergeActions.onNoticeDismissed()

    /** Download, or Try again after a failure. Notifications are asked for first (once); the download starts whatever the answer. */
    fun onDownloadClicked() = controls.downloads.onDownloadClicked()

    /** "Download another copy" next to a finished download: the sheet, with the copy on the phone shown as downloaded. */
    fun onDownloadAnotherCopyClicked() = controls.downloads.onDownloadAnotherCopyClicked()

    fun onPauseDownloadClicked() = controls.downloads.onPauseDownloadClicked()
    fun onResumeDownloadClicked() = controls.downloads.onResumeDownloadClicked()
    fun onCancelDownloadClicked() = controls.downloads.onCancelDownloadClicked()
    fun onRemoveDownloadClicked() = controls.downloads.onRemoveDownloadClicked()

    /** Pause on the control of copy [id]. */
    fun onCopyPauseClicked(id: String) = controls.downloads.onCopyPauseClicked(id)

    fun onCopyResumeClicked(id: String) = controls.downloads.onCopyResumeClicked(id)

    /** Try again on the failed download of another copy (the main control's is [onDownloadClicked]). */
    fun onCopyRetryClicked(id: String) = controls.downloads.onCopyRetryClicked(id)

    /** Stops a download of copy [id] that has not finished and deletes what it fetched. */
    fun onCopyCancelClicked(id: String) = controls.downloads.onCopyCancelClicked(id)

    /** "Remove download" on the finished download of copy [id]: asks first, then removes that copy only. */
    fun onCopyRemoveClicked(id: String) = controls.downloads.onCopyRemoveClicked(id)

    fun onRemoveDownloadConfirmed() = controls.downloads.onRemoveDownloadConfirmed()

    fun onRemoveDownloadDismissed() = controls.downloads.onRemoveDownloadDismissed()

    val seriesCorrected = controls.seriesCorrected
    val seriesShelf = controls.seriesShelf
    fun onSeriesMerge(name: String, number: String, otherIds: List<String>) = controls.lists.onSeriesMerge(name, number, otherIds, ::retry)

    // The page's series line comes from the server's details, so it is read again.
    fun onSeriesSave(name: String, number: String) = controls.lists.onSeriesSave(name, number, ::retry)
    fun onSeriesReset() = controls.lists.onSeriesReset(::retry)

    /** The heart: marks the book (every copy of a merged book) as a favourite, or unmarks every copy when any is one. */
    fun onFavouriteClicked() = controls.lists.onFavouriteClicked()

    /** Mark as finished / not finished, as the player's menu does it (the result is reported for a snackbar). */
    fun onMarkClicked() = controls.lists.onMarkClicked()

    /** "Play next" ([front]) or "Add to Up next": queues the whole entry; the book in the player is never queued. */
    fun onUpNextClicked(front: Boolean) = controls.lists.onUpNextClicked(front)

    /** "Remove from Up next": every row of the entry leaves the queue. */
    fun onRemoveFromUpNextClicked() = controls.lists.onRemoveFromUpNextClicked()

    fun onMessageShown() {
        _message.value = null
    }

    // Up next has no control of its own that shows the result, so the page gets the snackbar too.
    private fun announce(text: String) {
        _message.value = text
    }

    fun selectTab(tab: DetailsTab) {
        selectedTab.value = tab
    }

    fun retry() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch { fetchIfCached() }
    }

    // An unknown or deleted book never asks the server.
    private suspend fun fetchIfCached() {
        // The library lookup already runs on the injected dispatcher, so the lookup stays off the main thread.
        if (controls.ownBook.first() != null) fetch()
    }

    private suspend fun fetch() {
        live.value = LiveDetails(live.value.details, loading = true, error = null)
        val result = try {
            books.loadDetails(bookId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        live.value = result.fold(
            onSuccess = { LiveDetails(it ?: live.value.details) },
            onFailure = { LiveDetails(live.value.details, error = errorText(it)) }
        )
        // Outside the load job: Retry and this page's own details never wait for the other copies' servers.
        result.getOrNull()?.let { details ->
            descriptionJob?.cancel()
            descriptionJob = viewModelScope.launch { preferAbsDescription(details) }
        }
    }

    /**
     * A book several servers have shows an Audiobookshelf copy's description when this page's copy is not one with a
     * description ([mergedDescription]); the other copies' details are asked for after this page's, best effort, at the
     * same time (a few at once) and only once per app session ([CopyDescriptions]).
     */
    private suspend fun preferAbsDescription(details: BookDetails) {
        val entry = controls.entry.first()?.takeIf { it.isMerged } ?: return
        val own = entry.member(bookId) ?: return
        val ownIsAbs = own.book.source == ServerSource.ABS
        if (ownIsAbs && !details.description.isNullOrBlank()) return
        val absIds = entry.allSources.filter { it.book.source == ServerSource.ABS && it.book.id != bookId }.map { it.book.id }
        if (absIds.isEmpty()) return
        val absDescriptions = copyDescriptions.descriptionsOf(absIds) { id ->
            // No details at all (the server did not say) is not an answer to keep.
            books.loadDetails(id).mapCatching { details -> checkNotNull(details) { "no details" }.description }
        }
        val chosen = mergedDescription(details.description, ownIsAbs, absDescriptions)
        val current = live.value
        // Only while these details are still the ones shown (a retry may have replaced them).
        if (chosen != details.description && current.details === details) {
            live.value = LiveDetails(details.copy(description = chosen), current.loading, current.error)
        }
    }

    private fun errorText(error: Throwable) =
        if (error is SignInRequiredException) "Could not load details. Sign in to ${error.serverName} again in Settings."
        else "Could not load details. Showing what is saved."
}
