package com.chapterplayer.ui.details

import com.chapterplayer.data.series.SeriesCorrector
import com.chapterplayer.data.favourites.FavouritesRepository
import com.chapterplayer.data.playback.PlaybackController
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.data.upnext.UpNextRepository
import com.chapterplayer.domain.browse.favouriteRowIds
import com.chapterplayer.domain.browse.markTarget
import com.chapterplayer.domain.playback.MARK_ERROR_TEXT
import com.chapterplayer.domain.playback.MarkAction
import com.chapterplayer.domain.playback.UP_NEXT_ERROR_TEXT
import com.chapterplayer.domain.playback.UP_NEXT_REMOVED_TEXT
import com.chapterplayer.domain.playback.UpNextOutcome
import com.chapterplayer.domain.playback.editUpNext
import com.chapterplayer.domain.playback.markResultText
import com.chapterplayer.domain.playback.removeFromUpNext
import com.chapterplayer.domain.playback.upNextOutcomeText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the heart, "Mark as finished" and the Up next actions do when tapped, for the details page and the long-press menu.
 * Split out of [BookDetailsViewModel] (review R13); the view model passes in what they read and the two ways to report.
 */
internal class ListHandlers(
    private val scope: CoroutineScope,
    private val bookId: String,
    private val books: BookRepository,
    private val favourites: FavouritesRepository,
    private val upNext: UpNextRepository,
    private val controller: PlaybackController,
    /** The page's current state (the handlers read what the controls show). */
    private val state: () -> BookDetailsUiState,
    /** Tells the person the result in the long-press menu's snackbar (the page shows it in its own controls). */
    private val report: (String) -> Unit,
    /** Tells the person the result on the page too (Up next has no control of its own that shows it). */
    private val announce: (String) -> Unit,
    private val corrector: SeriesCorrector?,
) {
    /** "Series and number": every copy of the entry; [after] runs once the servers have answered. */
    fun onSeriesSave(name: String, number: String, after: () -> Unit = {}) = correct(after) { ids, c -> c.save(ids, name, number) }

    /** The duplicate in the number's place ([otherIds]) is this book. */
    fun onSeriesMerge(name: String, number: String, otherIds: List<String>, after: () -> Unit = {}) =
        correct(after) { ids, c -> c.merge(ids, otherIds, name, number) }

    fun onSeriesReset(after: () -> Unit = {}) = correct(after) { ids, c -> c.reset(ids); "Using the server's series." }

    private fun correct(after: () -> Unit, action: suspend (List<String>, SeriesCorrector) -> String) {
        val state = state()
        val corrector = corrector ?: return
        if (state.book == null) return
        val ids = state.entry?.allSources?.map { it.book.id } ?: listOf(bookId)
        scope.launch {
            try {
                // Leaving the page must not drop the write to the server half way.
                announce(withContext(NonCancellable) { action(ids, corrector) })
                after()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                announce("Could not save the series. Try again.")
            }
        }
    }

    /** The heart: marks the book (every copy of a merged book) as a favourite, or unmarks every copy when any is one. */
    fun onFavouriteClicked() {
        val state = state()
        if (state.book == null) return
        val ids = state.favouriteCopyIds.ifEmpty { listOf(bookId) }
        scope.launch {
            try {
                report(if (favourites.toggle(ids)) FAVOURITE_ADDED else FAVOURITE_REMOVED)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                report(FAVOURITE_ERROR)
            }
        }
    }

    /**
     * Mark as finished / not finished, as the player's menu does it: [BookRepository.markFinished] on the copy whose
     * progress the entry shows (it marks the other copies too); the result is reported for a snackbar.
     */
    fun onMarkClicked() {
        val state = state()
        if (state.book == null) return
        val finished = state.mark == MarkAction.MarkFinished
        val target = markTarget(state.entry, bookId)
        scope.launch {
            val result = try {
                books.markFinished(target, finished)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Result.failure(IllegalStateException())
            }
            report(result.fold(onSuccess = { markResultText(finished, it) }, onFailure = { MARK_ERROR_TEXT }))
        }
    }

    /**
     * "Play next" ([front]) or "Add to Up next": queues the whole entry (every copy of a merged book counts as one); the
     * book in the player is never queued. The result is reported for a snackbar, on the page as in the long-press menu.
     */
    fun onUpNextClicked(front: Boolean) {
        val state = state()
        if (state.book == null) return
        val copies = state.entry?.let(::favouriteRowIds) ?: listOf(bookId)
        // The page's own copy is the row stored, so the queue shows the book as it was chosen.
        val ids = listOf(bookId) + copies.filter { it != bookId }
        val loadedId = controller.state.value.bookId
        scope.launch {
            try {
                var outcome = UpNextOutcome.ALREADY_QUEUED
                upNext.edit { queue -> editUpNext(queue, ids, loadedId, front).also { outcome = it.outcome }.queue }
                announce(upNextOutcomeText(outcome))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                announce(UP_NEXT_ERROR_TEXT)
            }
        }
    }

    /** "Remove from Up next": every row of the entry leaves the queue. */
    fun onRemoveFromUpNextClicked() {
        val state = state()
        if (state.book == null) return
        val copies = state.entry?.let(::favouriteRowIds) ?: listOf(bookId)
        scope.launch {
            try {
                upNext.edit { queue -> removeFromUpNext(queue, copies + bookId) }
                announce(UP_NEXT_REMOVED_TEXT)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                announce(UP_NEXT_ERROR_TEXT)
            }
        }
    }

    private companion object {
        const val FAVOURITE_ADDED = "Added to favourites"
        const val FAVOURITE_REMOVED = "Removed from favourites"
        const val FAVOURITE_ERROR = "Could not change the favourites. Try again."
    }
}
