package com.chapterplayer.domain.downloads

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.domain.browse.BrowseItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FinishedDownloadsTest {

    private fun item(id: String, serverId: String = "abs1", finished: Boolean? = null, mirrored: Boolean = false) = BrowseItem(
        AudioBook(
            id = id, title = "Book $id", author = "Someone", narrator = "", durationMs = 1_000L,
            chapters = emptyList(), streamUrl = "", coverUrl = null,
            source = if (serverId.startsWith("plex")) ServerSource.PLEX else ServerSource.ABS, serverId = serverId,
        ),
        finished?.let { ReadingProgress(id, 1_000L, 1_000L, 5L, isFinished = it, mirrored = mirrored) },
        DownloadState.DOWNLOADED,
    )

    private fun merged(primary: BrowseItem, other: BrowseItem, progress: ReadingProgress?) =
        primary.copy(sources = listOf(primary, other), progress = progress)

    private val gb = 1_000_000_000L

    @Test
    fun `finished books with a finished download qualify`() {
        val items = listOf(item("a", finished = true), item("b", finished = false), item("c"))
        val done = mapOf("a" to 2 * gb, "b" to gb, "c" to gb)
        val pick = finishedDownloadsToRemove(items, done, loadedBookId = null, upNextQueue = emptyList())
        assertEquals(listOf("a"), pick.bookIds)
        assertEquals(2 * gb, pick.bytes)
    }

    @Test
    fun `a merged book counts by the entry's progress and every downloaded copy goes`() {
        // The Plex copy is not finished itself, but the entry's progress (mirrored included) is.
        val entry = merged(
            item("a", finished = false), item("p", "plex1", finished = false),
            progress = ReadingProgress("p", 1_000L, 1_000L, 9L, isFinished = true, mirrored = true),
        )
        val pick = finishedDownloadsToRemove(listOf(entry), mapOf("a" to gb, "p" to gb), null, emptyList())
        assertEquals(listOf("a", "p"), pick.bookIds)
        assertEquals(2 * gb, pick.bytes)
    }

    @Test
    fun `a download that is not finished never qualifies`() {
        val pick = finishedDownloadsToRemove(listOf(item("a", finished = true)), doneBytes = emptyMap(), null, emptyList())
        assertEquals(emptyList(), pick.bookIds)
        assertEquals(0, pick.count)
    }

    @Test
    fun `the book in the player stays`() {
        val entry = merged(item("a", finished = true), item("p", "plex1"), ReadingProgress("a", 1L, 1L, 1L, isFinished = true))
        val pick = finishedDownloadsToRemove(listOf(entry, item("b", finished = true)), mapOf("a" to gb, "p" to gb, "b" to gb), loadedBookId = "p", upNextQueue = emptyList())
        assertEquals(listOf("b"), pick.bookIds)
    }

    @Test
    fun `the first book of up next stays and later ones do not`() {
        val items = listOf(item("a", finished = true), item("b", finished = true), item("c", finished = true))
        val done = mapOf("a" to gb, "b" to gb, "c" to gb)
        // "gone" is a stale row: the first entry that exists is "b".
        val pick = finishedDownloadsToRemove(items, done, null, upNextQueue = listOf("gone", "b", "c"))
        assertEquals(listOf("a", "c"), pick.bookIds)
    }

    @Test
    fun `the book up next will really play stays even when the first row cannot play now`() {
        // Offline: the first queued book streams only, so Up next would start the second, a downloaded re-listen.
        val streaming = item("s", finished = false).copy(downloadState = com.chapterplayer.data.model.DownloadState.NOT_DOWNLOADED)
        val items = listOf(streaming, item("b", finished = true), item("c", finished = true))
        val done = mapOf("b" to gb, "c" to gb)
        val pick = finishedDownloadsToRemove(items, done, null, upNextQueue = listOf("s", "b", "c"),
            canPlay = { it.downloadState == com.chapterplayer.data.model.DownloadState.DOWNLOADED })
        assertEquals(listOf("c"), pick.bookIds)
    }

    @Test
    fun `a queued book that is loaded already does not use up the protection`() {
        val items = listOf(item("a", finished = true), item("b", finished = true), item("c", finished = true))
        val done = mapOf("a" to gb, "b" to gb, "c" to gb)
        // "a" is loaded (it heads the queue until it plays); "b" plays after it and stays too.
        val pick = finishedDownloadsToRemove(items, done, loadedBookId = "a", upNextQueue = listOf("a", "b", "c"))
        assertEquals(listOf("c"), pick.bookIds)
    }

    @Test
    fun `the entries are one per book with its title - author - copies and space - in the list's order`() {
        val entry = merged(
            item("a", finished = false), item("p", "plex1", finished = false),
            progress = ReadingProgress("p", 1_000L, 1_000L, 9L, isFinished = true, mirrored = true),
        )
        val items = listOf(item("z", finished = true), entry, item("n", finished = false))
        val done = mapOf("z" to 2 * gb, "a" to gb, "p" to 3 * gb, "n" to gb)
        val entries = finishedDownloadEntries(items, done, loadedBookId = null, upNextQueue = emptyList())

        assertEquals(listOf("z", "a"), entries.map { it.key })
        assertEquals(listOf(listOf("z"), listOf("a", "p")), entries.map { it.bookIds })
        assertEquals(listOf(2 * gb, 4 * gb), entries.map { it.bytes })
        assertEquals(listOf("Book z", "Book a"), entries.map { it.title })
        assertEquals("Someone", entries.first().author)
        assertEquals(listOf(5L, 9L), entries.map { it.lastPlayedAt })
        // The flat list is the same downloads.
        val flat = finishedDownloadsToRemove(items, done, null, emptyList())
        assertEquals(entries.flatMap { it.bookIds }, flat.bookIds)
        assertEquals(entries.sumOf { it.bytes }, flat.bytes)
    }

    @Test
    fun `a book none of whose copies is downloaded has no entry`() {
        val items = listOf(item("a", finished = true), item("b", finished = true))
        assertEquals(listOf("b"), finishedDownloadEntries(items, mapOf("b" to gb), null, emptyList()).map { it.key })
        assertEquals(emptyList(), finishedDownloadEntries(items, emptyMap(), null, emptyList()))
    }

    @Test
    fun `the review order puts the book played longest ago first - never played before all - ties by title`() {
        fun entry(key: String, title: String, at: Long) = FinishedDownloadEntry(key, title, "", listOf(key), gb, at)
        val ordered = reviewOrder(
            listOf(entry("1", "Bravo", 300L), entry("2", "alpha", 100L), entry("3", "Zulu", 0L), entry("4", "Alpha", 100L), entry("5", "Echo", 200L)),
        )
        assertEquals(listOf("3", "2", "4", "5", "1").map { it }, ordered.map { it.key }.let { keys -> keys })
    }

    @Test
    fun `the review texts say what is ticked and what a row is`() {
        assertEquals("Remove", reviewRemoveLabel(0, 0L))
        assertEquals("Remove 1 book · 350 MB", reviewRemoveLabel(1, 350_000_000L))
        assertEquals("Remove 7 books · 3.4 GB", reviewRemoveLabel(7, 3_400_000_000L))
        assertEquals("5 of 7 selected", reviewSelectedText(5, 7))
        val day = 24L * 60 * 60 * 1000
        assertEquals("Someone · last played 12 days ago", finishedDownloadDetails("Someone", 100L, 100L + 12 * day))
        assertEquals("last played 1 day ago", finishedDownloadDetails("", 100L, 100L + day))
        assertEquals("Someone", finishedDownloadDetails("Someone", 0L, 100L + day))
        assertEquals("", finishedDownloadDetails("", 0L, 5L))
    }

    @Test
    fun `the result says what was removed`() {
        assertEquals("Removed 7 downloads and freed 3.4 GB", removeFinishedResult(removed = 7, failed = 0, freedBytes = 3_400_000_000L))
        assertEquals("Removed 5 downloads and freed 1 GB. 2 could not be removed", removeFinishedResult(5, 2, gb))
        assertEquals("No download could be removed. Try again.", removeFinishedResult(0, 2, 0L))
    }

    @Test
    fun `the row shows only when something qualifies`() {
        assertNull(removeFinishedSummary(FinishedDownloads(emptyList(), 0L)))
        assertEquals("7 downloads of finished books · 3.4 GB", removeFinishedSummary(FinishedDownloads(List(7) { "b$it" }, 3_400_000_000L)))
        assertEquals("1 download of a finished book · 350 MB", removeFinishedSummary(FinishedDownloads(listOf("a"), 350_000_000L)))
    }
}
