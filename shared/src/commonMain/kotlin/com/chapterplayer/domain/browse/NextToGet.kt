package com.chapterplayer.domain.browse

/** The key of a series' saved list: the server whose copy gave the series, then the series key the groups use. */
fun seriesCatalogKey(serverId: String, seriesKey: String) = "$serverId|$seriesKey"

/** A missing book for Home's "Next in your series" shelf: [slot] is the book, [seriesTitle] its series, [author] the series' author.
 * [playedAtMs] is the series' latest listening time, which a hide is compared with. */
data class NextToGet(val key: String, val seriesTitle: String, val slot: SeriesSlot, val author: String?, val playedAtMs: Long = 0L)

/** A series with a played book: where its saved list lives, and what to ask for. */
data class StartedSeries(val serverId: String, val seriesKey: String, val title: String, val author: String?)

/** The started series (any book with progress), the one played most recently first. */
fun startedSeries(items: List<BrowseItem>): List<StartedSeries> {
    class Found(val series: StartedSeries, val playedAtMs: Long)
    val found = mutableListOf<Found>()
    for ((serverId, serverItems) in items.groupBy { it.seriesServerId }) {
        for (group in groupBySeries(serverItems)) {
            val played = group.items.mapNotNull { it.progress }.filter { it.isFinished || it.positionMs > 0 }
            if (played.isEmpty()) continue
            found += Found(StartedSeries(serverId, group.key, group.title, group.items.firstOrNull()?.book?.author), played.maxOf { it.lastPlayedAt })
        }
    }
    return found.sortedWith(compareByDescending<Found> { it.playedAtMs }.thenBy { it.series.seriesKey }).map { it.series }
}

/**
 * One missing book for each started series whose saved list ([known], by [seriesCatalogKey]) names a book after the furthest
 * one started (the Next in series card of the series page, see [seriesView]), the series played most recently first.
 * A series in [hidden] (by [seriesCatalogKey], with its latest listening time at the hide) stays off until something in it is
 * played or marked later than that time.
 */
fun nextToGet(items: List<BrowseItem>, known: Map<String, List<KnownBook>>, hidden: Map<String, Long> = emptyMap()): List<NextToGet> {
    class Found(val next: NextToGet, val playedAtMs: Long)
    val found = items.groupBy { it.seriesServerId }.flatMap { (serverId, serverItems) ->
        groupBySeries(serverItems).mapNotNull { group ->
            val key = seriesCatalogKey(serverId, group.key)
            val next = known[key]?.let { seriesView(group, it).next } ?: return@mapNotNull null
            val title = parseSeriesName(group.title)?.name ?: group.title
            val playedAt = group.items.mapNotNull { it.progress?.lastPlayedAt }.maxOrNull() ?: 0L
            if (hidden[key]?.let { playedAt <= it } == true) return@mapNotNull null
            Found(NextToGet(key, title, next, group.items.firstOrNull()?.book?.author, playedAt), playedAt)
        }
    }
    return found.sortedWith(compareByDescending<Found> { it.playedAtMs }.thenBy { it.next.key }).map { it.next }
}
