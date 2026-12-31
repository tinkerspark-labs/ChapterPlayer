package com.chapterplayer.data.repository

import com.chapterplayer.data.model.SeriesRef
import com.chapterplayer.data.series.NoSeriesFixes
import com.chapterplayer.data.series.SeriesFixRepository
import com.chapterplayer.domain.browse.withSeriesFix
import com.chapterplayer.data.local.dao.BookDao
import com.chapterplayer.data.local.dao.CollectionDao
import com.chapterplayer.data.local.dao.LibraryDao
import com.chapterplayer.data.local.entity.BookEntity
import com.chapterplayer.data.local.entity.CollectionBookEntity
import com.chapterplayer.data.local.entity.CollectionEntity
import com.chapterplayer.data.local.entity.LibraryEntity
import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.BookCollection
import com.chapterplayer.data.model.BookDetails
import com.chapterplayer.data.model.ChapterJson
import com.chapterplayer.data.model.LibraryInfo
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.source.LibrarySource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The local copy of every server's books, collections and libraries: what it shows, how a sync replaces it, and the details
 * call that fills a book's chapters. Split out of [BookRepositoryImpl] (review R13).
 */
internal class LibraryCache(
    private val bookDao: BookDao,
    private val collectionDao: CollectionDao,
    private val libraryDao: LibraryDao,
    private val servers: ServerRepository,
    private val sources: List<LibrarySource>,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit,
    private val clock: () -> Long,
    private val seriesFixes: SeriesFixRepository = NoSeriesFixes,
) {
    suspend fun fillUnknownDurations(durations: Map<String, Long>) {
        val known = durations.filterValues { it > 0L }
        if (known.isEmpty()) return
        // Read and written in one transaction, so a length the details stored meanwhile is never replaced.
        inTransaction {
            for ((id, length) in known) {
                val row = bookDao.getById(id) ?: continue
                if (row.durationMs <= 0L) bookDao.updateDuration(id, length)
            }
        }
    }

    fun observeAllBooks(): Flow<List<AudioBook>> =
        combine(bookDao.observeAll(), seriesFixes.all) { entities, fixes -> entities.map { it.toAudioBook().withSeriesFix(fixes) } }

    fun observeBooksByServer(serverId: String): Flow<List<AudioBook>> =
        combine(bookDao.observeByServer(serverId), seriesFixes.all) { entities, fixes -> entities.map { it.toAudioBook().withSeriesFix(fixes) } }

    fun observeCollections(): Flow<List<BookCollection>> =
        combine(collectionDao.observeCollections(), collectionDao.observeCollectionBooks()) { collections, links ->
            val booksByCollection = links.groupBy { it.serverId to it.collectionId }
            collections.map { collection ->
                val bookIds = booksByCollection[collection.serverId to collection.id].orEmpty()
                    .sortedBy { it.position }
                    .map { it.bookId }
                BookCollection(collection.serverId, collection.id, collection.name, bookIds)
            }
        }

    fun observeLibraries(): Flow<List<LibraryInfo>> =
        libraryDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    /**
     * Fetches everything first and only then replaces the server's cached books, so a
     * failed fetch leaves the existing cache untouched. The server's libraries and collections are
     * replaced in the same pass, but a failure fetching either only keeps the old rows: it never fails the sync.
     * A library whose books could not be read (the others could) keeps its cached books; the books that were read are
     * stored, and the result is then a failure that names the libraries, so the sync shows it.
     */
    suspend fun syncBooksFromServer(server: ServerConfig): Result<Unit> =
        runCatching {
            val source = sources.firstOrNull { it.type == server.source }
                ?: error("No library source for ${server.source}")
            val now = clock()
            val snapshot = source.fetchSnapshot(server)
            val incoming = snapshot.books.map { BookEntity.fromDomain(it, cachedAt = now) }
            val libraries = snapshot.libraries
            val collections = snapshot.collections
            val failed = snapshot.failedLibraries
            // All fetching is done; every write below is one transaction, so a cancel or a crash keeps the old rows.
            inTransaction {
                val cachedRows = bookDao.getByServer(server.id)
                // The library list carries no chapters (and a Plex one no length): keep what details cached for books
                // still on the server.
                val cached = cachedRows.associateBy { it.id }
                val noChapters = ChapterJson.encode(emptyList())
                val books = incoming.map { row ->
                    val old = cached[row.id]
                    if (old == null) row else row.copy(
                        chaptersJson = if (row.chaptersJson == noChapters) old.chaptersJson else row.chaptersJson,
                        durationMs = if (row.durationMs <= 0L) old.durationMs else row.durationMs
                    )
                }
                // A library that could not be read keeps what was cached for it.
                val incomingIds = books.mapTo(HashSet()) { it.id }
                val kept = cachedRows.filter { it.libraryId in failed.keys && it.id !in incomingIds }
                bookDao.deleteByServer(server.id)
                bookDao.insertAll(books + kept)
                if (libraries != null) {
                    libraryDao.deleteForServer(server.id)
                    libraryDao.insertAll(libraries.map { LibraryEntity.fromDomain(it) })
                }
                if (collections != null) {
                    collectionDao.deleteCollectionsForServer(server.id)
                    collectionDao.deleteCollectionBooksForServer(server.id)
                    collectionDao.insertCollections(collections.map { CollectionEntity(it.serverId, it.id, it.name) })
                    collectionDao.insertCollectionBooks(
                        collections.flatMap { collection ->
                            collection.bookIds.mapIndexed { position, bookId ->
                                CollectionBookEntity(collection.serverId, collection.id, bookId, position)
                            }
                        }
                    )
                }
            }
            if (failed.isNotEmpty()) throw IllegalStateException(failed.values.joinToString("; "))
        }

    /** Failure messages name no token or address. */
    suspend fun loadDetails(bookId: String): Result<BookDetails?> =
        try {
            val book = bookDao.getById(bookId) ?: error("Unknown book")
            val server = servers.getById(book.serverId) ?: error("The book's server is no longer configured")
            val source = sources.firstOrNull { it.type == server.source }
                ?: error("No library source for ${server.source}")
            val details = source.fetchBookDetails(server, bookId)
            if (details != null) {
                bookDao.updateChapters(bookId, ChapterJson.encode(details.chapters))
                details.durationMs?.takeIf { it > 0L }?.let { bookDao.updateDuration(bookId, it) }
            }
            // The person's correction comes first on the page too.
            val fix = seriesFixes.all.first()[bookId]
            Result.success(
                if (details == null || fix == null) details else details.copy(
                    series = listOf(SeriesRef(fix.name, fix.number)) +
                        details.series.filterNot { ref ->
                        listOf(fix.name, book.seriesName).any { ref.name.trim().equals(it?.trim(), ignoreCase = true) }
                    },
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    private fun BookEntity.toAudioBook(): AudioBook {
        val chapters = try {
            ChapterJson.decode(chaptersJson)
        } catch (e: Exception) {
            emptyList()
        }
        return toDomain(chapters)
    }
}
