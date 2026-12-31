package com.chapterplayer.data.series

import com.chapterplayer.data.local.dao.BookDao
import com.chapterplayer.data.merge.BookMergeRepository
import com.chapterplayer.data.remote.HttpStatusException
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.source.LibrarySource
import com.chapterplayer.domain.browse.SeriesFix
import com.chapterplayer.domain.browse.SeriesNotMatchedException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** The servers' side of a correction. */
interface SeriesServers {
    /** The series name the library last read for a book. */
    suspend fun syncedName(bookId: String): String?

    /** False when the book's server is never written. */
    suspend fun write(bookId: String, replaced: List<String>, fix: SeriesFix): Boolean
}

class LibrarySeriesServers(
    private val books: BookDao,
    private val servers: ServerRepository,
    private val sources: List<LibrarySource>,
) : SeriesServers {
    override suspend fun syncedName(bookId: String) = books.getById(bookId)?.seriesName

    override suspend fun write(bookId: String, replaced: List<String>, fix: SeriesFix): Boolean {
        val server = books.getById(bookId)?.let { servers.getById(it.serverId) } ?: return false
        val source = sources.firstOrNull { it.type == server.source } ?: return false
        return source.saveSeries(server, bookId, replaced, fix)
    }
}

/**
 * Saves a series correction: in the app first, so the book moves at once, then to each copy's server that takes it.
 */
class SeriesCorrector(
    private val fixes: SeriesFixRepository,
    private val servers: SeriesServers,
    private val merges: BookMergeRepository,
) {
    val corrected = fixes.all

    /** Returns what to tell the person. A failed server write is not retried; saving again retries it. */
    suspend fun save(bookIds: List<String>, name: String, number: String): String {
        val fix = SeriesFix(name.trim(), number.trim().ifEmpty { null })
        val before = fixes.all.first()
        fixes.set(bookIds, fix)
        var written = false
        var problem: String? = null
        for (id in bookIds) {
            try {
                // Both the earlier correction and the server's name: a save before the next sync leaves either there.
                if (servers.write(id, listOfNotNull(before[id]?.name, servers.syncedName(id)), fix)) written = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = problemText(e)
            }
        }
        return when {
            problem != null && written -> "Saved to Audiobookshelf, but not for every copy: $problem"
            problem != null -> "Saved in the app only: $problem"
            written -> "Saved to Audiobookshelf."
            else -> "Saved in the app. No Audiobookshelf copy to update."
        }
    }

    /**
     * [otherIds] is the same book as this one ([bookIds]): shown as one from now on, and this one gets the series. The
     * other copy is not written.
     */
    suspend fun merge(bookIds: List<String>, otherIds: List<String>, name: String, number: String): String {
        merges.merge(bookIds.first(), otherIds.first(), bookIds, otherIds)
        return "Merged. " + save(bookIds, name, number)
    }

    private fun problemText(e: Exception) = when {
        e is SeriesNotMatchedException ->
            "Audiobookshelf lists this book under ${e.names.joinToString("; ")}. Save again with one of those names."
        (e as? HttpStatusException)?.status == HttpStatusCode.Forbidden -> "your account may not edit books on Audiobookshelf."
        else -> "Audiobookshelf could not be updated. Save again to retry."
    }

    suspend fun reset(bookIds: List<String>) = fixes.remove(bookIds)
}
