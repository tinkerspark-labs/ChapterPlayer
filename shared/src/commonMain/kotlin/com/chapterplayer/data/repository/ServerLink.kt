package com.chapterplayer.data.repository

import com.chapterplayer.data.diagnostics.ProblemLog
import com.chapterplayer.data.local.dao.BookDao
import com.chapterplayer.data.local.dao.ProgressDao
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.playback.PlaybackSession
import com.chapterplayer.data.source.LibrarySource
import com.chapterplayer.domain.diagnostics.ServerProgressReading
import com.chapterplayer.domain.playback.PendingProgress
import com.chapterplayer.domain.playback.ServerProgress
import com.chapterplayer.domain.playback.isFinishedAt
import kotlinx.coroutines.CancellationException

/**
 * What the repository asks a book's server: the server and source of a book, starting a session, reading and pushing
 * progress. No local progress is written here. Split out of [BookRepositoryImpl] (review R13).
 */
internal class ServerLink(
    private val bookDao: BookDao,
    private val progressDao: ProgressDao,
    private val servers: ServerRepository,
    private val sources: List<LibrarySource>,
    /**
     * Called when starting playback failed: the server to retry once with (its address changed, e.g. a Plex server whose
     * cached connection no longer answers was switched to another one), or null to fail as is.
     */
    private val onConnectionFailure: suspend (ServerConfig, Throwable) -> ServerConfig?,
) {
    /** Failure messages name no token or address. */
    suspend fun startPlayback(bookId: String): Result<PlaybackSession> =
        try {
            val book = bookDao.getById(bookId)
            if (book == null) ProblemLog.add("start session: book not in the database")
            if (book == null) error("Unknown book")
            val server = servers.getById(book.serverId)
            if (server == null) ProblemLog.add("start session: the book's server is not configured")
            if (server == null) error("The book's server is no longer configured")
            val source = sources.firstOrNull { it.type == server.source }
                ?: error("No library source for ${server.source}")
            ProblemLog.add("start session: asking the ${server.source} server")
            val session = try {
                source.startPlayback(server, bookId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ProblemLog.add("start session: the ${server.source} server failed: ${e::class.simpleName}")
                val retry = try {
                    onConnectionFailure(server, e)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                    null
                }
                if (retry == null || retry.baseUrl == server.baseUrl) throw e
                ProblemLog.add("start session: retrying on the server's new address")
                source.startPlayback(retry, bookId)
            }
            ProblemLog.add("start session: " + if (session == null) "this source cannot play" else "opened, ${session.tracks.size} tracks")
            Result.success(session ?: error("This server cannot play books yet"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun fetchServerProgress(bookId: String): Result<ServerProgress?> =
        try {
            val book = bookDao.getById(bookId) ?: error("Unknown book")
            val (server, source) = serverAndSource(book.serverId)
            Result.success(source.fetchProgress(server, bookId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun readServerProgress(bookId: String): Result<ServerProgressReading> =
        try {
            val book = bookDao.getById(bookId) ?: error("Unknown book")
            val (server, source) = serverAndSource(book.serverId)
            Result.success(source.fetchProgressReading(server, bookId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun pushProgress(pending: PendingProgress): Result<Unit> =
        try {
            val (server, source) = serverAndSource(pending.serverId)
            Result.success(
                source.pushProgress(
                    server, pending.bookId, pending.positionMs, pending.durationMs,
                    isFinished = pending.markedFinished ?: isFinishedAt(pending.positionMs, pending.durationMs),
                    playedAtMs = playedAtOf(pending),
                    setNotFinished = pending.markedFinished == false,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    /**
     * When the place of [pending] was listened to: the row's time, or for a mirror the source copy's last listening when
     * that is older (the row is stamped when it was queued), so a server that stores the time (Jellyfin) reads back an
     * echo no newer than the source and the mirrored row is kept.
     */
    private suspend fun playedAtOf(pending: PendingProgress): Long {
        val source = pending.mirrorOf ?: return pending.updatedAtMs
        val sourceAt = progressDao.get(source)?.lastPlayedAt?.takeIf { it > 0L } ?: return pending.updatedAtMs
        return minOf(pending.updatedAtMs, sourceAt)
    }

    /** The book's server and the source for its type; the messages name no token or address. */
    suspend fun serverAndSource(serverId: String): Pair<ServerConfig, LibrarySource> {
        val server = servers.getById(serverId) ?: error("The book's server is no longer configured")
        val source = sources.firstOrNull { it.type == server.source } ?: error("No library source for ${server.source}")
        return server to source
    }
}
