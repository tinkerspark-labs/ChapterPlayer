package com.chapterplayer.domain.browse

/** What the "Series and number" dialog checks against: the whole merged list and the entry being edited. */
data class SeriesShelf(val all: List<BrowseItem> = emptyList(), val current: BrowseItem? = null)

private fun sameSeries(a: String?, b: String) = a != null && a.trim().equals(b.trim(), ignoreCase = true)

/** Every series of the library once, [current]'s author's first, then by name. */
// shortcut: two unnumbered series on one book arrive as one joined name and are offered that way.
fun seriesNames(all: List<BrowseItem>, current: BrowseItem): List<String> {
    val (own, other) = all.filter { !it.book.seriesName.isNullOrBlank() }
        .partition { authorsAgree(it.book.author, current.book.author) }
    fun names(items: List<BrowseItem>) = items.map { it.book.seriesName!!.trim() }.sortedBy { it.lowercase() }
    return (names(own) + names(other)).distinctBy { it.lowercase() }
}

/** The [names] to offer while [typed] is in the box; all of them for a blank box or a whole name. */
fun matchingSeries(names: List<String>, typed: String): List<String> {
    val text = typed.trim()
    if (names.any { sameSeries(it, text) }) return names
    return names.filter { it.contains(text, ignoreCase = true) }
}

/** The other entry already at [number] of series [name]; only an exact number, so a box set "1-3" is not book 2. */
fun seriesNumberHolder(all: List<BrowseItem>, current: BrowseItem, name: String, number: String): BrowseItem? {
    val wanted = number.trim()
    if (wanted.isEmpty()) return null
    val own = current.allSources.mapTo(HashSet()) { it.book.id }
    return all.firstOrNull { entry ->
        val taken = entry.book.seriesSequence?.trim()
        entry.allSources.none { it.book.id in own } && sameSeries(entry.book.seriesName, name) && taken != null &&
            (taken == wanted || taken.toDoubleOrNull()?.let { it == wanted.toDoubleOrNull() } == true)
    }
}
