package com.chapterplayer.data.downloads

import com.chapterplayer.data.connectivity.ConnectivityMonitor
import com.chapterplayer.data.diagnostics.ProblemLog
import com.chapterplayer.data.favourites.FavouritesRepository
import com.chapterplayer.data.merge.MergedLibrary
import com.chapterplayer.data.merge.SourceMerging
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.playback.PlaybackController
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.data.upnext.UpNextRepository
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.downloads.AutoDownloadNext
import com.chapterplayer.domain.downloads.AutoRemoveFinished
import com.chapterplayer.domain.downloads.DownloadStatus
import com.chapterplayer.domain.downloads.FinishedDownloads
import com.chapterplayer.domain.downloads.autoDownloadCopy
import com.chapterplayer.domain.downloads.finishedDownloadsToRemove
import com.chapterplayer.domain.downloads.nearEnd
import com.chapterplayer.domain.downloads.nextToDownload
import com.chapterplayer.domain.playback.upNextCanPlay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * Automatic downloads (Settings, Downloads and offline; both off until chosen).
 *
 * Fetching ahead: while the loaded book is at 90% (or ended) the next [AutoDownloadNext] books are queued, Up next first, else the
 * rest of the series. A book is handled once (stored by its id), so a download the person deletes is not fetched again. Where it
 * comes from follows the "Download from" choice, else the first copy whose server answers; Wi-Fi only, the storage limit and
 * the queue itself are the downloader's.
 *
 * Tidying up: finished books' downloads are removed as soon as the choice says (right away, or a week after last played), by
 * the same rule as "Remove finished downloads" ([finishedDownloadsToRemove]: never the book in the player, never the one Up next
 * starts next), and the favourites stay. A copy is only removed when the book was played after the download finished, so a
 * finished book downloaded again on purpose stays until it is played. It waits [settleMs] with the set of books that would
 * go unchanged first (so a sync that is still rewriting progress does not remove one by mistake), then decides from one
 * consistent snapshot. Playback progress alone does not restart the wait.
 */
