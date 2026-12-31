package com.chapterplayer.data.repository

import com.chapterplayer.data.series.NoSeriesFixes
import com.chapterplayer.data.series.SeriesFixRepository
import com.chapterplayer.data.local.dao.BookDao
import com.chapterplayer.data.local.dao.BookmarkDao
import com.chapterplayer.data.local.dao.HistoryDao
import com.chapterplayer.data.local.dao.CollectionDao
import com.chapterplayer.data.local.dao.LibraryDao
import com.chapterplayer.data.local.dao.PendingProgressDao
import com.chapterplayer.data.local.dao.ProgressDao
import com.chapterplayer.data.merge.ProgressMirrorPeers
import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.BookCollection
import com.chapterplayer.data.model.BookDetails
import com.chapterplayer.data.model.LibraryInfo
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.playback.PlaybackSession
import com.chapterplayer.data.source.LibrarySource
import com.chapterplayer.domain.playback.Bookmark
import com.chapterplayer.domain.playback.HistoryEntry
import com.chapterplayer.domain.playback.CopySyncResult
import com.chapterplayer.domain.playback.MarkOutcome
import com.chapterplayer.domain.playback.PendingProgress
import com.chapterplayer.domain.diagnostics.ServerProgressReading
import com.chapterplayer.domain.playback.ServerProgress
import kotlinx.coroutines.flow.Flow
import kotlin.time.Clock

/**
 * Keeps a local copy of every server's books and the listening progress.
 * Books come from the [LibrarySource] that matches the server's type.
 */
