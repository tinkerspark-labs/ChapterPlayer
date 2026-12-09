package com.chapterplayer.domain.stats

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.stats.ImportedDay
import com.chapterplayer.data.stats.ListeningLogEntry
import com.chapterplayer.domain.browse.BrowseItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecapTest {

    private val hour = 3_600L
    private val today = epochDayOf(2026, 12, 20)

    private fun entry(day: Int, book: String = "b1", wall: Long = hour) =
        ListeningLogEntry(day, book, "s1", ServerSource.ABS, wall, wall)

    private fun book(id: String, author: String = "Author") =
        AudioBook(id, "Title $id", author, "", 36_000_000L, emptyList(), "", null, ServerSource.ABS, "s1")

    private fun item(book: AudioBook, finishedOnDay: Int? = null) = BrowseItem(
        book,
        finishedOnDay?.let { ReadingProgress(book.id, book.durationMs, book.durationMs, it * 86_400_000L + 1_000L, true) },
        DownloadState.NOT_DOWNLOADED,
    )

    private fun input(
        log: List<ListeningLogEntry> = emptyList(),
        days: List<ImportedDay> = emptyList(),
        items: List<BrowseItem> = emptyList(),
        now: Int = today,
    ) = StatsInput(log = log, importedDays = days, items = items, today = now, zone = DayZone.UTC)

    @Test
    fun `yearRange spans 1 Jan to 31 Dec`() {
        assertEquals(DayRange(epochDayOf(2026, 1, 1), epochDayOf(2026, 12, 31)), yearRange(2026))
        assertEquals(366, yearRange(2024).days)
    }

    @Test
    fun `day on 31 Dec belongs to that year only`() {
        val log = listOf(entry(epochDayOf(2025, 12, 31), wall = 2 * hour), entry(epochDayOf(2026, 1, 1), wall = 3 * hour))
        assertEquals(3 * hour, buildRecap(input(log), 2026)!!.listenedSeconds)
        assertEquals(2 * hour, buildRecap(input(log), 2025)!!.listenedSeconds)
    }

    @Test
    fun `longestStreak finds the best run inside the range`() {
        val totals = (1..3).plus(10..15).associate { it to DayTotal(60L, false) }
        assertEquals(6, longestStreak(totals, DayRange(1, 20)))
        // A run crossing the start of the range counts only inside it.
        assertEquals(4, longestStreak(totals, DayRange(12, 20)))
        assertEquals(0, longestStreak(emptyMap(), DayRange(1, 20)))
    }

    @Test
    fun `under one hour gives no recap`() {
        val day = epochDayOf(2026, 3, 1)
        assertNull(buildRecap(input(listOf(entry(day, wall = 3_599L))), 2026))
        assertNotNull(buildRecap(input(listOf(entry(day, wall = 3_600L))), 2026))
    }

    @Test
    fun `books started counts distinct books in the log`() {
        val day = epochDayOf(2026, 3, 1)
        val log = listOf(entry(day, "a"), entry(day + 1, "a"), entry(day + 2, "b"))
        assertEquals(2, buildRecap(input(log, items = listOf(item(book("a")), item(book("b")))), 2026)!!.booksStarted)
    }

    @Test
    fun `imported only year has no books`() {
        val day = epochDayOf(2026, 3, 1)
        val report = buildRecap(input(days = listOf(ImportedDay("s1", day, 7_200L)), items = listOf(item(book("a"), day))), 2026)!!
        assertFalse(report.hasBookDetail)
        assertEquals(7_200L, report.listenedSeconds)
        assertTrue(report.topBooks.isEmpty())
        assertTrue(report.booksFinished.isEmpty())
        assertTrue(report.topAuthors.isEmpty())
        assertEquals(0, report.booksStarted)
    }

    @Test
    fun `finished books are newest first and need the year`() {
        val d1 = epochDayOf(2026, 2, 1)
        val d2 = epochDayOf(2026, 6, 1)
        val old = epochDayOf(2025, 6, 1)
        val items = listOf(item(book("a"), d1), item(book("b"), d2), item(book("c"), old))
        val log = listOf(entry(d1, "a"), entry(d2, "b"), entry(old, "c"))
        val report = buildRecap(input(log, items = items), 2026)!!
        assertEquals(listOf("b", "a"), report.booksFinished.map { it.bookId })
    }

    @Test
    fun `topBooks ranks by logged seconds`() {
        val day = epochDayOf(2026, 3, 1)
        val log = listOf(entry(day, "a", hour), entry(day, "b", 3 * hour), entry(day + 1, "c", hour), entry(day + 2, "a", hour))
        val items = listOf("a", "b", "c").map { item(book(it)) }
        val top = buildRecap(input(log, items = items), 2026)!!.topBooks
        // b 3 h, a 2 h, then c; the tie rule only matters between equal times.
        assertEquals(listOf("b", "a", "c"), top.map { it.bookId })
        assertEquals(3 * hour, top.first().seconds)
    }

    @Test
    fun `topBooks keeps at most five`() {
        val day = epochDayOf(2026, 3, 1)
        val ids = (1..7).map { "b$it" }
        val log = ids.mapIndexed { i, id -> entry(day + i, id, hour) }
        assertEquals(5, buildRecap(input(log, items = ids.map { item(book(it)) }), 2026)!!.topBooks.size)
    }

    // Saturday 7 Feb 2026 and Sunday 8 Feb 2026.
    private val saturday = epochDayOf(2026, 2, 7)

    @Test
    fun `personality weekend`() {
        val log = listOf(entry(saturday, wall = 2 * hour), entry(saturday + 1, wall = 2 * hour), entry(saturday + 3, wall = 2 * hour))
        assertEquals(Personality.WEEKEND, buildRecap(input(log), 2026)!!.personality)
    }

    @Test
    fun `personality marathon`() {
        // Wednesday 11 Feb: one 6 hour day among many small weekday ones.
        val log = listOf(entry(saturday + 4, wall = 6 * hour)) + (0..5).map { entry(saturday + 6 + it * 7, wall = hour) }
        assertEquals(Personality.MARATHON, buildRecap(input(log), 2026)!!.personality)
    }

    @Test
    fun `personality steady`() {
        val first = epochDayOf(2026, 1, 1)
        val now = first + 99
        val log = (0..69).map { entry(first + it, wall = 1_200L) }
        val report = buildRecap(input(log, now = now), 2026)!!
        assertEquals(Personality.STEADY, report.personality)
    }

    @Test
    fun `personality none`() {
        val first = epochDayOf(2026, 1, 1)
        // Tuesdays only, 1 h each, far fewer than 60 percent of the days.
        val log = (0..7).map { entry(first + 5 + it * 7, wall = hour) }
        assertNull(buildRecap(input(log), 2026)!!.personality)
    }

    @Test
    fun `recapYears lists years with an hour or more newest first`() {
        val log = listOf(entry(epochDayOf(2024, 5, 1), wall = 2 * hour), entry(epochDayOf(2026, 5, 1), wall = hour), entry(epochDayOf(2025, 5, 1), wall = 60L))
        assertEquals(listOf(2026, 2024), recapYears(input(log)))
    }

    @Test
    fun `recapOpen is false on 30 Nov and true on 1 Dec and in later years`() {
        assertFalse(recapOpen(epochDayOf(2026, 11, 30), 2026))
        assertTrue(recapOpen(epochDayOf(2026, 12, 1), 2026))
        assertTrue(recapOpen(epochDayOf(2027, 2, 1), 2026))
        assertFalse(recapOpen(epochDayOf(2025, 12, 5), 2026))
    }

    @Test
    fun `home recap rule`() {
        val dec = epochDayOf(2026, 12, 2)
        assertEquals(2026, homeRecapYear(dec, 0) { it == 2026 })
        assertNull(homeRecapYear(epochDayOf(2026, 11, 30), 0) { true })
        assertNull(homeRecapYear(dec, 2026) { true })
        assertNull(homeRecapYear(dec, 0) { false })
    }
}
