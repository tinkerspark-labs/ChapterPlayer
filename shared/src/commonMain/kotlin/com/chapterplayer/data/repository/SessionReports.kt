package com.chapterplayer.data.repository

import com.chapterplayer.data.local.dao.ProgressDao
import com.chapterplayer.data.playback.PlaybackSession
import com.chapterplayer.data.source.LibrarySource
import com.chapterplayer.data.source.PlaceNotSavedException
import com.chapterplayer.domain.playback.PendingProgress
import com.chapterplayer.domain.playback.silentAtStart
import kotlinx.coroutines.CancellationException

/** The close and the live reports of a playback session, held back where a finished mark says so. Split out of [BookRepositoryImpl] (review R13). */
internal class SessionReports(
    private val progressDao: ProgressDao,
    private val servers: ServerRepository,
    private val sources: List<LibrarySource>,
    private val clock: () -> Long,
    private val onQueued: () -> Unit,
    private val link: ServerLink,
    private val queue: PendingQueue,
    private val state: ProgressState,
) {
    suspend fun closePlayback(session: PlaybackSession, positionMs: Long, listenedMs: Long): Result<Unit> =
        try {
            // A finished book only touched at the start: its server hears nothing (no listening happened). Nor does a close
            // after a finished mark carry the old place (a failed rewind may leave the player there: it would un-finish the book).
            if (silentAtStart(progressDao.get(session.bookId)?.toDomain(), positionMs)) return Result.success(Unit)
            if (!state.reportAllowed(session.bookId, positionMs, isPlaying = false)) return Result.success(Unit)
            val server = servers.getById(session.serverId) ?: error("The book's server is no longer configured")
            val source = sources.firstOrNull { it.type == server.source }
                ?: error("No library source for ${server.source}")
            Result.success(source.closePlayback(server, session.sessionId, positionMs.coerceAtLeast(0L), listenedMs.coerceAtLeast(0L)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: PlaceNotSavedException) {
            // The stop place did not surely reach the server: queue it, the flusher writes it exactly.
            try {
                queue.queueProgress(
                    PendingProgress(
                        session.bookId, session.serverId, positionMs.coerceAtLeast(0L), session.durationMs,
                        listenedMs.coerceAtLeast(0L), updatedAtMs = clock(),
                    )
                )
                onQueued()
            } catch (q: CancellationException) {
                throw q
            } catch (_: Exception) {
                // Nothing more to do: the local row still holds the place.
            }
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun syncPlayback(session: PlaybackSession, positionMs: Long, listenedMs: Long, isPlaying: Boolean): Result<Unit> =
        try {
            // Held back after a finished mark of the loaded book (the old place must not un-finish it on the server), and
            // for a finished book only touched at the start.
            if (!state.reportAllowed(session.bookId, positionMs, isPlaying)) return Result.success(Unit)
            if (silentAtStart(progressDao.get(session.bookId)?.toDomain(), positionMs)) return Result.success(Unit)
            val (server, source) = link.serverAndSource(session.serverId)
            source.syncPlayback(
                server, session.sessionId, positionMs.coerceAtLeast(0L), listenedMs.coerceAtLeast(0L), session.durationMs, isPlaying
            )
            queue.keepReopenNewest(session.bookId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
}