class BookRepositoryImpl(
    private val bookDao: BookDao,
    private val progressDao: ProgressDao,
    private val libraryDao: LibraryDao,
    private val collectionDao: CollectionDao,
    private val servers: ServerRepository,
    private val sources: List<LibrarySource>,
    private val pendingDao: PendingProgressDao,
    private val bookmarkDao: BookmarkDao,
    private val historyDao: HistoryDao,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** Runs the block as one database write transaction; the default runs it as is (for fakes). */
    private val inTransaction: suspend (suspend () -> Unit) -> Unit = { it() },
    /** Called after a mark was queued, so the flusher can look at the queue. */
    private val onQueued: () -> Unit = {},
    /**
     * Called when starting playback failed: the server to retry once with (its address changed, e.g. a Plex server whose
     * cached connection no longer answers was switched to another one), or null to fail as is.
     */
    private val onConnectionFailure: suspend (ServerConfig, Throwable) -> ServerConfig? = { _, _ -> null },
    /** The other copies of a merged book, whose local progress follows each save (none: no mirroring). */
    private val mirrorPeers: ProgressMirrorPeers = ProgressMirrorPeers.None,
    /** The book loaded in the player, if any: a mirror never rewrites its row (the player's own saves own it). */
    private val loadedBookId: () -> String? = { null },
    /** How long a mark waits for a server before it is queued instead (the menu's message waits for it). */
    private val markServerWaitMs: Long = MARK_SERVER_WAIT_MS,
    /**
     * Called after a finished mark of the book loaded in the player (or of another copy of it): pauses the player and moves
     * it to the start, so the book stands where its row now does (0) and the player's saves do not write the old place back.
     */
    private val rewindLoaded: suspend (bookId: String) -> Unit = {},
    seriesFixes: SeriesFixRepository = NoSeriesFixes,
) : BookRepository {

    private val link = ServerLink(bookDao, progressDao, servers, sources, onConnectionFailure)
    private val queue = PendingQueue(pendingDao, inTransaction, clock)
    private val state = ProgressState(clock, mirrorPeers, loadedBookId)
    private val saver = ProgressSaver(bookDao, progressDao, pendingDao, inTransaction, clock, onQueued, mirrorPeers, link, queue, state)
    private val marks = MarkFinished(bookDao, progressDao, pendingDao, inTransaction, clock, onQueued, markServerWaitMs, rewindLoaded, link, queue, state)
    private val reports = SessionReports(progressDao, servers, sources, clock, onQueued, link, queue, state)
    private val library = LibraryCache(bookDao, collectionDao, libraryDao, servers, sources, inTransaction, clock, seriesFixes)
    private val history = HistoryStore(historyDao, inTransaction)
    private val bookmarks = BookmarkStore(bookmarkDao, bookDao, inTransaction, clock, link::serverAndSource)

    // -------------------------------------------------------------------------
    // Book observation (reads from local cache)
    // -------------------------------------------------------------------------

    override suspend fun fillUnknownDurations(durations: Map<String, Long>) = library.fillUnknownDurations(durations)

    override fun observeAllBooks(): Flow<List<AudioBook>> = library.observeAllBooks()

    override fun observeBooksByServer(serverId: String): Flow<List<AudioBook>> = library.observeBooksByServer(serverId)

    override fun observeCollections(): Flow<List<BookCollection>> = library.observeCollections()

    override fun observeLibraries(): Flow<List<LibraryInfo>> = library.observeLibraries()

    override suspend fun syncBooksFromServer(server: ServerConfig): Result<Unit> = library.syncBooksFromServer(server)

    /** Failure messages name no token or address. */
    override suspend fun loadDetails(bookId: String): Result<BookDetails?> = library.loadDetails(bookId)

    /** Failure messages name no token or address. */
    override suspend fun startPlayback(bookId: String): Result<PlaybackSession> = link.startPlayback(bookId)

    override suspend fun closePlayback(session: PlaybackSession, positionMs: Long, listenedMs: Long): Result<Unit> =
        reports.closePlayback(session, positionMs, listenedMs)

    override suspend fun syncPlayback(session: PlaybackSession, positionMs: Long, listenedMs: Long, isPlaying: Boolean): Result<Unit> =
        reports.syncPlayback(session, positionMs, listenedMs, isPlaying)

    override fun observeProgress(bookId: String): Flow<ReadingProgress?> = saver.observeProgress(bookId)

    override fun observeInProgressBooks(): Flow<List<ReadingProgress>> = saver.observeInProgressBooks()

    override fun observeAllProgress(): Flow<List<ReadingProgress>> = saver.observeAllProgress()

    override suspend fun saveProgress(progress: ReadingProgress) = saver.saveProgress(progress)

    override suspend fun savePlaybackProgress(progress: ReadingProgress, loadedSinceMs: Long) = saver.savePlaybackProgress(progress, loadedSinceMs)

    override suspend fun saveServerProgress(bookId: String, server: ServerProgress) = saver.saveServerProgress(bookId, server)

    override suspend fun mergeAllServerProgress(serverId: String) = saver.mergeAllServerProgress(serverId)

    override suspend fun syncCopies(serverId: String?): CopySyncResult = saver.syncCopies(serverId)

    override suspend fun markFinished(bookId: String, finished: Boolean): Result<MarkOutcome> = marks.markFinished(bookId, finished)

    override suspend fun fetchServerProgress(bookId: String): Result<ServerProgress?> = link.fetchServerProgress(bookId)

    override suspend fun readServerProgress(bookId: String): Result<ServerProgressReading> = link.readServerProgress(bookId)

    override suspend fun pushProgress(pending: PendingProgress): Result<Unit> = link.pushProgress(pending)

    // -------------------------------------------------------------------------
    // Pending progress queue
    // -------------------------------------------------------------------------

    override suspend fun queueProgress(pending: PendingProgress) = queue.queueProgress(pending)

    override suspend fun pendingProgress(): List<PendingProgress> = queue.pendingProgress()

    override suspend fun deletePending(bookId: String, ifUpdatedAtMs: Long?) = queue.deletePending(bookId, ifUpdatedAtMs)

    override suspend fun markPendingAttempt(bookId: String, attempts: Int, nextAttemptAtMs: Long, ifUpdatedAtMs: Long?) =
        queue.markPendingAttempt(bookId, attempts, nextAttemptAtMs, ifUpdatedAtMs)

    // -------------------------------------------------------------------------
    // Bookmarks
    // -------------------------------------------------------------------------

    override fun observeBookmarks(bookId: String): Flow<List<Bookmark>> = bookmarks.observeBookmarks(bookId)

    override suspend fun addBookmark(bookId: String, positionMs: Long, title: String?): Bookmark = bookmarks.addBookmark(bookId, positionMs, title)

    override suspend fun renameBookmark(bookId: String, timeSec: Long, title: String) = bookmarks.renameBookmark(bookId, timeSec, title)

    override suspend fun deleteBookmark(bookId: String, timeSec: Long) = bookmarks.deleteBookmark(bookId, timeSec)

    override suspend fun pullBookmarks(serverId: String): Result<Unit> = bookmarks.pullBookmarks(serverId)

    override suspend fun pushPendingBookmarks(serverId: String): Result<Unit> = bookmarks.pushPendingBookmarks(serverId)

    override fun observePendingBookmarks(): Flow<List<Bookmark>> = bookmarks.observePendingBookmarks()

    // -------------------------------------------------------------------------
    // History
    // -------------------------------------------------------------------------

    override fun observeHistory(bookId: String): Flow<List<HistoryEntry>> = history.observeHistory(bookId)

    override suspend fun recordHistory(entry: HistoryEntry) = history.recordHistory(entry)

    // -------------------------------------------------------------------------
    // Progress
    // -------------------------------------------------------------------------


}
