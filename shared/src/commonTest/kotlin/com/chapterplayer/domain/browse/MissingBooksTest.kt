package com.chapterplayer.domain.browse

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.model.ServerSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MissingBooksTest {
    private fun item(id: String, sequence: String?, title: String = "Title $id", positionMs: Long? = null, finished: Boolean = false): BrowseItem {
        val book = AudioBook(
            id = id, title = title, author = "Author", narrator = "Narrator", durationMs = 1_000_000, chapters = emptyList(),
            streamUrl = "", coverUrl = null, source = ServerSource.ABS, serverId = "s1", seriesName = "Saga", seriesSequence = sequence,
        )
        return BrowseItem(book, positionMs?.let { ReadingProgress(id, it, 1_000_000, 0, finished) }, DownloadState.NOT_DOWNLOADED)
    }

    private fun group(vararg items: BrowseItem) = groupBySeries(items.toList()).single()
    private fun known(vararg titles: String) = titles.mapIndexed { i, t -> KnownBook(i + 1.0, t) }
    private fun view(g: BookGroup, k: List<KnownBook>) = seriesView(g, k)

    @Test
    fun `missing books fill the gaps in series order and owned ones are not repeated`() {
        val v = view(group(item("a", "1", "One"), item("c", "3", "Three")), known("One", "Two", "Three", "Four"))
        assertEquals(listOf("One", "Two", "Three", "Four"), v.slots.map { it.title })
        assertEquals(listOf(false, true, false, true), v.slots.map { it.isMissing })
    }

    @Test
    fun `no card until a book of the series has been played`() {
        val v = view(group(item("a", "1", "One"), item("b", "2", "Two")), known("One", "Two", "Three"))
        assertNull(v.next)
        assertEquals(3, v.slots.size)
    }

    @Test
    fun `the card shows the first missing book after the furthest started one`() {
        val g = group(item("a", "1", "One", 1_000_000, true), item("b", "2", "Two", 5_000), item("d", "4", "Four"))
        val v = view(g, known("One", "Two", "Three", "Four", "Five"))
        assertEquals("Three", v.next?.title)
        assertEquals(listOf("Three"), v.slots.filter { it.isNext }.map { it.title })
    }

    @Test
    fun `a missing book before the started one does not make the card`() {
        val g = group(item("b", "2", "Two", 5_000), item("c", "3", "Three"))
        assertNull(view(g, known("One", "Two", "Three")).next)
    }

    @Test
    fun `a known book with an owned title counts as owned even under another number`() {
        val g = group(item("a", "1", "The Guide (Unabridged)"))
        val v = view(g, listOf(KnownBook(2.0, "The guide"), KnownBook(3.0, "Three")))
        assertEquals(listOf("The Guide (Unabridged)", "Three"), v.slots.map { it.title })
    }

    @Test
    fun `an unnumbered owned book goes last and gives no position for the card`() {
        val g = group(item("a", "1", "One"), item("x", null, "Extra", 5_000))
        val v = view(g, known("One", "Two"))
        assertEquals(listOf("One", "Two", "Extra"), v.slots.map { it.title })
        assertNull(v.next)
    }

    @Test
    fun `a boxed set stands for every book in its title`() {
        val g = group(item("box", "1", "Saga Boxed Set: Books 1-3 (Unabridged)"))
        val v = view(g, known("One", "Two", "Three", "Four"))
        assertEquals(listOf("Saga Boxed Set: Books 1-3 (Unabridged)", "Four"), v.slots.map { it.title })
        assertEquals(3.0, v.slots.first().end)
    }

    @Test
    fun `a started boxed set puts the next card after its last book`() {
        val g = group(item("box", "1", "Saga Books 1 to 3", 5_000))
        assertEquals("Four", view(g, known("One", "Two", "Three", "Four")).next?.title)
    }

    @Test
    fun `a boxed set without a series number takes its first book as its place`() {
        val g = group(item("box", null, "Saga Volumes 2 through 4"))
        val v = view(g, known("One", "Two", "Three", "Four", "Five"))
        assertEquals(listOf("One", "Saga Volumes 2 through 4", "Five"), v.slots.map { it.title })
    }

    @Test
    fun `boxed ranges are read from the title only when they make sense`() {
        assertEquals(1..3, boxedRange("The Saga, Books 1-3"))
        assertEquals(4..6, boxedRange("Saga Book 4 – 6"))
        assertEquals(null, boxedRange("Book 3"))
        assertEquals(null, boxedRange("Saga, Books 3-1"))
        assertEquals(null, boxedRange("Fahrenheit 451"))
        assertEquals(null, boxedRange("Books 1-500"))
    }

    @Test
    fun `nothing known gives just the owned books`() {
        val v = view(group(item("a", "1", "One", 5_000)), emptyList())
        assertEquals(1, v.slots.size)
        assertNull(v.next)
    }

    @Test
    fun `a series number that is a range covers those books`() {
        val v = view(group(item("a", "1-3", "Collection")), known("One", "Two", "Three", "Four"))
        assertEquals(listOf("Collection", "Four"), v.slots.map { it.title })
        assertEquals(3.0, v.slots.first().end)
    }
}
