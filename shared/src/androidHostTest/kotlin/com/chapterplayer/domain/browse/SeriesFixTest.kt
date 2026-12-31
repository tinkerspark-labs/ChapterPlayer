package com.chapterplayer.domain.browse

import com.chapterplayer.data.model.SeriesRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SeriesFixTest {
    private val current = listOf(SeriesRef("Harbour Lights", null), SeriesRef("Staff Picks", "9"))

    @Test
    fun `only the edited series changes and the others stay`() {
        assertEquals(
            listOf(SeriesRef("Harbour Lights", "3"), SeriesRef("Staff Picks", "9")),
            seriesWrite(current, listOf("harbour lights"), "harbour lights", "3"),
        )
    }

    @Test
    fun `naming the second series changes it and keeps the first - however often`() {
        val expected = listOf(SeriesRef("Harbour Lights", null), SeriesRef("Staff Picks", "2"))
        assertEquals(expected, seriesWrite(current, listOf("Harbour Lights"), "Staff Picks", "2"))
        assertEquals(expected, seriesWrite(current, listOf("Staff Picks", "Harbour Lights"), "staff picks", "2"))
    }

    @Test
    fun `a rename replaces one series only - the one edited last first`() {
        assertEquals(
            listOf(SeriesRef("Harbour", "3"), SeriesRef("Staff Picks", "9")),
            seriesWrite(current, listOf("Harbour Lights"), "Harbour", "3"),
        )
        assertEquals(
            listOf(SeriesRef("Harbour Lights", null), SeriesRef("Picks", "2")),
            seriesWrite(current, listOf("Staff Picks", "Harbour Lights"), "Picks", "2"),
        )
    }

    @Test
    fun `nothing is written when the app's series is not on the server`() {
        // Two unnumbered series arrive as one joined name; after "Use the server's" the app may hold an old name.
        assertNull(seriesWrite(current, listOf("Harbour Lights, Staff Picks"), "Harbour Lights, Staff Picks", "3"))
        assertNull(seriesWrite(current, listOf("Old"), "New", "3"))
    }

    @Test
    fun `a book without the series gets it added first`() {
        val picks = SeriesRef("Staff Picks", "9")
        assertEquals(listOf(SeriesRef("Harbour", null), picks), seriesWrite(listOf(picks), emptyList(), "Harbour", null))
        assertEquals(listOf(SeriesRef("Harbour", "1")), seriesWrite(emptyList(), listOf("Gone"), "Harbour", "1"))
    }

    @Test
    fun `two names differing only by a space both survive`() {
        val twins = listOf(SeriesRef("Harbour ", "1"), SeriesRef("Harbour", null))
        assertEquals(listOf(SeriesRef("Harbour ", "1"), SeriesRef("Harbour", "2")), seriesWrite(twins, emptyList(), "Harbour", "2"))
    }

    @Test
    fun `a number is blank or a number or a box set range`() {
        for (good in listOf("", "3", "3.5", "1-3", " 4 ")) assertTrue(validSeriesNumber(good), good)
        for (bad in listOf("abc", "3#", "-1", "1-", "3 4")) assertFalse(validSeriesNumber(bad), bad)
    }
}
