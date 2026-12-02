package com.chapterplayer.domain.browse

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.model.ServerSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Library's sorts, their "Reverse order", and the two that need extra data: the release year and the download time. */
class BrowseSortOrderTest {

    private fun item(
        id: String,
        title: String = "Title $id",
        author: String = "Author",
        addedAt: Long = 0L,
        durationMs: Long = 1_000L,
        year: Int = 0,
        downloadedAt: Long = 0L,
        playedAt: Long? = null,
        serverId: String = "s1",
    ) = BrowseItem(
        AudioBook(
            id = id, title = title, author = author, narrator = "", durationMs = durationMs, chapters = emptyList(),
            streamUrl = "", coverUrl = null, source = ServerSource.ABS, serverId = serverId, addedAt = addedAt, publishedYear = year,
        ),
        playedAt?.let { ReadingProgress(id, 10L, 100L, it) },
        if (downloadedAt > 0L) DownloadState.DOWNLOADED else DownloadState.NOT_DOWNLOADED,
        downloadedAt = downloadedAt,
    )

    private fun ids(list: List<BrowseItem>) = list.map { it.book.id }

    @Test
    fun `the release year puts the newest first and the books with no year last`() {
        val items = listOf(item("old", year = 1999), item("none"), item("new", year = 2021), item("mid", year = 2010))
        assertEquals(listOf("new", "mid", "old", "none"), ids(sortItems(items, BrowseSort.RELEASE_DATE)))
    }

    @Test
    fun `reversed the release year puts the oldest first and the books with no year still last`() {
        val items = listOf(item("old", year = 1999), item("none"), item("new", year = 2021), item("mid", year = 2010))
        assertEquals(listOf("old", "mid", "new", "none"), ids(sortItems(items, BrowseSort.RELEASE_DATE, reversed = true)))
    }

    @Test
    fun `books of one year and books with none are ordered by title`() {
        val items = listOf(item("b", title = "Bravo", year = 2020), item("a", title = "Alpha", year = 2020), item("z", title = "Zulu"), item("y", title = "Yankee"))
        assertEquals(listOf("a", "b", "y", "z"), ids(sortItems(items, BrowseSort.RELEASE_DATE)))
    }

    @Test
    fun `a merged book takes the release year of its first copy that has one`() {
        val primary = item("p", serverId = "s1")
        val other = item("q", serverId = "s2", year = 2005)
        val merged = primary.copy(sources = listOf(primary, other))
        val items = listOf(item("x", year = 1990), merged, item("y", year = 2020))
        assertEquals(listOf("y", "p", "x"), ids(sortItems(items, BrowseSort.RELEASE_DATE)))
    }

    @Test
    fun `the date downloaded puts the latest download first and the books not on the phone last`() {
        val items = listOf(item("early", downloadedAt = 100L), item("none"), item("late", downloadedAt = 900L), item("mid", downloadedAt = 500L))
        assertEquals(listOf("late", "mid", "early", "none"), ids(sortItems(items, BrowseSort.DOWNLOADED)))
        assertEquals(listOf("early", "mid", "late", "none"), ids(sortItems(items, BrowseSort.DOWNLOADED, reversed = true)))
    }

    @Test
    fun `a merged book counts by its latest download`() {
        val primary = item("p", serverId = "s1", downloadedAt = 100L)
        val other = item("q", serverId = "s2", downloadedAt = 800L)
        val merged = primary.copy(sources = listOf(primary, other))
        val items = listOf(item("x", downloadedAt = 500L), merged, item("y", downloadedAt = 900L))
        assertEquals(listOf("y", "p", "x"), ids(sortItems(items, BrowseSort.DOWNLOADED)))
    }

    @Test
    fun `title and author run A to Z and reversed Z to A`() {
        val items = listOf(item("b", title = "Bravo", author = "Yates"), item("c", title = "The Charlie", author = "Adams"), item("a", title = "Alpha", author = "Moss"))
        assertEquals(listOf("a", "b", "c"), ids(sortItems(items, BrowseSort.TITLE)))
        assertEquals(listOf("c", "b", "a"), ids(sortItems(items, BrowseSort.TITLE, reversed = true)))
        assertEquals(listOf("c", "a", "b"), ids(sortItems(items, BrowseSort.AUTHOR)))
        assertEquals(listOf("b", "a", "c"), ids(sortItems(items, BrowseSort.AUTHOR, reversed = true)))
    }

    @Test
    fun `length runs longest first and reversed shortest first with an unknown length last`() {
        val items = listOf(item("short", durationMs = 1_000L), item("unknown", durationMs = 0L), item("long", durationMs = 9_000L))
        assertEquals(listOf("long", "short", "unknown"), ids(sortItems(items, BrowseSort.LENGTH)))
        assertEquals(listOf("short", "long", "unknown"), ids(sortItems(items, BrowseSort.LENGTH, reversed = true)))
    }

    @Test
    fun `recently added runs newest first and reversed oldest first with an unknown date last`() {
        val items = listOf(item("old", addedAt = 100L), item("unknown"), item("new", addedAt = 900L))
        assertEquals(listOf("new", "old", "unknown"), ids(sortItems(items, BrowseSort.RECENTLY_ADDED)))
        assertEquals(listOf("old", "new", "unknown"), ids(sortItems(items, BrowseSort.RECENTLY_ADDED, reversed = true)))
    }

    @Test
    fun `recently played reversed puts the book played longest ago first and a never played book last`() {
        val items = listOf(item("old", playedAt = 100L), item("never"), item("new", playedAt = 900L))
        assertEquals(listOf("new", "old", "never"), ids(sortItems(items, BrowseSort.RECENTLY_PLAYED)))
        assertEquals(listOf("old", "new", "never"), ids(sortItems(items, BrowseSort.RECENTLY_PLAYED, reversed = true)))
    }

    @Test
    fun `the query applies the sort and its direction`() {
        val items = listOf(item("a", year = 2001), item("b", year = 2020))
        assertEquals(listOf("b", "a"), ids(applyQuery(items, BrowseQuery(sort = BrowseSort.RELEASE_DATE))))
        assertEquals(listOf("a", "b"), ids(applyQuery(items, BrowseQuery(sort = BrowseSort.RELEASE_DATE, sortReversed = true))))
    }

    @Test
    fun `the date downloaded sort is only offered where books can be downloaded`() {
        assertTrue(BrowseSort.DOWNLOADED in offeredSorts(downloads = true))
        assertFalse(BrowseSort.DOWNLOADED in offeredSorts(downloads = false))
        assertEquals(BrowseSort.entries.size - 1, offeredSorts(downloads = false).size)
        assertTrue(BrowseSort.RELEASE_DATE in offeredSorts(downloads = false))
    }
}
