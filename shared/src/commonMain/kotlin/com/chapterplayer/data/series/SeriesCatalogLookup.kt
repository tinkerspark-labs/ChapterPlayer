package com.chapterplayer.data.series

import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.remote.abs.AbsApiService
import com.chapterplayer.data.remote.abs.AbsAuthorizer
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.domain.browse.AudibleStore
import com.chapterplayer.domain.browse.BookMatch
import com.chapterplayer.domain.browse.KnownBook
import com.chapterplayer.domain.browse.knownBooksOf
import com.chapterplayer.domain.browse.parseSeriesName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlin.time.Clock

/**
 * Fills the saved list of a series' known books (review: missing books in a series). Only when the person turned the
 * setting on, only for an Audiobookshelf server, and at most once a week per series (a day after a failed try). The
 * app sends the series name and author to the person's own server, which asks its metadata provider; nothing else.
 * A lookup that fails saves nothing new and shows no error.
 */
class SeriesCatalogLookup(
    private val servers: ServerRepository,
    private val authorizer: AbsAuthorizer,
    private val api: AbsApiService,
    private val store: SeriesCatalogRepository,
    private val settings: AppSettings,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    suspend fun refreshIfStale(serverId: String, seriesKey: String, seriesName: String, author: String?) {
        if (!settings.missingBooksLookup.first()) return
        val server = servers.getById(serverId)?.takeIf { it.source == ServerSource.ABS } ?: return
        val key = seriesCatalogKey(serverId, seriesKey)
        val saved = store.lists.first()[key]
        val now = nowMs()
        if (saved != null && now - saved.fetchedAtMs < WEEK_MS) return
        val name = parseSeriesName(seriesName)?.name ?: seriesName
        val chosen = settings.audibleStore.first()
        try {
            authorizer.authorized(server) { bearer ->
                suspend fun known(title: String, provider: String, withAuthor: Boolean = true): List<KnownBook> {
                    val results = api.searchBooks(server.baseUrl, bearer, title, author.takeIf { withAuthor }, provider)
                    return knownBooksOf(name, results.mapNotNull { r ->
                        r.title?.let { BookMatch(it, r.series.orEmpty().mapNotNull { s -> s.series?.let { n -> n to s.sequence } }) }
                    })
                }
                // First pass: the series name in the chosen store. Backup when it finds nothing: the United States store.
                var found = known(name, chosen.provider)
                if (found.isEmpty() && chosen != AudibleStore.US) found = known(name, AudibleStore.US.provider)
                // A search answers about ten books, so a long series has gaps: ask for each missing number by name (a few at most).
                val have = found.map { it.sequence }.toSet()
                val gaps = (1..(found.maxOfOrNull { it.sequence }?.toInt() ?: 0)).filter { it.toDouble() !in have }.take(MAX_GAP_SEARCHES)
                for (n in gaps) found = (found + known("$name book $n", chosen.provider)).distinctBy { it.sequence }.sortedBy { it.sequence }
                store.put(key, StoredSeries(now, found))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Retry tomorrow: keep what was saved (or nothing), only move the time.
            store.put(key, StoredSeries(now - (WEEK_MS - DAY_MS), saved?.books.orEmpty()))
        }
    }

    private companion object {
        const val MAX_GAP_SEARCHES = 6
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val WEEK_MS = 7 * DAY_MS
    }
}
