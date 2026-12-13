package com.chapterplayer.data.repository

import com.chapterplayer.data.local.dao.PendingProgressDao
import com.chapterplayer.data.local.entity.PendingProgressEntity
import com.chapterplayer.domain.playback.PendingProgress
import com.chapterplayer.domain.playback.coalescePending
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map

/**
 * The queue of progress waiting to reach a server: add (merged with what is queued), list, delete and retry state. Split out
 * of [BookRepositoryImpl] (review R13); its writes still run inside the repository's progress lock where that matters.
 */
internal class PendingQueue(
    private val pendingDao: PendingProgressDao,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit,
    private val clock: () -> Long,
) {
    suspend fun queueProgress(pending: PendingProgress) {
        inTransaction { queueLocked(pending) }
    }

    /** [queueProgress]'s write, for a caller already inside a transaction. */
    suspend fun queueLocked(pending: PendingProgress) {
        val existing = pendingDao.get(pending.bookId)
        val merged = coalescePending(existing?.toDomain(), pending)
        // A reset retry state starts at once; a kept one keeps its wait.
        val nextAttemptAtMs = if (merged.attempts == 0) 0L else existing?.nextAttemptAtMs ?: 0L
        pendingDao.upsert(PendingProgressEntity.fromDomain(merged, nextAttemptAtMs))
    }

    suspend fun pendingProgress(): List<PendingProgress> = pendingDao.getAll().map { it.toDomain() }

    suspend fun deletePending(bookId: String, ifUpdatedAtMs: Long?) = pendingDao.delete(bookId, ifUpdatedAtMs)

    suspend fun markPendingAttempt(bookId: String, attempts: Int, nextAttemptAtMs: Long, ifUpdatedAtMs: Long?) =
        pendingDao.updateAttempt(bookId, attempts, nextAttemptAtMs, ifUpdatedAtMs)

    /**
     * After a live report the server took: a queued "played again" row of the book ([PendingProgress.markedFinished] false,
     * not a mirror) is dated now, so the server's time, which the reports move on while it may still hold the book
     * finished, never reads as newer and drops it (see `flushDecision`). Best effort.
     */
    suspend fun keepReopenNewest(bookId: String) {
        try {
            inTransaction {
                val queued = pendingDao.get(bookId)
                if (queued != null && queued.markedFinished == false && queued.mirrorOf == null) {
                    pendingDao.upsert(queued.copy(updatedAtMs = maxOf(queued.updatedAtMs, clock())))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The report went out; the row keeps its time.
        }
    }
}
