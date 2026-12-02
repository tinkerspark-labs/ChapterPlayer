package com.chapterplayer.domain.browse

import com.chapterplayer.data.model.AudioBook
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * "Merge with…" puts the books most likely to be the same book first. The score of another book against the one on screen
 * (up to 1 for the title; the author and the length scale it, so they cannot make a weak title match a strong one; only the order
 * and the two limits below matter):
 *  - the titles: how many words and letter pairs they share, once the article, "(Unabridged)", accents and punctuation are gone;
 *    one title inside the other as a subtitle or series prefix ("Name: A Subtitle", "Series 2: Name") counts as a close match, but
 *    "Dune" inside "Dune Messiah" does not: the longer title has to mark the extra part with a colon, dash or bracket;
 *  - a different volume number ("Name 2" against "Name 3", or "Name") is a different book, so such a pair never reads as likely;
 *  - the same author raises the score, a different one lowers it, and a length within 5% raises it a little.
 * A merged candidate takes the score of its best-matching copy. At 0.7 and up the row says "Likely the same book"; from 0.4 up it
 * stays above the alphabetical list without a label; the rest are listed by title as before.
 */

/** From this score a book reads as the same book ("Likely the same book"). */
const val LIKELY_MERGE_SCORE = 0.7

/** From this score a book is listed above the alphabetical rest, without a label. */
const val POSSIBLE_MERGE_SCORE = 0.4

private const val VOLUME_MISMATCH_CAP = 0.55
private const val AUTHOR_BONUS = 0.15
private const val LENGTH_BONUS = 0.10
private const val AUTHOR_MISMATCH_FACTOR = 0.85
private const val SAME_AUTHOR_FLOOR = 0.45
private const val AUTHOR_OVERLAP = 0.5
private const val LENGTH_CLOSE = 0.05
private const val MIN_CONTAINED_CHARS = 4
private const val CONTAINED_BASE = 0.8
private const val FIRST_YEAR = 1900
private const val LAST_YEAR = 2099
private const val YEAR_DIGITS = 4

private val WORD_SPLIT = Regex("""[^\p{L}\p{N}]+""")
private val SKIPPED_WORDS = setOf("the", "a", "an", "abridged", "unabridged", "edition")
private val AUTHOR_FILLER = setOf("and", "the")
private val SUBTITLE_MARKS = listOf(":", " - ", " – ", " — ", "(", "[")

/** A title as the score reads it: the letters and digits (for the pairs), the words in order, and the volume numbers apart. */
private class TitleFeatures(val raw: String) {
    val chars: String = normalisedTitle(raw)
    val pairs: Set<String> = chars.windowed(2).toSet()
    val order: List<String>
    val words: Set<String>
    val numbers: Set<String>
    val tokens: Set<String>

    init {
        order = foldAccents(raw).split(WORD_SPLIT).filter { it.isNotEmpty() && it !in SKIPPED_WORDS }
        val (digits, letters) = order.partition { part -> part.all { it.isDigit() } }
        // A year ("Name (2019 Edition)") is not a volume number.
        numbers = digits.filterNot { it.length == YEAR_DIGITS && it.toInt() in FIRST_YEAR..LAST_YEAR }.toSet()
        words = letters.toSet()
        tokens = words + numbers
    }

    /** The extra part of this title is set apart from the rest by a colon, a dash or a bracket. */
    val hasSubtitleMark: Boolean get() = SUBTITLE_MARKS.any { raw.contains(it) }
}

private fun dice(a: Set<String>, b: Set<String>): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    return 2.0 * a.count { it in b } / (a.size + b.size)
}

/** Whether [run] appears in this list as a stretch of whole words, in order. */
private fun List<String>.containsRun(run: List<String>): Boolean =
    run.isNotEmpty() && run.size <= size && (0..size - run.size).any { start -> subList(start, start + run.size) == run }

/** The titles' score before anything else is looked at. */
private fun titleScore(a: TitleFeatures, b: TitleFeatures): Double {
    if (a.chars.isEmpty() || b.chars.isEmpty()) return 0.0
    if (a.chars == b.chars) return 1.0
    var score = 0.5 * dice(a.tokens, b.tokens) + 0.5 * dice(a.pairs, b.pairs)
    val (shorter, longer) = if (a.order.size <= b.order.size) a to b else b to a
    if (shorter.chars.length >= MIN_CONTAINED_CHARS && longer.hasSubtitleMark && longer.order.containsRun(shorter.order)) {
        score = max(score, CONTAINED_BASE + (1.0 - CONTAINED_BASE) * shorter.chars.length / longer.chars.length)
    }
    return score
}

/**
 * Different volume numbers: "Name 2" and "Name 3" (both numbered and different), or "Name" and "Name 2" with nothing else to tell
 * the titles apart. A title with more words around it ("Name 2: The Real Title" against "The Real Title") is a series prefix,
 * not a mismatch, as long as one of the two has no number.
 */
