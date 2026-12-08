package com.chapterplayer.domain.browse

/** A search result as the rules read it: a title and the series (name and number text) it belongs to. */
data class BookMatch(val title: String, val series: List<Pair<String, String?>>)

/**
 * The books of [seriesName] in [matches]: results that name that series (compared without case or spacing, and without a
 * trailing "#number") with a number that reads as a number. A repeated number keeps the first. Results about other series,
 * such as a radio-play edition, or without a number are left out.
 */
fun knownBooksOf(seriesName: String, matches: List<BookMatch>): List<KnownBook> {
    val wanted = seriesKey(seriesName)
    return matches.mapNotNull { match ->
        val number = match.series
            .firstOrNull { seriesKey(it.first) == wanted }?.second?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
        if (number == null || match.title.isBlank()) null else KnownBook(number, match.title.trim())
    }.distinctBy { it.sequence }.sortedBy { it.sequence }
}

private fun seriesKey(name: String): String = (parseSeriesName(name)?.name ?: name).lowercase().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
