package com.chapterplayer.data.series

import com.chapterplayer.data.model.ServerConfig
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
import com.chapterplayer.domain.browse.seriesCatalogKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlin.time.Clock

/**
 * Fills the saved list of a series' known books (review: missing books in a series). Only when the person turned the
 * setting on, and at most once a week per series (a day after a failed try). A chain: the person's Audiobookshelf server
 * first (it asks its metadata provider), then each of [fallbacks] (Audible's public catalogue); each step runs only when
 * the one before found nothing, and a step that fails moves on to the next. Only the series name (and, to the person's own
 * server, the author) is sent. A lookup that fails saves nothing new and shows no error.
 */
class SeriesCatalogLookup(
    private val servers: ServerRepository,
    private val authorizer: AbsAuthorizer,
    private val api: AbsApiService,
    private val store: SeriesCatalogRepository,
    private val settings: AppSettings,
    private val fallbacks: List<SeriesSource> = emptyList(),
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    suspend fun refreshIfStale(serverId: String, seriesKey: String, seriesName: String, author: String?) {
        if (!settings.missingBooksLookup.first()) return
        val server = servers.getById(serverId) ?: return
        val key = seriesCatalogKey(serverId, seriesKey)
        val saved = store.lists.first()[key]
        val now = nowMs()
        if (saved != null && now - saved.fetchedAtMs < WEEK_MS) return
        val name = parseSeriesName(seriesName)?.name ?: seriesName
        var found = emptyList<KnownBook>()
        var failed = false
        val steps = buildList<SeriesSource> {
            if (server.source == ServerSource.ABS) add { n, a -> viaServer(server, n, a) }
            addAll(fallbacks)
        }
        for (step in steps) {
            if (found.isNotEmpty()) break
            try {
                found = step.find(name, author)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failed = true
            }
        }
        // Everything failed: retry tomorrow, keep what was saved (or nothing), only move the time.
        if (found.isEmpty() && failed) store.put(key, StoredSeries(now - (WEEK_MS - DAY_MS), saved?.books.orEmpty()))
        else store.put(key, StoredSeries(now, found))
    }

    private suspend fun viaServer(server: ServerConfig, name: String, author: String?): List<KnownBook> {
        val chosen = settings.audibleStore.first()
        return authorizer.authorized(server) { bearer ->
            suspend fun known(title: String, provider: String): List<KnownBook> {
                val results = api.searchBooks(server.baseUrl, bearer, title, author, provider)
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
            found
        }
    }

    private companion object {
        const val MAX_GAP_SEARCHES = 6
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val WEEK_MS = 7 * DAY_MS
    }
}