@OptIn(FlowPreview::class)
class AutoDownloads(
    private val player: PlaybackController,
    private val library: MergedLibrary,
    private val upNext: UpNextRepository,
    private val controller: DownloadController,
    private val overview: DownloadOverview,
    private val favourites: FavouritesRepository,
    private val settings: AppSettings,
    private val merging: SourceMerging,
    private val connectivity: ConnectivityMonitor,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val settleMs: Long = SETTLE_MS,
    private val clockEveryMs: Long = CLOCK_EVERY_MS,
) {
    private var started = false

    /** Starts watching; calling it again does nothing. */
    fun start() {
        if (started) return
        started = true
        scope.launch { guarded { followLoadedBook() } }
        scope.launch { guarded { followFinishedBooks() } }
    }

    // -- Fetching ahead ------------------------------------------------------------------------

    private suspend fun followLoadedBook() {
        val nearing = player.state
            .map { s -> s.bookId?.takeIf { nearEnd(s.positionMs, s.durationMs, s.ended) } }
            .distinctUntilChanged()
        // Offline when the book nears its end: it is tried again when the network comes back. Turning the choice on while a book is already
        // past 90% fires too. A book handled before is skipped inside, so a repeated fire does nothing.
        combine(nearing, connectivity.isOnline, settings.autoDownloadNext) { id, online, next ->
            id.takeIf { online && next != AutoDownloadNext.OFF }
        }
            .distinctUntilChanged()
            .filterNotNull()
            .collect { id -> guarded { fetchNextAfter(id) } }
    }

    private suspend fun fetchNextAfter(bookId: String) {
        val count = settings.autoDownloadNext.first().count
        if (count == 0 || settings.autoDownloadHandled(bookId)) return
        val context = merging.context.first() ?: return
        if (context.onlineServerIds.isEmpty()) return
        val targets = nextToDownload(library.items.first(), bookId, upNext.queue.first(), count)
        var queued = 0
        var covered = 0
        for (entry in targets) {
            val copy = autoDownloadCopy(entry, context.downloadChoice, context.onlineServerIds)
            if (copy != null) {
                controller.enqueue(copy.book.id)
                queued++
            } else if (entry.allSources.any { it.downloadState != DownloadState.NOT_DOWNLOADED }) {
                covered++
            }
        }
        // Only when something was queued or was already on the phone: a library not loaded yet, or a server that does not answer,
        // leaves the book to be tried again.
        if (queued + covered > 0) settings.markAutoDownloadHandled(bookId)
        if (queued > 0) ProblemLog.add("auto download: $queued next book(s) queued")
    }

    // -- Removing finished downloads ---------------------------------------------------------------

    private class Inputs(
        val mode: AutoRemoveFinished,
        val items: List<BrowseItem>,
        val rows: List<DownloadRow>,
        val loaded: String?,
        val queue: List<String>,
    )

    /** What the wait is for: the books that would go now, the 6 h tick (a failed removal is tried again) and the network. */
    private data class Signal(val ids: List<String>, val tick: Long, val online: Boolean)

    // The same rule for the trigger and for the removal, so the trigger only fires for what the removal would act on.
    private fun wouldGo(
        afterMs: Long,
        items: List<BrowseItem>,
        rows: List<DownloadRow>,
        loaded: String?,
        queue: List<String>,
        favouriteIds: Set<String>,
        canPlay: (BrowseItem) -> Boolean,
    ): FinishedDownloads {
        val finishedRows = rows.filter { it.status == DownloadStatus.DONE }
        return finishedDownloadsToRemove(
            items = items,
            doneBytes = finishedRows.associate { it.bookId to maxOf(it.doneBytes, it.totalBytes) },
            loadedBookId = loaded,
            upNextQueue = queue,
            canPlay = canPlay,
            favouriteIds = favouriteIds,
            nowMs = nowMs(),
            minAgeMs = afterMs,
            downloadedAt = finishedRows.associate { it.bookId to it.updatedAt },
            playedAfterDownload = true,
        )
    }

    private suspend fun followFinishedBooks() {
        val rows = overview.observe().distinctUntilChanged()
        val loaded = player.state.map { it.bookId }.distinctUntilChanged()
        val books = combine(settings.autoRemoveFinished, library.items, rows, loaded, upNext.queue) { mode, items, r, id, queue ->
            Inputs(mode, items, r, id, queue)
        }
        // Time passes with nothing else changing ("a week after last played"), so a tick is an input too.
        val ticks: Flow<Long> = flow {
            var n = 0L
            while (true) {
                emit(n++)
                delay(clockEveryMs)
            }
        }
        // Progress is written every few seconds while a book plays and that changes the library each time, so waiting for the library
        // to be quiet would never end. The wait is for the set of books that would go to stay the same.
        combine(books, favourites.favouriteIds, ticks, connectivity.isOnline) { inputs, favs, tick, online ->
            val after = inputs.mode.afterMs ?: return@combine null
            val ids = wouldGo(after, inputs.items, inputs.rows, inputs.loaded, inputs.queue, favs) { true }.bookIds
            Signal(ids, tick, online).takeIf { ids.isNotEmpty() }
        }
            .filterNotNull()
            .distinctUntilChanged()
            .debounce(settleMs)
            .collect { guarded { removeFinishedNow() } }
    }

    // Decided from fresh values at the moment of removal, not from what the flows said before the wait.
    private class Snapshot(
        val rows: List<DownloadRow>,
        val items: List<BrowseItem>,
        val queue: List<String>,
        val favourites: Set<String>,
        val loaded: String?,
    )

    private suspend fun removeFinishedNow() {
        val after = settings.autoRemoveFinished.first().afterMs ?: return
        val context = merging.context.first()
        val online = connectivity.isOnline.first()
        val downloadedOnly = settings.downloadedOnly.first()
        // The lists are read together, so a favourite or a queue change cannot slip between the reads.
        val now = combine(
            overview.observe(), library.items, upNext.queue, favourites.favouriteIds, player.state.map { it.bookId },
        ) { rows, items, queue, favourites, loaded -> Snapshot(rows, items, queue, favourites, loaded) }.first()
        val pick = wouldGo(after, now.items, now.rows, now.loaded, now.queue, now.favourites) { member ->
            upNextCanPlay(member, online, downloadedOnly, context?.onlineServerIds)
        }
        var removed = 0
        for (id in pick.bookIds) {
            try {
                controller.remove(id)
                removed++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // This one stays; the next pass tries again.
            }
        }
        if (removed > 0) ProblemLog.add("auto remove: $removed finished download(s) removed")
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A failed pass is tried again at the next change; it never breaks playback or the screens.
        }
    }

    companion object {
        /** The library must stay unchanged this long before a finished download is removed. */
        const val SETTLE_MS = 30_000L

        /** How often the clock input fires, for "a week after last played" with nothing else changing. */
        const val CLOCK_EVERY_MS = 6L * 60 * 60 * 1000
    }
}
