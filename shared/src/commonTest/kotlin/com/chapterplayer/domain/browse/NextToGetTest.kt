package com.chapterplayer.domain.browse

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.model.ServerSource
import kotlin.test.Test
import kotlin.test.assertEquals

class NextToGetTest {
    private fun item(id: String, series: String, n: String, played: Long? = null, serverId: String = "s1"): BrowseItem {
        val book = AudioBook(
            id = id, title = "Title $id", author = "Author", narrator = "Narrator", durationMs = 1_000_000, chapters = emptyList(),
            streamUrl = "", coverUrl = null, source = ServerSource.ABS, serverId = serverId, seriesName = series, seriesSequence = n,
        )
        return BrowseItem(book, played?.let { ReadingProgress(id, 5_000, 1_000_000, it, false) }, DownloadState.NOT_DOWNLOADED)
    }

    private fun known(vararg titles: String) = titles.mapIndexed { i, t -> KnownBook(i + 1.0, t) }

    @Test
    fun `a started series with a saved list gives its next missing book`() {
        val items = listOf(item("a", "Saga", "1", played = 10), item("b", "Saga", "2"))
        val result = nextToGet(items, mapOf(seriesCatalogKey("s1", "saga") to known("One", "Two", "Three")))
        assertEquals(listOf("Three"), result.map { it.slot.title })
        assertEquals("Saga", result.single().seriesTitle)
        assertEquals("Author", result.single().author)
    }

    @Test
    fun `a series not started or without a saved list is left out`() {
        val items = listOf(item("a", "Saga", "1"), item("c", "Other", "1", played = 10))
        val result = nextToGet(items, mapOf(seriesCatalogKey("s1", "saga") to known("One", "Two")))
        assertEquals(emptyList(), result)
    }

    @Test
    fun `the series played most recently comes first`() {
        val items = listOf(item("a", "Saga", "1", played = 10), item("c", "Other", "1", played = 99))
        val lists = mapOf(
            seriesCatalogKey("s1", "saga") to known("One", "Two"),
            seriesCatalogKey("s1", "other") to known("One", "Next"),
        )
        assertEquals(listOf("Other", "Saga"), nextToGet(items, lists).map { it.seriesTitle })
    }

    @Test
    fun `the same series name on two servers keeps separate lists`() {
        val items = listOf(item("a", "Saga", "1", played = 10, serverId = "s1"), item("b", "Saga", "1", played = 5, serverId = "s2"))
        val lists = mapOf(seriesCatalogKey("s2", "saga") to known("One", "Two"))
        assertEquals(listOf(seriesCatalogKey("s2", "saga")), nextToGet(items, lists).map { it.key })
    }

    @Test
    fun `started series are listed most recently played first`() {
        val items = listOf(item("a", "Saga", "1", played = 10), item("b", "Saga", "2"), item("c", "Other", "1", played = 99), item("d", "Idle", "1"))
        assertEquals(listOf("other", "saga"), startedSeries(items).map { it.seriesKey })
    }

    @Test
    fun `a hidden series stays off until something in it is played later`() {
        val lists = mapOf(seriesCatalogKey("s1", "saga") to known("One", "Two", "Three"))
        val key = seriesCatalogKey("s1", "saga")
        val items = listOf(item("a", "Saga", "1", played = 10), item("b", "Saga", "2"))
        assertEquals(emptyList(), nextToGet(items, lists, hidden = mapOf(key to 10L)))
        assertEquals(listOf("Three"), nextToGet(items, lists, hidden = mapOf(key to 9L)).map { it.slot.title })
        assertEquals(10L, nextToGet(items, lists).single().playedAtMs)
    }
}
