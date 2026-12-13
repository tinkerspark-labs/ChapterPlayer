package com.chapterplayer.ui.details

import com.chapterplayer.data.merge.BookMergeRepository
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.browse.hasCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What "Not the same book" and "Merge with" do, for the details page. Split out of [BookDetailsViewModel] (review R13);
 * the view model keeps the sheet's rows and passes in what these write.
 */
internal class MergeHandlers(
    private val scope: CoroutineScope,
    private val bookId: String,
    private val merges: BookMergeRepository?,
    /** The page's current state (the handlers read what the controls show). */
    private val state: () -> BookDetailsUiState,
    /** The list entry of this book, as it changes (read to see that a join happened). */
    private val entries: Flow<BrowseItem?>,
    /** The "Merge with" search text; null while the sheet is closed. */
    private val mergeQuery: MutableStateFlow<String?>,
    private val notice: MutableStateFlow<String?>,
) {
    /** "Not the same book": this copy leaves the merged book, for good. */
    fun onNotSameBookClicked() {
        val state = state()
        val repo = merges ?: return
        if (!state.canSplit) return
        val others = state.entry?.allSources?.map { it.book.id }.orEmpty() - bookId
        mergeAction { repo.split(bookId, others) }
    }

    /** "Merge with": opens the search list of the other books. */
    fun onMergeWithClicked() {
        if (state().canMerge) mergeQuery.value = ""
    }

    fun onMergeQueryChanged(text: String) {
        if (mergeQuery.value != null) mergeQuery.value = text
    }

    fun onMergeSheetDismissed() {
        mergeQuery.value = null
    }

    /**
     * The chosen book is the same book as this one from now on: both groups join (their earlier "Not the same book"
     * choices between each other are forgotten). When the join still cannot happen, a notice says so.
     */
    fun onMergeCandidateChosen(otherId: String) {
        val repo = merges ?: return
        val state = state()
        val candidate = state.mergeSheet?.candidates?.firstOrNull { it.bookId == otherId } ?: return
        val ownIds = state.entry?.allSources?.map { it.book.id } ?: listOf(bookId)
        mergeQuery.value = null
        mergeAction {
            repo.merge(bookId, otherId, ownIds, candidate.memberIds)
            val joined = withTimeoutOrNull(MERGE_WAIT_MS) { entries.first { it?.hasCopy(otherId) == true } }
            if (joined == null) notice.value = MERGE_FAILED_TEXT
        }
    }

    fun onNoticeDismissed() {
        notice.value = null
    }

    private fun mergeAction(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Nothing changes; the person can try again.
            }
        }
    }

    private companion object {
        const val MERGE_WAIT_MS = 2_000L
        const val MERGE_FAILED_TEXT = "These books could not be shown as one"
    }
}
