package com.chapterplayer.domain.browse

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.SeriesRef
import kotlinx.serialization.Serializable

/** The person's correction of a book's series: it wins over the server's until they choose the server's again. */
@Serializable
data class SeriesFix(val name: String, val number: String?)

private val NUMBER = Regex("""(\d+(\.\d+)?(-\d+)?)?""")

/** Blank, "3", "3.5" or a box set "1-3". */
fun validSeriesNumber(text: String): Boolean = NUMBER.matches(text.trim())

fun AudioBook.withSeriesFix(fixes: Map<String, SeriesFix>): AudioBook =
    fixes[id]?.let { copy(seriesName = it.name, seriesSequence = it.number) } ?: this

/** Audiobookshelf lists the book under [names], none of them the series the app was editing: nothing was written. */
class SeriesNotMatchedException(val names: List<String>) : Exception("The series is not on the server")

/**
 * The whole series list to send to Audiobookshelf, which removes every series left out. At most one entry changes and
 * the rest go back exactly as the server wrote them: the one called [name], else (a rename) the first of [replaced], the
 * names the edited series has had, the latest first. Null when the app thought the book was in a series the server does
 * not list (two series joined into one name, or renamed elsewhere): writing would invent a series.
 */
fun seriesWrite(current: List<SeriesRef>, replaced: List<String>, name: String, number: String?): List<SeriesRef>? {
    fun find(text: String): Int? =
        current.indexOfFirst { it.name.equals(text, ignoreCase = true) }.takeIf { it >= 0 }
            ?: current.indexOfFirst { it.name.trim().equals(text.trim(), ignoreCase = true) }.takeIf { it >= 0 }

    fun changed(at: Int, to: SeriesRef) = current.mapIndexed { i, ref -> if (i == at) to else ref }

    // The server's own spelling of a kept name: it matches names without trimming them.
    find(name)?.let { return changed(it, SeriesRef(current[it].name, number)) }
    replaced.firstNotNullOfOrNull(::find)?.let { return changed(it, SeriesRef(name, number)) }
    return if (current.isEmpty() || replaced.isEmpty()) listOf(SeriesRef(name, number)) + current else null
}
