package com.chapterplayer.data.repository

import com.chapterplayer.data.merge.ProgressMirrorPeers
import com.chapterplayer.domain.playback.MarkedReport
import com.chapterplayer.domain.playback.MirrorPeer
import com.chapterplayer.domain.playback.reportAfterMark
import com.chapterplayer.domain.playback.rewindStillFailed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the player's saves, the server merges and the finished marks share: the one lock they take before they read a
 * progress row and write it back, the marks and rewinds of this session, the other copies of a book and the book loaded in
 * the player. Split out of [BookRepositoryImpl] (review R13).
 */
internal class ProgressState(
    private val clock: () -> Long,
    private val mirrorPeers: ProgressMirrorPeers,
    private val loadedBookId: () -> String?,
) {
    // The player's save and a mark both read the row and write it back: one lock, so neither can overwrite the other from a stale read.
    val progressLock = Mutex()

    /** Book id to the time of the finished mark the user made in this session (or of the last save that kept it). */
    val userMarks = HashMap<String, Long>()

    /**
     * The loaded book a finished mark rewound, to the time of that mark, until the player's first save after the rewind
     * (see `isSaveBeforeRewind`). Read and written with [progressLock] held.
     */
    val rewinds = HashMap<String, Long>()

    /**
     * The loaded books whose rewind after a finished mark failed (twice), to the time it did: the player may still stand at
     * the old place, so for `MARK_REWIND_FAILED_LIMIT_MS` nothing past the start ends the mark unless a save at the start
     * shows the player there. Read and written with [progressLock] held.
     */
    val rewindFailed = HashMap<String, Long>()

    /**
     * The loaded book a finished mark silenced, to the time of that mark: its live reports go through `reportAfterMark`
     * until one is listening again, a save no longer keeps the mark, or the book is marked not finished. Set before the
     * rewind and before any server call. Read and written with [progressLock] held.
     */
    val silenced = HashMap<String, Long>()

    /** Whether a live report of [bookId] may go to its server (see [silenced]). */
    suspend fun reportAllowed(bookId: String, positionMs: Long, isPlaying: Boolean): Boolean =
        progressLock.withLock {
            val markedAt = silenced[bookId] ?: return@withLock true
            when (reportAfterMark(positionMs, clock(), markedAt, isPlaying, rewindFailed = rewindStillFailed(rewindFailed[bookId], clock()))) {
                MarkedReport.SKIP -> false
                MarkedReport.SEND_AND_RESUME -> {
                    // Listening again: the finished state ends here; the next save stores it and tells the server.
                    silenced.remove(bookId)
                    userMarks.remove(bookId)
                    rewinds.remove(bookId)
                    true
                }
            }
        }


    /** The other copies of [bookId] (empty with mirroring off); looked up before the lock, as it reads other tables. */
    suspend fun peersOf(bookId: String): List<MirrorPeer> = try {
        mirrorPeers.peersOf(bookId)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    fun loadedOrNull(): String? = try {
        loadedBookId()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
