package com.chapterplayer.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chapterplayer.data.DownloadStates
import com.chapterplayer.data.connectivity.ConnectivityMonitor
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.playback.upNextCanPlay
import kotlinx.coroutines.flow.onEach
import com.chapterplayer.data.downloads.DownloadController
import com.chapterplayer.data.downloads.DownloadOverview
import com.chapterplayer.data.merge.SourceMerging
import com.chapterplayer.data.playback.PlaybackController
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.data.upnext.NoUpNext
import com.chapterplayer.data.upnext.UpNextRepository
import com.chapterplayer.domain.downloads.DownloadStatus
import com.chapterplayer.domain.downloads.FinishedDownloads
import com.chapterplayer.domain.downloads.FinishedDownloadEntry
import com.chapterplayer.domain.downloads.finishedDownloadDetails
import com.chapterplayer.domain.downloads.finishedDownloadEntries
import com.chapterplayer.domain.downloads.formatBytes
import com.chapterplayer.domain.downloads.reviewOrder
import com.chapterplayer.domain.downloads.reviewRemoveLabel
import com.chapterplayer.domain.downloads.removeFinishedResult
import com.chapterplayer.domain.downloads.removeFinishedSummary
import com.chapterplayer.data.merge.MergedLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** One row of the review list: a book whose download would go, ticked or not. */
data class FinishedDownloadRow(
    val key: String,
    val title: String,
    /** "Author · last played 12 days ago". */
    val details: String,
    val size: String,
    val selected: Boolean,
)

/**
 * "Remove finished downloads": [summary] null hides the card (nothing qualifies); [rows] are the review list, each ticked or
 * not; [removeLabel] is the button's text for what is ticked; [removing] while the downloads go.
 */
data class FinishedDownloadsUi(
    val summary: String? = null,
    val rows: List<FinishedDownloadRow> = emptyList(),
    val selectedCount: Int = 0,
    val removeLabel: String = "Remove",
    val removing: Boolean = false,
)

/**
 * "Remove finished downloads" on the Downloads tab and in Settings, Downloads and offline (the card's [FinishedDownloadsUi.summary])
 * and its review list: which downloads of finished books would go (`finishedDownloadEntries`: never the book in the player or the
 * one Up next starts next), oldest play first, all ticked until the person unticks some. Removing takes only the ticked ones,
 * through [DownloadController.remove] for each copy, one after another, and gives one result [message].
 */
class FinishedDownloadsViewModel(
    books: BookRepository,
    downloads: DownloadStates,
    overview: DownloadOverview,
    private val controller: DownloadController,
    player: PlaybackController,
    dispatcher: CoroutineDispatcher,
    connectivity: ConnectivityMonitor,
    settings: AppSettings,
    merging: SourceMerging = SourceMerging.None,
    upNext: UpNextRepository = NoUpNext,
    /** The app's one merged library (one merge shared by every reader); without Koin (tests) a private one. */
    private val library: MergedLibrary = MergedLibrary(books, downloads, merging),
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : ViewModel() {

    /** What qualifies now, with the sizes of the finished downloads (by book id) for the freed figure. */
    private class Pick(val entries: List<FinishedDownloadEntry>, val sizes: Map<String, Long>)

    private val doneBytes = overview.observe()
        .map { rows -> rows.filter { it.status == DownloadStatus.DONE }.associate { it.bookId to maxOf(it.doneBytes, it.totalBytes) } }
        .distinctUntilChanged()

    private val loadedBookId = player.state.map { it.bookId }.distinctUntilChanged()

    // What decides whether a queued book can play now, as the Up next advancer sees it.
    private val playRule = combine(connectivity.isOnline, settings.downloadedOnly, merging.context) { online, downloadedOnly, context ->
        { member: BrowseItem -> upNextCanPlay(member, online, downloadedOnly, context?.onlineServerIds) }
    }

    // The latest pick while the card or the list is on screen (the flows run only then, like the other list view models).
    private val latest = MutableStateFlow(Pick(emptyList(), emptyMap()))

    // What the person unticked (by entry key): a book that newly qualifies starts ticked, and one that stops qualifying forgets its untick.
    private val unticked = MutableStateFlow<Set<String>>(emptySet())

    private val candidates = combine(
        library.items, doneBytes, loadedBookId, upNext.queue, playRule,
    ) { items, bytes, loaded, queue, canPlay ->
        Pick(reviewOrder(finishedDownloadEntries(items, bytes, loaded, queue, canPlay)), bytes)
    }.flowOn(dispatcher).onEach { pick ->
        latest.value = pick
        val keys = pick.entries.mapTo(HashSet()) { it.key }
        unticked.update { off -> if (keys.containsAll(off)) off else off.filterTo(HashSet()) { it in keys } }
    }

    private val removing = MutableStateFlow(false)
    private val _message = MutableStateFlow<String?>(null)

    /** The result of the removal, for a snackbar; see [onMessageShown]. */
    val message: StateFlow<String?> = _message

    val uiState: StateFlow<FinishedDownloadsUi> = combine(candidates, unticked, removing) { current, off, busy ->
        val entries = current.entries
        val ticked = entries.filter { it.key !in off }
        val now = nowMs()
        FinishedDownloadsUi(
            summary = removeFinishedSummary(FinishedDownloads(entries.flatMap { it.bookIds }, entries.sumOf { it.bytes })),
            rows = entries.map {
                FinishedDownloadRow(it.key, it.title, finishedDownloadDetails(it.author, it.lastPlayedAt, now), formatBytes(it.bytes), it.key !in off)
            },
            selectedCount = ticked.size,
            removeLabel = reviewRemoveLabel(ticked.size, ticked.sumOf { it.bytes }),
            removing = busy,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FinishedDownloadsUi())

    fun onToggle(key: String) {
        unticked.update { if (key in it) it - key else it + key }
    }

    fun onSelectAll() {
        unticked.value = emptySet()
    }

    fun onSelectNone() {
        unticked.value = latest.value.entries.map { it.key }.toSet()
    }

    /**
     * Removes the downloads of the books in [keys], the ones the person sees ticked at the tap: a book that qualified a moment
     * later is not in them, and one that stopped qualifying is skipped. It runs to the end even when the person leaves the page.
     */
    fun onRemoveSelected(keys: Set<String>) {
        if (removing.value) return
        val current = latest.value
        val ids = current.entries.filter { it.key in keys }.flatMap { it.bookIds }
        if (ids.isEmpty()) return
        removing.value = true
        viewModelScope.launch(NonCancellable) {
            var removed = 0
            var failed = 0
            var freed = 0L
            for (id in ids) {
                try {
                    controller.remove(id)
                    removed++
                    freed += current.sizes[id] ?: 0L
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed++
                }
            }
            removing.value = false
            _message.value = removeFinishedResult(removed, failed, freed)
        }
    }

    fun onMessageShown() {
        _message.value = null
    }
}
