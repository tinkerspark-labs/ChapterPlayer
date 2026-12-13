package com.chapterplayer.data.repository

import com.chapterplayer.data.auth.SignInRequiredException
import com.chapterplayer.data.local.dao.BookDao
import com.chapterplayer.data.local.dao.BookmarkDao
import com.chapterplayer.data.local.entity.BookmarkEntity
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.remote.HttpStatusException
import com.chapterplayer.data.source.LibrarySource
import com.chapterplayer.domain.playback.Bookmark
import com.chapterplayer.domain.playback.BookmarkState
import com.chapterplayer.domain.playback.bookmarkTitleOrDefault
import com.chapterplayer.domain.playback.defaultBookmarkTitle
import com.chapterplayer.domain.playback.mergeBookmarks
import com.chapterplayer.domain.playback.visibleBookmarks
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The bookmarks of every book: the local rows (add, rename, delete), and their sync with the server. Pulling and pushing
 * share one lock. Split out of [BookRepositoryImpl] (review R13); the repository still exposes the same calls.
 */
internal class BookmarkStore(
    private val bookmarkDao: BookmarkDao,
    private val bookDao: BookDao,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit,
    private val clock: () -> Long,
    /** The book's server and the source for its type (the repository's lookup). */
    private val serverAndSource: suspend (String) -> Pair<ServerConfig, LibrarySource>,
) {
    fun observeBookmarks(bookId: String): Flow<List<Bookmark>> =
        bookmarkDao.observeForBook(bookId).map { rows -> visibleBookmarks(rows.map { it.toDomain() }) }

    suspend fun addBookmark(bookId: String, positionMs: Long, title: String?): Bookmark {
        val book = bookDao.getById(bookId) ?: error("Unknown book")
        val pos = positionMs.coerceAtLeast(0L)
        val timeSec = pos / 1000
        val newTitle = bookmarkTitleOrDefault(title, pos)
        val now = clock()
        lateinit var saved: Bookmark
        inTransaction {
            val old = bookmarkDao.get(bookId, timeSec)?.toDomain()
            saved = when {
                old == null -> Bookmark(bookId, timeSec, newTitle, now, BookmarkState.PENDING_CREATE)
                // Not yet on the server: it stays a create, with the new title.
                old.state == BookmarkState.PENDING_CREATE -> old.copy(title = newTitle)
                // The server has one at this second (a row waiting to be deleted comes back): its title changes.
                else -> old.copy(title = newTitle, state = BookmarkState.PENDING_RENAME)
            }
            bookmarkDao.upsert(BookmarkEntity.fromDomain(saved, book.serverId))
        }
        return saved
    }

    suspend fun renameBookmark(bookId: String, timeSec: Long, title: String) {
        inTransaction {
            val row = bookmarkDao.get(bookId, timeSec) ?: return@inTransaction
            val old = row.toDomain()
            if (old.state == BookmarkState.PENDING_DELETE) return@inTransaction
            val newTitle = title.trim().ifEmpty { defaultBookmarkTitle(timeSec * 1000) }
            val newState = if (old.state == BookmarkState.PENDING_CREATE) BookmarkState.PENDING_CREATE else BookmarkState.PENDING_RENAME
            bookmarkDao.upsert(row.copy(title = newTitle, state = newState.name))
        }
    }

    suspend fun deleteBookmark(bookId: String, timeSec: Long) {
        inTransaction {
            val row = bookmarkDao.get(bookId, timeSec) ?: return@inTransaction
            when (row.toDomain().state) {
                // The server never heard of it: it must never reach the server.
                BookmarkState.PENDING_CREATE -> bookmarkDao.delete(bookId, timeSec)
                BookmarkState.SYNCED, BookmarkState.PENDING_RENAME ->
                    bookmarkDao.upsert(row.copy(state = BookmarkState.PENDING_DELETE.name))
                BookmarkState.PENDING_DELETE -> Unit
            }
        }
    }

    // A pull works from a snapshot of the server and a push changes what the server holds: they must not overlap, or the
    // pull could drop a row that was just pushed or bring back one that was just deleted. One lock for all servers is enough.
    private val bookmarkSyncLock = Mutex()

    suspend fun pullBookmarks(serverId: String): Result<Unit> =
        bookmarkSyncLock.withLock { pullBookmarksLocked(serverId) }

    suspend fun pushPendingBookmarks(serverId: String): Result<Unit> =
        bookmarkSyncLock.withLock { pushPendingBookmarksLocked(serverId) }

    private suspend fun pullBookmarksLocked(serverId: String): Result<Unit> =
        try {
            val (server, source) = serverAndSource(serverId)
            if (server.source != ServerSource.ABS) {
                Result.success(Unit)
            } else {
                val fromServer = source.fetchBookmarks(server).groupBy { it.bookId }
                // The fetch is done; the local rows are read inside each book's transaction, so an add made meanwhile is merged, not lost.
                val bookIds = (fromServer.keys + bookmarkDao.getByServer(serverId).map { it.bookId }).toSet()
                val cached = bookDao.getByServer(serverId).map { it.id }.toSet()
                for (bookId in bookIds) {
                    inTransaction {
                        val local = bookmarkDao.getByServer(serverId).filter { it.bookId == bookId }.map { it.toDomain() }
                        val merged = if (bookId in cached) {
                            mergeBookmarks(local, fromServer[bookId].orEmpty()).result
                        } else {
                            // Not in the library: no rows from the server, and the synced rows go; pending local changes stay.
                            local.filter { it.state != BookmarkState.SYNCED }
                        }
                        bookmarkDao.deleteForBook(bookId, serverId)
                        bookmarkDao.insertAll(merged.map { BookmarkEntity.fromDomain(it, serverId) })
                    }
                }
                Result.success(Unit)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    fun observePendingBookmarks(): Flow<List<Bookmark>> =
        bookmarkDao.observePending().map { rows -> rows.map { it.toDomain() } }

    private suspend fun pushPendingBookmarksLocked(serverId: String): Result<Unit> =
        try {
            val (server, source) = serverAndSource(serverId)
            if (server.source != ServerSource.ABS) return Result.success(Unit)
            var failure: Throwable? = null
            for (row in bookmarkDao.getPendingByServer(serverId)) {
                try {
                    pushOne(source, server, row)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SignInRequiredException) {
                    return Result.failure(e)
                } catch (e: Exception) {
                    if (failure == null) failure = e
                }
            }
            failure?.let { Result.failure(it) } ?: Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    /** Delivers one row; the row is only settled if it still has the state and title it had when it was read. */
    private suspend fun pushOne(source: LibrarySource, server: ServerConfig, row: BookmarkEntity) {
        val synced = BookmarkState.SYNCED.name
        when (row.toDomain().state) {
            BookmarkState.PENDING_CREATE -> {
                if (!sendOrDropIfGone(row) { source.createBookmark(server, row.bookId, row.timeSec, row.title) }) return
                if (bookmarkDao.updateStateIf(row.bookId, row.timeSec, synced, row.state, row.title) == 0) {
                    val now = bookmarkDao.get(row.bookId, row.timeSec)
                    if (now == null) {
                        // Deleted while the create was on its way: the server has it now, so it goes there too.
                        source.deleteBookmark(server, row.bookId, row.timeSec)
                    } else if (now.state == BookmarkState.PENDING_CREATE.name) {
                        // Renamed while the create was on its way: the server has the old title.
                        bookmarkDao.updateStateIf(row.bookId, row.timeSec, BookmarkState.PENDING_RENAME.name, now.state, now.title)
                    }
                }
            }
            BookmarkState.PENDING_RENAME -> {
                if (!sendOrDropIfGone(row) { source.renameBookmark(server, row.bookId, row.timeSec, row.title) }) return
                bookmarkDao.updateStateIf(row.bookId, row.timeSec, synced, row.state, row.title)
            }
            BookmarkState.PENDING_DELETE -> {
                source.deleteBookmark(server, row.bookId, row.timeSec)
                if (bookmarkDao.deleteIf(row.bookId, row.timeSec, row.state, row.title) == 0) {
                    val now = bookmarkDao.get(row.bookId, row.timeSec)
                    if (now != null && now.state == BookmarkState.PENDING_RENAME.name) {
                        // Brought back while the delete was on its way: the server no longer has it, so it must be created again.
                        bookmarkDao.updateStateIf(row.bookId, row.timeSec, BookmarkState.PENDING_CREATE.name, now.state, now.title)
                    }
                }
            }
            BookmarkState.SYNCED -> Unit
        }
    }

    /**
     * Runs a create or rename. A 404 means the book is gone from the server, so retrying can never work: the row is dropped
     * (if it was not changed meanwhile) and false is returned. Any other failure is thrown.
     */
    private suspend fun sendOrDropIfGone(row: BookmarkEntity, send: suspend () -> Unit): Boolean =
        try {
            send()
            true
        } catch (e: HttpStatusException) {
            if (e.status != HttpStatusCode.NotFound) throw e
            bookmarkDao.deleteIf(row.bookId, row.timeSec, row.state, row.title)
            false
        }
}
