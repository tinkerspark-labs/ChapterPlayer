package com.chapterplayer.domain.stats

/** A book on the recap's shelf; [title] is null when the person hides titles (the card then draws a coloured spine). */
data class ShelfBook(val bookId: String, val title: String?)

/** One swipeable recap card. Every string is final text: with titles hidden no title or author is in any card. */
sealed interface RecapCard {
    val year: Int

    data class Hours(override val year: Int, val headline: String, val caption: String, val detail: String) : RecapCard
    data class Shelf(override val year: Int, val books: List<ShelfBook>, val headline: String, val caption: String) : RecapCard
    data class TopBook(override val year: Int, val bookId: String, val title: String?, val author: String?, val caption: String) : RecapCard
    data class Streak(override val year: Int, val headline: String, val caption: String) : RecapCard
    data class SeriesDone(override val year: Int, val headline: String, val caption: String) : RecapCard
    data class Personal(override val year: Int, val label: String, val caption: String) : RecapCard
    data class Thanks(override val year: Int, val caption: String) : RecapCard
}

private const val SHELF_MAX = 12
private const val SECONDS_PER_DAY = 86_400L

/** The cards of [report] in order; a card with no data is left out, and Thanks is always last. */
fun recapCards(report: RecapReport, hideTitles: Boolean): List<RecapCard> {
    val year = report.year
    val hours = report.listenedSeconds / 3_600L
    val days = report.listenedSeconds / SECONDS_PER_DAY
    val cards = mutableListOf<RecapCard>()
    cards += RecapCard.Hours(
        year = year,
        headline = groupThousands(hours),
        caption = if (hours == 1L) "hour of stories" else "hours of stories",
        detail = if (days >= 1) "That is ${if (days == 1L) "1 day" else "$days days"} with a book in your ears." else "",
    )
    if (report.hasBookDetail && report.booksFinished.isNotEmpty()) {
        cards += RecapCard.Shelf(
            year = year,
            books = report.booksFinished.take(SHELF_MAX).map { ShelfBook(it.bookId, it.title.takeUnless { hideTitles }) },
            headline = booksText(report.booksFinished.size),
            caption = "finished in $year",
        )
    }
    report.topBooks.firstOrNull()?.takeIf { report.hasBookDetail }?.let { top ->
        cards += RecapCard.TopBook(
            year = year,
            bookId = top.bookId,
            title = top.title.takeUnless { hideTitles },
            author = top.author.takeUnless { hideTitles },
            caption = "Your most listened book: ${formatListened(top.seconds)}.",
        )
    }
    if (report.longestStreakDays >= 2) {
        cards += RecapCard.Streak(year, streakText(report.longestStreakDays), "in a row: your longest run.")
    }
    if (report.hasBookDetail && report.seriesFinished >= 1) {
        cards += RecapCard.SeriesDone(year, report.seriesFinished.toString(), "series finished")
    }
    report.personality?.let { cards += RecapCard.Personal(year, personalityLabel(it), personalityCaption(it)) }
    cards += RecapCard.Thanks(year, "Thanks for listening in $year.")
    return cards
}

private fun personalityLabel(p: Personality) = when (p) {
    Personality.WEEKEND -> "The weekend listener"
    Personality.MARATHON -> "The marathoner"
    Personality.STEADY -> "The steady one"
}

private fun personalityCaption(p: Personality) = when (p) {
    Personality.WEEKEND -> "Weekends were your reading time."
    Personality.MARATHON -> "You do marathons: one day ran over 5 hours."
    Personality.STEADY -> "You showed up most days of the year."
}
