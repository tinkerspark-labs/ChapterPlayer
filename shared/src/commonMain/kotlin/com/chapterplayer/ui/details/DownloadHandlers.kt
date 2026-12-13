package com.chapterplayer.ui.details

import com.chapterplayer.data.downloads.DownloadController
import com.chapterplayer.data.permissions.NotificationPermission
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.browse.chosenDownloadSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * What the Download control and the per-copy download controls do when tapped (start, retry, pause, resume, cancel, remove with a
 * question), for the details page and the long-press menu. Split out of [BookDetailsViewModel] (review R13); the view model
 * keeps the flows the screen state is built from and passes them in.
 */
internal class DownloadHandlers(
    private val scope: CoroutineScope,
    private val bookId: String,
    private val books: BookRepository,
    private val downloadController: DownloadController,
    private val notifications: NotificationPermission,
    /** The page's current state (the handlers read what the control shows). */
    private val state: () -> BookDetailsUiState,
    private val sourceSheet: MutableStateFlow<SourceAction?>,
    private val copySizes: MutableStateFlow<Map<String, Long>>,
    private val confirmingRemove: MutableStateFlow<String?>,
    /** Tells the person the result (the long-press menu's snackbar). */
    private val report: (String) -> Unit,
) {
    /** Download, or Try again after a failure. Notifications are asked for first (once); the download starts whatever the answer. */
    fun onDownloadClicked() {
        val download = state().download
        if (!download.canStart) return
        when (download.phase) {
            DetailsDownloadPhase.IDLE -> startDownload()
            DetailsDownloadPhase.FAILED -> downloadAction(askNotifications = true, done = DOWNLOAD_RETRIED) { downloadController.resume(downloadBookId()) }
            else -> Unit
        }
    }

    /*
     * A merged book downloads the copy the "Download from" choice picks (when its server answers), or asks with the
     * "Download from" sheet, which shows each copy's size once its server says.
     */
    private fun startDownload() {
        val state = state()
        val entry = state.entry
        val context = state.mergeContext
        val copies = entry?.let(::downloadableMembers).orEmpty()
        if (entry != null && copies.isEmpty()) return
        if (entry == null || context == null || copies.size < 2) {
            // One copy can download (a merged book whose other copies are on servers the app cannot download from takes
            // it); without the entry yet, this page's own download.
            val target = copies.singleOrNull()?.book?.id ?: downloadBookId()
            downloadAction(askNotifications = true, done = DOWNLOAD_STARTED) { downloadController.enqueue(target) }
            return
        }
        val chosen = chosenDownloadSource(entry.copy(sources = copies), context.downloadChoice, context.onlineServerIds)
        if (chosen == null) openDownloadSheet(copies) else downloadAction(askNotifications = true, done = DOWNLOAD_STARTED) { downloadController.enqueue(chosen.book.id) }
    }

    private fun openDownloadSheet(copies: List<BrowseItem>) {
        sourceSheet.value = SourceAction.DOWNLOAD
        loadCopySizes(copies.map { it.book.id } - bookId)
    }

    /** "Download another copy" next to a finished download: the sheet, with the copy on the phone shown as downloaded. */
    fun onDownloadAnotherCopyClicked() {
        val state = state()
        if (!state.download.canDownloadAnotherCopy) return
        val copies = state.entry?.let(::downloadableMembers).orEmpty()
        if (copies.size >= 2) openDownloadSheet(copies)
    }

    // The other copies' sizes for the "Download from" sheet; best effort, a copy whose server does not answer shows none.
    private fun loadCopySizes(ids: List<String>) {
        for (id in ids) {
            if (id in copySizes.value) continue
            scope.launch {
                val size = try {
                    books.loadDetails(id).getOrNull()?.downloadSizeBytes
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (size != null && size > 0L) copySizes.value = copySizes.value + (id to size)
            }
        }
    }

    // The copy the main download control shows (see downloadRowsOfCopies); this page's book until the state is known.
    private fun downloadBookId(): String = state().downloadBookId.ifEmpty { bookId }

    // The control of copy [id]: the main one or another copy's.
    private fun controlOf(id: String): DetailsDownload? {
        val state = state()
        if (id == downloadBookId()) return state.download
        return state.otherCopyDownloads.firstOrNull { it.bookId == id }?.download
    }

    fun onPauseDownloadClicked() = onCopyPauseClicked(downloadBookId())
    fun onResumeDownloadClicked() = onCopyResumeClicked(downloadBookId())
    fun onCancelDownloadClicked() = onCopyCancelClicked(downloadBookId())
    fun onRemoveDownloadClicked() = onCopyRemoveClicked(downloadBookId())

    /** Pause on the control of copy [id]. */
    fun onCopyPauseClicked(id: String) {
        val phase = controlOf(id)?.phase
        if (phase == DetailsDownloadPhase.QUEUED || phase == DetailsDownloadPhase.DOWNLOADING) {
            downloadAction(done = DOWNLOAD_PAUSED) { downloadController.pause(id) }
        }
    }

    fun onCopyResumeClicked(id: String) {
        if (controlOf(id)?.phase == DetailsDownloadPhase.PAUSED) downloadAction(done = DOWNLOAD_RESUMED) { downloadController.resume(id) }
    }

    /** Try again on the failed download of another copy (the main control's is [onDownloadClicked]). */
    fun onCopyRetryClicked(id: String) {
        val control = controlOf(id) ?: return
        if (control.phase == DetailsDownloadPhase.FAILED && control.canStart) {
            downloadAction(askNotifications = true, done = DOWNLOAD_RETRIED) { downloadController.resume(id) }
        }
    }

    /** Stops a download of copy [id] that has not finished and deletes what it fetched. */
    fun onCopyCancelClicked(id: String) {
        when (controlOf(id)?.phase) {
            DetailsDownloadPhase.QUEUED, DetailsDownloadPhase.DOWNLOADING, DetailsDownloadPhase.PAUSED, DetailsDownloadPhase.FAILED ->
                downloadAction(done = DOWNLOAD_CANCELLED) { downloadController.cancel(id) }
            else -> Unit
        }
    }

    /** "Remove download" on the finished download of copy [id]: asks first, then removes that copy only. */
    fun onCopyRemoveClicked(id: String) {
        if (controlOf(id)?.phase == DetailsDownloadPhase.DONE) confirmingRemove.value = id
    }

    fun onRemoveDownloadConfirmed() {
        val id = confirmingRemove.value ?: return
        confirmingRemove.value = null
        downloadAction(done = DOWNLOAD_REMOVED) { downloadController.remove(id) }
    }

    fun onRemoveDownloadDismissed() {
        confirmingRemove.value = null
    }

    // The table is the truth the control follows, so a failed call simply leaves the control as it was.
    fun downloadAction(askNotifications: Boolean = false, done: String? = null, block: suspend () -> Unit) {
        scope.launch {
            if (askNotifications) {
                try {
                    notifications.ensure()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // No notification then; the download runs anyway.
                }
            }
            try {
                block()
                done?.let(report)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The control keeps showing the stored state; the person can tap again.
                report(DOWNLOAD_ERROR)
            }
        }
    }

    /** A row of the "Download from" sheet was chosen: a paused or failed download of that copy goes on where it stopped. */
    fun downloadCopy(copyId: String, resumes: Boolean) =
        downloadAction(askNotifications = true, done = if (resumes) DOWNLOAD_RESUMED else DOWNLOAD_STARTED) {
            if (resumes) downloadController.resume(copyId) else downloadController.enqueue(copyId)
        }

    private companion object {
        const val DOWNLOAD_STARTED = "Download started"
        const val DOWNLOAD_RETRIED = "Trying the download again"
        const val DOWNLOAD_PAUSED = "Download paused"
        const val DOWNLOAD_RESUMED = "Download resumed"
        const val DOWNLOAD_CANCELLED = "Download cancelled"
        const val DOWNLOAD_REMOVED = "Download removed"
        const val DOWNLOAD_ERROR = "Could not change the download. Try again."
    }
}
