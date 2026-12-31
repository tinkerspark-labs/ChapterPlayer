package com.chapterplayer.domain.browse

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.DownloadState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeriesShelfTest {

    private fun item(id: String, series: String?, number: String?, author: String = "Ada Example") = BrowseItem(
        AudioBook(
            id = id, title = id, author = author, narrator = "", durationMs = 1L, chapters = emptyList(),
            streamUrl = "", coverUrl = null, source = com.chapterplayer.data.model.ServerSource.ABS, serverId = "abs1", seriesName = series, seriesSequence = number,
        ),
        null,
        DownloadState.NOT_DOWNLOADED,
    )

    private val current = item("new", null, null)
    private val all = listOf(
        current,
        item("one", "Harbour Lights", "1"),
        item("three", "Harbour Lights ", "3"),
        item("box", "Harbour Lights", "1-3"),
        item("salt", "Salt Road", "1", author = "Ben Sample"),
    )

    @Test
    fun `this author's series come first and each name once`() {
        assertEquals(listOf("Harbour Lights", "Salt Road"), seriesNames(all, current))
    }

    @Test
    fun `typing narrows the names and a whole name shows them all`() {
        val names = listOf("Harbour Lights", "Salt Road")
        assertEquals(listOf("Salt Road"), matchingSeries(names, " road"))
        assertEquals(names, matchingSeries(names, "a"))
        assertEquals(names, matchingSeries(names, "Salt Road"))
        assertEquals(emptyList(), matchingSeries(names, "zzz"))
    }

    @Test
    fun `a number is taken only by another book of the series with exactly it`() {
        fun holder(name: String, number: String) = seriesNumberHolder(all, current, name, number)?.book?.id
        assertEquals("three", holder(" harbour lights", "3.0"))
        assertNull(holder("Harbour Lights", "2"))
        assertEquals("box", holder("Harbour Lights", "1-3"))
        assertNull(holder("Harbour Lights", ""))
        assertNull(seriesNumberHolder(all, all[2], "Harbour Lights", "3"))
    }
}
