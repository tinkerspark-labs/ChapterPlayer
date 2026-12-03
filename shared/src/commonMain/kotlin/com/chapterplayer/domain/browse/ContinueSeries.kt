package com.chapterplayer.domain.browse

/**
 * A series taken off the Continue Series shelf. [key] is `<server id>|<series key>`: the server whose copy gave the
 * series (see [seriesServerId]), then the trimmed, lower-case series name that [groupBySeries] groups by. [playedAtMs]
 * is the series' latest listening time at the removal, and [title] its name as the shelf shows it.
 */
data class SeriesRemoval(val key: String, val title: String, val playedAtMs: Long)

private class Candidate(val item: BrowseItem, val key: String, val title: String, val playedAtMs: Long)

/**
 * Returns a list of candidate books to continue a series, suggesting the next unplayed book
 * in a series after the most advanced book in that series has been completed.
 *
 * @param items The list of all available browse items.
 * @param excludeBookId An optional book ID to be removed from the resulting list.
 * @param hidden Series the person took off the shelf (see [SeriesRemoval.key]), each with its latest listening time at
 * the removal. A series stays off the shelf until something in it is played or marked later than that time.
 * @return A list of items representing the next book to read in various series, ordered by recent activity.
 */
fun continueSeries(
    items: List<BrowseItem>,
    excludeBookId: String? = null,
    hidden: Map<String, Long> = emptyMap(),
): List<BrowseItem> =
    continueCandidates(items)
        .filter { candidate -> hidden[candidate.key]?.let { candidate.playedAtMs <= it } != true }
        .filter { excludeBookId == null || it.item.book.id != excludeBookId }
        .map { it.item }

/**
 * The removal for the series whose shelf tile is [bookId] (the entry's book id), or null when that book is not a tile
 * of the shelf now. Looks at every series, hidden or not, so it can also be asked after another tile was removed.
 */
fun continueSeriesRemoval(items: List<BrowseItem>, bookId: String): SeriesRemoval? =
    continueCandidates(items)
        .firstOrNull { it.item.book.id == bookId }
        ?.let { SeriesRemoval(it.key, it.title, it.playedAtMs) }

/** One candidate for each series being read, ordered by recent activity (hidden series included). */
private fun continueCandidates(items: List<BrowseItem>): List<Candidate> {
    // Group by serverId to ensure series are never merged across different servers
    // A merged book counts on the server whose copy gave its series (see seriesServerId).
    val itemsByServer = items.groupBy { it.seriesServerId }
    val candidates = mutableListOf<Candidate>()

    for ((serverId, serverItems) in itemsByServer) {
        val groups = groupBySeries(serverItems)
        for (group in groups) {
            val groupItems = group.items

            // Determine which books have been "touched" (played or finished)
            val touchedIndices = groupItems.indices.filter { i ->
                val p = groupItems[i].progress
                p != null && (p.isFinished || p.positionMs > 0)
            }

            if (touchedIndices.isEmpty()) continue

            // Find the last touched book in the sequence
            val lastTouchedIdx = touchedIndices.last()
            val lastTouchedBook = groupItems[lastTouchedIdx]

            // We only suggest a next book if the most advanced book is actually finished
            if (lastTouchedBook.progress?.isFinished != true) continue

            // The candidate is the first book after the last touched book that hasn't been touched yet
            var candidateIdx: Int? = null
            for (i in (lastTouchedIdx + 1) until groupItems.size) {
                val p = groupItems[i].progress
                if (p == null || (p.positionMs == 0L && !p.isFinished)) {
                    candidateIdx = i
                    break
                }
            }

            if (candidateIdx != null) {
                val candidate = groupItems[candidateIdx]
                // Find the maximum lastPlayedAt in this series for sorting
                val maxPlayedAt = groupItems.mapNotNull { it.progress?.lastPlayedAt }.maxOrNull() ?: 0L
                val title = parseSeriesName(group.title)?.name ?: group.title
                candidates.add(Candidate(candidate, "$serverId|${group.key}", title, maxPlayedAt))
            }
        }
    }

    return candidates.sortedWith(compareByDescending<Candidate> { it.playedAtMs }.thenBy { it.item.book.id })
}
