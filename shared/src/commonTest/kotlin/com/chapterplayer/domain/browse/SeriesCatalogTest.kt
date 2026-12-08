package com.chapterplayer.domain.browse

import kotlin.test.Test
import kotlin.test.assertEquals

class SeriesCatalogTest {
    private fun match(title: String, series: String?, number: String?) =
        BookMatch(title, if (series == null) emptyList() else listOf(series to number))

    @Test
    fun `only results of the wanted series with a number are kept in order`() {
        val results = listOf(
            match("Three", "Saga", "3"),
            match("One", "Saga", "1"),
            match("Radio One", "Saga (radio plays)", "1"),
            match("Standalone", null, null),
            match("No number", "Saga", null),
            match("Two", "saga ", "2"),
        )
        assertEquals(listOf("One", "Two", "Three"), knownBooksOf("Saga", results).map { it.title })
    }

    @Test
    fun `the series name may carry a number and a repeated number keeps the first`() {
        val results = listOf(match("One", "Saga", "1"), match("One again", "Saga", "1.0"))
        assertEquals(listOf("One"), knownBooksOf("Saga #2", results).map { it.title })
    }

    @Test
    fun `a book in two series is read for the wanted one`() {
        val both = BookMatch("Shared", listOf("Other" to "7", "Saga" to "4"))
        assertEquals(listOf(KnownBook(4.0, "Shared")), knownBooksOf("Saga", listOf(both)))
    }
}
