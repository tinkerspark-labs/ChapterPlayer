package com.chapterplayer.domain.browse

/**
 * How the Library's books are ordered. Each has a natural order: newest first for the dates ([RECENTLY_ADDED], [RECENTLY_PLAYED],
 * [RELEASE_DATE], [DOWNLOADED]), longest first for [LENGTH], A to Z for [TITLE] and [AUTHOR]. "Reverse order" flips it.
 */
enum class BrowseSort { RECENTLY_ADDED, RECENTLY_PLAYED, TITLE, AUTHOR, LENGTH, RELEASE_DATE, DOWNLOADED }

/** The sorts the Sort menu offers: [BrowseSort.DOWNLOADED] only where books can be downloaded. */
fun offeredSorts(downloads: Boolean): List<BrowseSort> = BrowseSort.entries.filter { downloads || it != BrowseSort.DOWNLOADED }

private val byTitle = compareBy<BrowseItem>({ titleSortKey(it.book.title) }, { it.book.id })

/** The release year of an entry: its first copy that knows one (the primary first); 0 when none does. */
private fun releaseYear(item: BrowseItem): Long = (item.allSources.firstOrNull { it.book.publishedYear > 0 }?.book?.publishedYear ?: 0).toLong()

/** When an entry was last downloaded: the latest of its copies; 0 when none is on the phone. */
private fun downloadedAt(item: BrowseItem): Long = item.allSources.maxOf { it.downloadedAt }

/**
 * A sort by a number: the books that have one first (largest first, smallest first when [reversed]), then the rest by title. A book
 * has one when [isKnown] says so; without it, when the number is above 0.
 */
private fun byNumber(
    items: List<BrowseItem>,
    reversed: Boolean,
    isKnown: ((BrowseItem) -> Boolean)? = null,
    key: (BrowseItem) -> Long,
): List<BrowseItem> {
    // Each key is worked out once, not at every comparison (a merged entry scans its copies for it).
    val keyed = items.map { it to key(it) }
    val (known, unknown) = keyed.partition { (item, value) -> isKnown?.invoke(item) ?: (value > 0L) }
    val order = if (reversed) compareBy<Pair<BrowseItem, Long>> { it.second } else compareByDescending<Pair<BrowseItem, Long>> { it.second }
    return known.sortedWith(order.thenBy(byTitle) { it.first }).map { it.first } + unknown.map { it.first }.sortedWith(byTitle)
}

/**
 * [items] in the order of [sort]; [reversed] flips the natural order. A book with nothing for the sort (never played, no release
 * year, not downloaded, no known length) stays last either way, by title.
 */
fun sortItems(items: List<BrowseItem>, sort: BrowseSort, reversed: Boolean = false): List<BrowseItem> = when (sort) {
    BrowseSort.TITLE -> items.sortedWith(if (reversed) byTitle.reversed() else byTitle)
    BrowseSort.AUTHOR -> {
        val order = compareBy<BrowseItem> { personSortKey(it.book.author) }.then(byTitle)
        items.sortedWith(if (reversed) order.reversed() else order)
    }
    BrowseSort.RECENTLY_ADDED -> byNumber(items, reversed) { it.book.addedAt }
    // A book with progress but no time still counts as played, ahead of one never played.
    BrowseSort.RECENTLY_PLAYED -> byNumber(items, reversed, isKnown = { it.progress != null }) { it.progress?.lastPlayedAt ?: 0L }
    BrowseSort.LENGTH -> byNumber(items, reversed) { it.book.durationMs }
    BrowseSort.RELEASE_DATE -> byNumber(items, reversed, key = ::releaseYear)
    BrowseSort.DOWNLOADED -> byNumber(items, reversed, key = ::downloadedAt)
}