private fun volumeMismatch(a: TitleFeatures, b: TitleFeatures): Boolean {
    if (a.numbers == b.numbers) return false
    if (a.numbers.isNotEmpty() && b.numbers.isNotEmpty()) return true
    val oneInsideOther = (a.words.size < b.words.size && b.words.containsAll(a.words)) ||
        (b.words.size < a.words.size && a.words.containsAll(b.words))
    return !oneInsideOther
}

/** How alike two titles read, from 0.0 (nothing shared) to 1.0 (the same once the article, edition mark, accents and punctuation are gone). */
internal fun titleSimilarity(a: String, b: String): Double {
    val x = TitleFeatures(a)
    val y = TitleFeatures(b)
    val score = titleScore(x, y)
    return if (volumeMismatch(x, y)) min(score, VOLUME_MISMATCH_CAP) else score
}

private fun authorWords(author: String): Set<String> =
    foldAccents(author).split(WORD_SPLIT).filter { it.length > 1 && it !in AUTHOR_FILLER }.toSet()

private fun lengthsClose(a: Long, b: Long): Boolean = a > 0L && b > 0L && abs(a - b) <= max(a, b) * LENGTH_CLOSE

/**
 * One book "Merge with…" offers, with how likely it is the same book as the one on screen. [matchedTitle] is the title of the
 * copy that matched (a merged book is scored by its best copy), which may not be the title the row shows.
 */
class MergeSuggestion(
    val entry: BrowseItem,
    val score: Double,
    val sameAuthor: Boolean,
    val similarLength: Boolean,
    val matchedTitle: String = entry.book.title,
) {
    /** Reads as the same book: the row says so. */
    val likely: Boolean get() = score >= LIKELY_MERGE_SCORE

    /** Worth listing above the alphabetical rest. */
    val possible: Boolean get() = score >= POSSIBLE_MERGE_SCORE

    /** The line under a likely book's title ("Likely the same book · same author · similar length"); null for any other. */
    val note: String?
        get() = if (!likely) null else listOfNotNull(
            "Likely the same book",
            "matches \"$matchedTitle\"".takeIf { matchedTitle != entry.book.title },
            "same author".takeIf { sameAuthor },
            "similar length".takeIf { similarLength },
        ).joinToString(" · ")
}

private class CurrentBook(book: AudioBook) {
    val title = TitleFeatures(book.title)
    val authors = authorWords(book.author)
    val length = book.durationMs
}

private fun suggestion(entry: BrowseItem, book: AudioBook, current: CurrentBook): MergeSuggestion {
    val other = TitleFeatures(book.title)
    var score = titleScore(current.title, other)
    val authors = authorWords(book.author)
    val known = current.authors.isNotEmpty() && authors.isNotEmpty()
    val sameAuthor = known && current.authors.count { it in authors }.toDouble() / (current.authors + authors).size >= AUTHOR_OVERLAP
    val similarLength = lengthsClose(current.length, book.durationMs)
    if (sameAuthor) score *= 1.0 + AUTHOR_BONUS else if (known) score *= AUTHOR_MISMATCH_FACTOR
    if (similarLength) score *= 1.0 + LENGTH_BONUS
    // The same author at the same length is worth a look even when the titles read differently.
    if (sameAuthor && similarLength) score = max(score, SAME_AUTHOR_FLOOR)
    if (volumeMismatch(current.title, other)) score = min(score, VOLUME_MISMATCH_CAP)
    return MergeSuggestion(entry, score, sameAuthor, similarLength, book.title)
}

/**
 * The books "Merge with…" offers for [current]: entries of [all] with no member on a server [current] is already on (a group holds
 * one book per server), matching [query] like Search does (every entry for a blank query). The books that look like the same book
 * come first, the best match first; the rest follow by title.
 */
fun rankedMergeCandidates(all: List<BrowseItem>, current: BrowseItem, query: String): List<MergeSuggestion> {
    val taken = current.serverIds
    val ownIds = current.allSources.mapTo(HashSet()) { it.book.id }
    val open = all.filter { entry -> entry.allSources.none { it.book.id in ownIds } && entry.serverIds.none { it in taken } }
    val matching = if (query.isBlank()) open else searchItems(open, query)
    val here = CurrentBook(current.book)
    val scored = matching.map { entry ->
        entry.allSources.map { suggestion(entry, it.book, here) }.maxByOrNull { it.score } ?: MergeSuggestion(entry, 0.0, false, false)
    }
    val (near, rest) = scored.partition { it.possible }
    return near.sortedWith(compareByDescending<MergeSuggestion> { it.score }.thenBy { titleSortKey(it.entry.book.title) }.thenBy { it.entry.book.id }) +
        rest.sortedWith(compareBy({ titleSortKey(it.entry.book.title) }, { it.entry.book.id }))
}
