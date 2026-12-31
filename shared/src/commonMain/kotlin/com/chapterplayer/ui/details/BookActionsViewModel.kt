package com.chapterplayer.ui.details

import com.chapterplayer.data.series.SeriesCorrector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chapterplayer.data.DownloadStates
import com.chapterplayer.data.PlatformFeatures
import com.chapterplayer.data.connectivity.ConnectivityMonitor
import com.chapterplayer.data.downloads.DownloadController
import com.chapterplayer.data.downloads.DownloadOverview
import com.chapterplayer.data.favourites.FavouritesRepository
import com.chapterplayer.data.favourites.NoFavourites
import com.chapterplayer.data.merge.MergedLibrary
import com.chapterplayer.data.merge.SourceMerging
import com.chapterplayer.data.permissions.NotificationPermission
import com.chapterplayer.data.playback.PlaybackController
import com.chapterplayer.data.playback.PlaybackStarter
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.data.upnext.NoUpNext
import com.chapterplayer.data.upnext.UpNextRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The book long-press menu ([BookActionsHost]): the details page's controls ([BookControls]) without the page. Nothing
 * is fetched from the server, and the results of the actions are reported through [message] for a snackbar.
 */
class BookActionsViewModel(
    bookId: String,
    books: BookRepository,
    downloadStates: DownloadStates,
    controller: PlaybackController,
    starter: PlaybackStarter,
    connectivity: ConnectivityMonitor,
    settings: AppSettings,
    dispatcher: CoroutineDispatcher,
    overview: DownloadOverview,
    downloadController: DownloadController,
    notifications: NotificationPermission,
    merging: SourceMerging = SourceMerging.None,
    servers: ServerRepository? = null,
    features: PlatformFeatures = PlatformFeatures.Full,
    favourites: FavouritesRepository = NoFavourites,
    upNext: UpNextRepository = NoUpNext,
    library: MergedLibrary = MergedLibrary(books, downloadStates, merging),
    corrector: SeriesCorrector? = null,
) : ViewModel() {

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val controls = BookControls(
        viewModelScope, bookId, books, controller, starter, connectivity, settings, dispatcher, overview,
        downloadController, notifications, merging, merges = null, servers, features, favourites, upNext, library,
        // No server details and no tabs: the menu has neither.
        live = MutableStateFlow(LiveDetails()), selectedTab = MutableStateFlow(DetailsTab.CHAPTERS),
        report = ::report, announce = ::report, corrector = corrector,
    )

    val uiState: StateFlow<BookDetailsUiState> = controls.uiState

    /** Play / Resume / Pause (the Play rule of the page). True when it opened the "Play from" sheet. */
    fun onQuickPlay(): Boolean {
        // A sheet left from an earlier menu (it never showed) must not pass for one this tap opened.
        controls.sourceSheet.value = null
        controls.onResumeClicked()
        return controls.sourceSheet.value == SourceAction.PLAY
    }

    /** Download / Try again. True when it opened the "Download from" sheet. */
    fun onQuickDownload(): Boolean {
        controls.sourceSheet.value = null
        controls.downloads.onDownloadClicked()
        return controls.sourceSheet.value == SourceAction.DOWNLOAD
    }

    /** "Download another copy": the "Download from" sheet. True when it opened. */
    fun onQuickDownloadAnotherCopy(): Boolean {
        controls.sourceSheet.value = null
        controls.downloads.onDownloadAnotherCopyClicked()
        return controls.sourceSheet.value == SourceAction.DOWNLOAD
    }

    fun onSourceChosen(copyId: String) = controls.onSourceChosen(copyId)
    fun onSourceSheetDismissed() = controls.onSourceSheetDismissed()

    val seriesCorrected = controls.seriesCorrected
    val seriesShelf = controls.seriesShelf
    fun onSeriesMerge(name: String, number: String, otherIds: List<String>) = controls.lists.onSeriesMerge(name, number, otherIds)
    fun onSeriesSave(name: String, number: String) = controls.lists.onSeriesSave(name, number)
    fun onSeriesReset() = controls.lists.onSeriesReset()

    fun onFavouriteClicked() = controls.lists.onFavouriteClicked()
    fun onMarkClicked() = controls.lists.onMarkClicked()
    fun onUpNextClicked(front: Boolean) = controls.lists.onUpNextClicked(front)
    fun onRemoveFromUpNextClicked() = controls.lists.onRemoveFromUpNextClicked()

    fun onPauseDownloadClicked() = controls.downloads.onPauseDownloadClicked()
    fun onResumeDownloadClicked() = controls.downloads.onResumeDownloadClicked()
    fun onRemoveDownloadClicked() = controls.downloads.onRemoveDownloadClicked()
    fun onRemoveDownloadConfirmed() = controls.downloads.onRemoveDownloadConfirmed()
    fun onRemoveDownloadDismissed() = controls.downloads.onRemoveDownloadDismissed()
    fun onCopyPauseClicked(id: String) = controls.downloads.onCopyPauseClicked(id)
    fun onCopyResumeClicked(id: String) = controls.downloads.onCopyResumeClicked(id)
    fun onCopyRetryClicked(id: String) = controls.downloads.onCopyRetryClicked(id)
    fun onCopyRemoveClicked(id: String) = controls.downloads.onCopyRemoveClicked(id)

    fun onMessageShown() {
        _message.value = null
    }

    private fun report(text: String) {
        _message.value = text
    }
}
