package com.chapterplayer.domain.stats

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecapCardsTest {
    private fun book(n: Int, seconds: Long = 3_600L) = RecapBook("id$n", "Secret Title $n", "Secret Author", seconds, finishedAt = 1_000L + n)

    private fun report(
        hours: Long = 412,
        finished: Int = 3,
        detail: Boolean = true,
        streak: Int = 5,
        series: Int = 1,
        personality: Personality? = Personality.WEEKEND,
    ) = RecapReport(
        year = 2026,
        listenedSeconds = hours * 3_600L + 20 * 60L,
        longestDay = 10 to 20_000L,
        longestStreakDays = streak,
        busiestWeekday = 5,
        timeSavedSeconds = 0L,
        booksFinished = if (detail) (1..finished).map { book(it) } else emptyList(),
        booksStarted = if (detail) finished + 1 else 0,
        seriesFinished = if (detail) series else 0,
        topBooks = if (detail) listOf(book(1, 7_200L)) else emptyList(),
        topAuthors = emptyList(),
        personality = personality,
        hasBookDetail = detail,
    )

    @Test
    fun `hours card reads the year total`() {
        val hours = assertIs<RecapCard.Hours>(recapCards(report(), hideTitles = false).first())
        assertEquals("412", hours.headline)
        assertEquals("hours of stories", hours.caption)
        assertEquals("That is 17 days with a book in your ears.", hours.detail)
    }

    @Test
    fun `hours card leaves out the days line below one day`() {
        val hours = assertIs<RecapCard.Hours>(recapCards(report(hours = 5), hideTitles = false).first())
        assertEquals("", hours.detail)
    }

    @Test
    fun `shelf holds twelve books at most`() {
        val shelf = recapCards(report(finished = 20), hideTitles = false).filterIsInstance<RecapCard.Shelf>().single()
        assertEquals(12, shelf.books.size)
        assertEquals("20 books", shelf.headline)
        assertEquals("Secret Title 1", shelf.books.first().title)
    }

    @Test
    fun `hidden titles leave no text`() {
        val cards = recapCards(report(), hideTitles = true)
        assertTrue(cards.any { it is RecapCard.Shelf } && cards.any { it is RecapCard.TopBook })
        for (card in cards) {
            assertFalse("Secret" in card.toString(), card.toString())
        }
        assertNull(cards.filterIsInstance<RecapCard.TopBook>().single().title)
        assertTrue(cards.filterIsInstance<RecapCard.Shelf>().single().books.all { it.title == null })
    }

    @Test
    fun `shown titles reach the cards`() {
        val top = recapCards(report(), hideTitles = false).filterIsInstance<RecapCard.TopBook>().single()
        assertEquals("Secret Title 1", top.title)
        assertEquals("Secret Author", top.author)
    }

    @Test
    fun `sparse year skips book cards`() {
        val cards = recapCards(report(detail = false), hideTitles = true)
        assertEquals(
            listOf("Hours", "Streak", "Personal", "Thanks"),
            cards.map { it::class.simpleName },
        )
    }

    @Test
    fun `cards without data are left out`() {
        val cards = recapCards(report(streak = 1, series = 0, personality = null, finished = 0), hideTitles = false)
        assertEquals(listOf("Hours", "TopBook", "Thanks"), cards.map { it::class.simpleName })
    }

    @Test
    fun `thanks card is always last`() {
        assertIs<RecapCard.Thanks>(recapCards(report(), hideTitles = false).last())
        assertIs<RecapCard.Thanks>(recapCards(report(detail = false), hideTitles = false).last())
    }
}
