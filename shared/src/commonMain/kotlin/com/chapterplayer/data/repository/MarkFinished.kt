package com.chapterplayer.data.repository

import com.chapterplayer.data.diagnostics.ProblemLog
import com.chapterplayer.data.local.dao.BookDao
import com.chapterplayer.data.local.dao.PendingProgressDao
import com.chapterplayer.data.local.dao.ProgressDao
import com.chapterplayer.data.local.entity.BookEntity
import com.chapterplayer.data.local.entity.ProgressEntity
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.domain.playback.MarkOutcome
import com.chapterplayer.domain.playback.PendingProgress
import com.chapterplayer.domain.playback.combinedMarkOutcome
import com.chapterplayer.domain.playback.progressAfterMark
import com.chapterplayer.domain.playback.progressAfterServerAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val MARK_SERVER_WAIT_MS = 8_000L

/** The kinds of server a mark is sent to (every kind takes it today). */
private val MARK_TARGETS = setOf(ServerSource.ABS, ServerSource.PLEX, ServerSource.JELLYFIN)

/**
 * "Mark as finished" and "play again": the local half first (the screen follows at once, offline too), then every copy of
 * the book on its own server. Split out of [BookRepositoryImpl] (review R13).
 */
internal class MarkFinished(
    private val bookDao: BookDao,
    private val progressDao: ProgressDao,
    private val pendingDao: PendingProgressDao,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit,
    private val clock: () -> Long,
    private val onQueued: () -> Unit,
    private val markServerWaitMs: Long,
    private val rewindLoaded: suspend (bookId: String) -> Unit,
    private val link: ServerLink,
    private val queue: PendingQueue,
    private val state: ProgressState,
) {
    /**
     * Marks [bookId] and, for a merged book with mirroring on, every other copy too. The book itself changes locally first:
     * when that fails, the result is the failure and no other copy is touched. Then the other copies change locally, and
     * every copy goes to its own server at once (Audiobookshelf progress, Plex scrobbles); a server that does not answer
     * within [markServerWaitMs] gets the mark through the queue. The outcome is PARTIAL (or PARTIAL_QUEUED) when another
     * copy could not be marked, QUEUED when any copy waits (see [combinedMarkOutcome]).
     */
    suspend fun markFinished(bookId: String, finished: Boolean): Result<MarkOutcome> =
        try {
            val loaded = state.loadedOrNull()
            val own = markLocally(bookId, finished, loaded)
            val others = state.peersOf(bookId).map { peer ->
                try {
                    markLocally(peer.bookId, finished, loaded)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            // A finished book starts over: the player holding it (this copy or another) pauses at 0, before any server call.
            val rewound = (listOf(own) + others).firstOrNull { it != null && it.finished && it.book.id == loaded }
            if (rewound != null) rewindQuietly(rewound.book.id)
            coroutineScope {
                val first = async { markOnServer(own) }
                val rest = others.map { mark -> async { mark?.let { markOnServer(it) } } }
                Result.success(combinedMarkOutcome(listOf(first.await()) + rest.awaitAll()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    /** A mark made on the phone, waiting to go to its server. */
    private class LocalMark(val book: BookEntity, val local: ReadingProgress, val atMs: Long, val finished: Boolean)

    /**
     * The local half of a mark: the UI follows at once and it works offline. Throws for a book that is not in the library.
     * A finished mark of the [loaded] book also waits for the player's rewind ([state.rewinds]).
     */
    private suspend fun markLocally(bookId: String, finished: Boolean, loaded: String?): LocalMark {
        val book = bookDao.getById(bookId) ?: error("Unknown book")
        val now = clock()
        lateinit var local: ReadingProgress
        state.progressLock.withLock {
            inTransaction {
                local = progressAfterMark(progressDao.get(bookId)?.toDomain(), bookId, finished, book.durationMs, now)
                progressDao.upsert(ProgressEntity.fromDomain(local))
                if (finished) state.userMarks[bookId] = now else state.userMarks.remove(bookId)
                if (finished && bookId == loaded) {
                    state.rewinds[bookId] = now
                    state.silenced[bookId] = now
                } else {
                    state.rewinds.remove(bookId)
                    state.silenced.remove(bookId)
                }
                state.rewindFailed.remove(bookId)
            }
        }
        return LocalMark(book, local, now, finished)
    }

    /** [rewindLoaded]; a failure only leaves the player where it is (the saves still keep the mark's 0 for a while). */
    private suspend fun rewindQuietly(bookId: String) {
        // Tried twice; then the player may still stand at the old place, which holds the mark for a while (see
        // [state.rewindFailed]). Only the book id and the error type are logged.
        repeat(2) { attempt ->
            try {
                rewindLoaded(bookId)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 1) {
                    state.progressLock.withLock { state.rewindFailed[bookId] = clock() }
                    ProblemLog.add("Rewind after Mark as finished failed for $bookId: ${e::class.simpleName}")
                }
            }
        }
    }

    /** The server half of a mark; null only when something unexpected failed (the local mark stays). */
    private suspend fun markOnServer(mark: LocalMark): MarkOutcome? =
        try {
            val book = mark.book
            val bookId = book.id
            val local = mark.local
            val now = mark.atMs
            val finished = mark.finished
            val target = try {
                // Audiobookshelf takes the mark as progress; Plex as a scrobble (or unscrobble) of every track; Jellyfin as
                // its played flag (not finished: the place 0 written with the flag cleared).
                link.serverAndSource(book.serverId).takeIf { (server, _) -> server.source in MARK_TARGETS }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (target == null) {
                MarkOutcome.LOCAL_ONLY
            } else {
                val pending = PendingProgress(
                    bookId, book.serverId, local.positionMs, local.durationMs, listenedMs = 0L, updatedAtMs = now, markedFinished = finished
                )
                if (withServerWait { link.pushProgress(pending) }?.isSuccess == true) {
                    // The mark replaces older queued positions of the book (a newer one is kept and delivered after it).
                    inTransaction {
                        val queued = pendingDao.get(bookId)
                        if (queued != null && queued.updatedAtMs <= now) pendingDao.delete(bookId, queued.updatedAtMs)
                    }
                    adoptServerAnswer(bookId, local)
                    MarkOutcome.SYNCED
                } else {
                    queue.queueProgress(pending)
                    onQueued()
                    MarkOutcome.QUEUED
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /**
     * After the server took a mark, reads what it holds (an un-finished book is reset to 0 there, whatever was sent) and stores
     * it ([progressAfterServerAnswer]: a finished book keeps the mark's 0), unless the progress changed again meanwhile.
     * A failed or empty read keeps the local mark.
     */
    private suspend fun adoptServerAnswer(bookId: String, mark: ReadingProgress) {
        val answer = withServerWait { link.fetchServerProgress(bookId) }?.getOrNull() ?: return
        state.progressLock.withLock {
            inTransaction {
                val current = progressDao.get(bookId)
                if (current == null || current.lastPlayedAt <= mark.lastPlayedAt) {
                    progressDao.upsert(ProgressEntity.fromDomain(progressAfterServerAnswer(mark, answer)))
                    if (!answer.isFinished) state.userMarks.remove(bookId)
                }
            }
        }
    }

    /** [call] on the wall clock for at most [markServerWaitMs]; null when the server took longer. */
    private suspend fun <T> withServerWait(call: suspend () -> T): T? =
        withContext(Dispatchers.Default) { withTimeoutOrNull(markServerWaitMs) { call() } }
}
