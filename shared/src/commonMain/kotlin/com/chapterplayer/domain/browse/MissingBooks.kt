package com.chapterplayer.domain.browse

/** A book of a series as a saved list names it (from the server or a public catalogue); [sequence] is its number in the series. */
@kotlinx.serialization.Serializable
data class KnownBook(val sequence: Double, val title: String)

/** One place in a series: an owned book ([owned] set) or a missing one ([owned] null, named by [title]). [isNext] marks the Next in series card's book. */
data class SeriesSlot(
    val sequence: Double?,
    val title: String,
    val owned: BrowseItem?,
    val isNext: Boolean = false,
    /** The last number a boxed set covers ("Books 1-3" is 1.0 to 3.0); null for a single book. */
    val end: Double? = null,
) {
    val isMissing: Boolean get() = owned == null
}

/** The series page: [slots] in series order, and [next], the missing book the Next in series card shows (null: no card). */
data class SeriesView(val slots: List<SeriesSlot>, val next: SeriesSlot?)

private fun sequenceOf(item: BrowseItem): Double? =
    item.book.seriesSequence?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: rangeOf(item)?.first?.toDouble()

/** The books a boxed set holds: from its title ("Books 1-3") or from a series number that is a range ("#1-3"). */
private fun rangeOf(item: BrowseItem): IntRange? =
    boxedRange(item.book.title) ?: item.book.seriesSequence?.let { rangeAfter(it.lowercase(), 0) }

/** Every number an owned book stands for: its own, and for a boxed set all the books in its title. */
private fun coveredNumbers(item: BrowseItem): Set<Double> =
    (listOfNotNull(sequenceOf(item)) + (rangeOf(item)?.map { it.toDouble() }.orEmpty())).toSet()

/**
 * The books a boxed set holds, read from its title: "Books 1-3", "Books 1 to 3", "Volumes 4 through 6". Null for an ordinary
 * title, or when the range is not a few whole numbers going up.
 */
internal fun boxedRange(title: String): IntRange? {
    val t = title.lowercase()
    for (marker in listOf("books", "book", "volumes", "volume", "vols.", "vol.")) {
        var from = 0
        while (true) {
            val at = t.indexOf(marker, from)
            if (at < 0) break
            from = at + marker.length
            rangeAfter(t, from)?.let { return it }
        }
    }
    return null
}

private fun rangeAfter(t: String, start: Int): IntRange? {
    var i = start
    fun skipSpaces() { while (i < t.length && t[i] == ' ') i++ }
    fun number(): Int? {
        val s = i
        while (i < t.length && t[i].isDigit()) i++
        return if (i > s && i - s <= 3) t.substring(s, i).toInt() else null
    }
    skipSpaces()
    val a = number() ?: return null
    skipSpaces()
    when {
        t.startsWith("through", i) -> i += "through".length
        t.startsWith("to", i) -> i += "to".length
        i < t.length && t[i] in "-–—" -> i++
        else -> return null
    }
    skipSpaces()
    val b = number() ?: return null
    return if (b > a && b - a <= MAX_BOX) a..b else null
}

internal const val MAX_BOX = 30

private fun started(item: BrowseItem): Boolean = item.progress?.let { it.isFinished || it.positionMs > 0 } == true

/** Lower-case letters and digits only, without a "(Unabridged)" style note or a leading "the", so titles compare across sources. */
internal fun titleKey(title: String): String =
    title.replace(Regex("[(][^)]*[)]"), "").lowercase().filter { it.isLetterOrDigit() }.removePrefix("the")

/**
 * The series page for [group] (the person's books of one series, see [groupBySeries]) and the [known] books of that series.
 * A known book counts as owned, and is not listed, when an owned book has its number or its title (a number in doubt means
 * owned: a wrong "missing" is worse than a missed one). The Next card exists only once the series is started, any owned book
 * with progress, and shows the first missing book after the furthest started book that has a number.
 */
fun seriesView(group: BookGroup, known: List<KnownBook>): SeriesView {
    val owned = group.items
    val ownedNumbers = owned.flatMap { coveredNumbers(it) }.toSet()
    val ownedTitles = owned.map { titleKey(it.book.title) }.toSet()
    val missing = known
        .filter { it.sequence !in ownedNumbers && titleKey(it.title) !in ownedTitles }
        .distinctBy { it.sequence }
        .map { SeriesSlot(it.sequence, it.title, null) }
    val furthest = owned.filter(::started).flatMap { coveredNumbers(it) }.maxOrNull()
    val next = furthest?.let { f -> missing.filter { it.sequence!! > f }.minByOrNull { it.sequence!! } }
    val slots = (owned.map { SeriesSlot(sequenceOf(it), it.book.title, it, end = rangeOf(it)?.last?.toDouble()) } + missing)
        .sortedWith(compareBy<SeriesSlot> { it.sequence == null }.thenBy { it.sequence ?: 0.0 }) // stable: unnumbered owned keep group order
        .map { if (it === next) it.copy(isNext = true) else it }
    return SeriesView(slots, next?.copy(isNext = true))
}
