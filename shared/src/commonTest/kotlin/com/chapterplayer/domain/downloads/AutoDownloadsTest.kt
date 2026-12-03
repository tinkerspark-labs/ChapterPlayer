package com.chapterplayer.domain.downloads

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.browse.SourceChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoDownloadsTest {

    private fun item(
        id: String,
        serverId: String = "abs1",
        series: String? = null,
        seq: String? = null,
        finished: Boolean = false,
        state: DownloadState = DownloadState.NOT_DOWNLOADED,
        lastPlayedAt: Long = 0L,
    ) = BrowseItem(
        AudioBook(
            id = id, title = "Book $id", author = "Someone", narrator = "", durationMs = 1_000L, chapters = emptyList(),
            streamUrl = "", coverUrl = null,
            source = if (serverId.startsWith("plex")) ServerSource.PLEX else ServerSource.ABS, serverId = serverId,
            seriesName = series, seriesSequence = seq,
        ),
        if (finished || lastPlayedAt > 0) ReadingProgress(id, 1_000L, 1_000L, lastPlayedAt, isFinished = finished) else null,
        state,
    )

    private fun merged(vararg members: BrowseItem) = members.first().copy(sources = members.toList())

    private fun ids(list: List<BrowseItem>) = list.map { it.book.id }

    @Test
    fun `a book is nearly done at ninety percent or when it ended`() {
        assertFalse(nearEnd(899, 1_000, ended = false))
        assertTrue(nearEnd(900, 1_000, ended = false))
        assertTrue(nearEnd(1_000, 1_000, ended = false))
        assertTrue(nearEnd(0, 1_000, ended = true))
        assertFalse(nearEnd(5_000, 0, ended = false))
    }

    @Test
    fun `the next books are the next in the series order - with the sequence deciding`() {
        val items = listOf(
            item("s3", series = "Saga", seq = "3"), item("s1", series = "Saga", seq = "1"), item("s2", series = "Saga", seq = "2"),
            item("x"),
        )
        assertEquals(listOf("s2"), ids(nextToDownload(items, "s1", emptyList(), 1)))
        assertEquals(listOf("s2", "s3"), ids(nextToDownload(items, "s1", emptyList(), 2)))
        assertEquals(listOf("s3"), ids(nextToDownload(items, "s2", emptyList(), 2)))
        assertEquals(emptyList(), ids(nextToDownload(items, "s3", emptyList(), 2)))
    }

    @Test
    fun `finished books in the series are skipped and a book in no series has no next`() {
        val items = listOf(
            item("s1", series = "Saga", seq = "1"), item("s2", series = "Saga", seq = "2", finished = true),
            item("s3", series = "Saga", seq = "3"), item("x"),
        )
        assertEquals(listOf("s3"), ids(nextToDownload(items, "s1", emptyList(), 1)))
        assertEquals(emptyList(), ids(nextToDownload(items, "x", emptyList(), 2)))
        assertEquals(emptyList(), ids(nextToDownload(items, "missing", emptyList(), 2)))
        assertEquals(emptyList(), ids(nextToDownload(items, "s1", emptyList(), 0)))
    }

    @Test
    fun `books without a sequence follow the series list's own order`() {
        val items = listOf(item("a", series = "Saga"), item("b", series = "Saga"), item("c", series = "Saga"))
        // No numbers: the series list sorts by title, then id, so this is the order a person sees.
        assertEquals(listOf("b"), ids(nextToDownload(items, "a", emptyList(), 1)))
    }

    @Test
    fun `a queue in Up next decides first - the current book left out and copies counted once`() {
        val items = listOf(
            item("s1", series = "Saga", seq = "1"), item("s2", series = "Saga", seq = "2"),
            merged(item("q1"), item("q1p", "plex1")), item("q2"),
        )
        assertEquals(listOf("q1", "q2"), ids(nextToDownload(items, "s1", listOf("s1", "q1p", "q1", "q2"), 2)))
        assertEquals(listOf("q1"), ids(nextToDownload(items, "s1", listOf("q1p", "q2"), 1)))
        // A queue that holds only the current book falls through to the series.
        assertEquals(listOf("s2"), ids(nextToDownload(items, "s1", listOf("s1"), 1)))
    }

    @Test
    fun `a copy already on the phone or on its way means the book is covered`() {
        val online = setOf("abs1", "plex1")
        assertNull(autoDownloadCopy(item("a", state = DownloadState.DOWNLOADED), SourceChoice.Ask, online))
        assertNull(autoDownloadCopy(item("a", state = DownloadState.DOWNLOADING), SourceChoice.Ask, online))
        val one = merged(item("a"), item("p", "plex1", state = DownloadState.DOWNLOADING))
        assertNull(autoDownloadCopy(one, SourceChoice.Ask, online))
    }

    @Test
    fun `the download from choice names the copy - otherwise the first copy whose server answers`() {
        val entry = merged(item("a"), item("p", "plex1"))
        assertEquals("a", autoDownloadCopy(entry, SourceChoice.Ask, setOf("abs1", "plex1"))?.book?.id)
        assertEquals("p", autoDownloadCopy(entry, SourceChoice.OfType(ServerSource.PLEX), setOf("abs1", "plex1"))?.book?.id)
        assertEquals("p", autoDownloadCopy(entry, SourceChoice.OfServer("plex1"), setOf("abs1", "plex1"))?.book?.id)
        // The named copy's server does not answer: the other one is used.
        assertEquals("a", autoDownloadCopy(entry, SourceChoice.OfType(ServerSource.PLEX), setOf("abs1"))?.book?.id)
        // Nothing answers: nothing to download.
        assertNull(autoDownloadCopy(entry, SourceChoice.Ask, emptySet()))
    }

    @Test
    fun `a single copy is downloaded when its server answers`() {
        assertEquals("a", autoDownloadCopy(item("a"), SourceChoice.Ask, setOf("abs1"))?.book?.id)
        assertNull(autoDownloadCopy(item("a"), SourceChoice.Ask, setOf("other")))
    }

    @Test
    fun `the choices are read back by name - with off for anything unknown`() {
        assertEquals(AutoDownloadNext.NEXT_2, AutoDownloadNext.fromName("NEXT_2"))
        assertEquals(AutoDownloadNext.OFF, AutoDownloadNext.fromName("many"))
        assertEquals(AutoRemoveFinished.AFTER_7_DAYS, AutoRemoveFinished.fromName("AFTER_7_DAYS"))
        assertEquals(AutoRemoveFinished.OFF, AutoRemoveFinished.fromName(null))
        assertEquals(listOf(0, 1, 2), AutoDownloadNext.entries.map { it.count })
        assertEquals(listOf(null, 0L, 604_800_000L), AutoRemoveFinished.entries.map { it.afterMs })
    }

    private val gb = 1_000_000_000L
    private val week = AutoRemoveFinished.AFTER_7_DAYS.afterMs!!

    private fun downloaded(id: String, lastPlayedAt: Long) = item(id, finished = true, state = DownloadState.DOWNLOADED, lastPlayedAt = lastPlayedAt)

    @Test
    fun `a favourite finished book keeps its download`() {
        val items = listOf(downloaded("a", 10), downloaded("b", 10))
        val pick = finishedDownloadsToRemove(items, mapOf("a" to gb, "b" to gb), null, emptyList(), favouriteIds = setOf("b"))
        assertEquals(listOf("a"), pick.bookIds)
    }

    @Test
    fun `with the played after download rule a copy downloaded after the last play stays`() {
        val items = listOf(downloaded("a", 100), downloaded("b", 100), downloaded("c", 100))
        val done = mapOf("a" to gb, "b" to gb, "c" to gb)
        val at = mapOf("a" to 50L, "b" to 100L, "c" to 150L)
        val pick = finishedDownloadsToRemove(items, done, null, emptyList(), downloadedAt = at, playedAfterDownload = true)
        // a was downloaded before the play, b at the same moment, c after it; an unknown time counts as after.
        assertEquals(listOf("a", "b"), pick.bookIds)
        assertEquals(emptyList(), finishedDownloadsToRemove(items, done, null, emptyList(), playedAfterDownload = true).bookIds)
        // Without the rule the times do not matter.
        assertEquals(3, finishedDownloadsToRemove(items, done, null, emptyList(), downloadedAt = at).count)
    }

    @Test
    fun `with a minimum age only books last played that long ago go`() {
        val now = 10 * week
        val items = listOf(downloaded("old", now - week - 1), downloaded("exact", now - week), downloaded("recent", now - 1_000), downloaded("never", 0))
        val done = mapOf("old" to gb, "exact" to gb, "recent" to gb, "never" to gb)
        val pick = finishedDownloadsToRemove(items, done, null, emptyList(), nowMs = now, minAgeMs = week)
        assertEquals(listOf("old", "exact"), pick.bookIds)
        // Right away (age 0) takes all four finished downloads.
        assertEquals(4, finishedDownloadsToRemove(items, done, null, emptyList(), nowMs = now, minAgeMs = 0).count)
    }
}
