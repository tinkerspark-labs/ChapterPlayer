package com.chapterplayer.domain.stats

import com.chapterplayer.domain.browse.BrowseItem

/*
 * The yearly recap as pure rules: one calendar year of listening in the phone's zone, from the same inputs as the
 * statistics page. The log has one row per day and book (no time of day), so the personality label uses only days.
 */

/** A year with less listening than this has no recap. */
const val RECAP_MIN_SECONDS = 3_600L

/** The fun label of the year, from day totals only. */
enum class Personality { WEEKEND, MARATHON, STEADY }

/** A book in the recap; [seconds] is the time the app logged for it in the year, [finishedAt] epoch ms (0 = not finished). */
data class RecapBook(val bookId: String, val title: String, val author: String?, val seconds: Long, val finishedAt: Long)

/** [hasBookDetail] is false for a year known only from servers' imported history (no per-book data). */
data class RecapReport(
    val year: Int,
    val listenedSeconds: Long,
    val longestDay: Pair<Int, Long>?,
    val longestStreakDays: Int,
    /** Monday = 0; null when nothing was listened. */
    val busiestWeekday: Int?,
    val timeSavedSeconds: Long,
    val booksFinished: List<RecapBook>,
    val booksStarted: Int,
    val seriesFinished: Int,
    val topBooks: List<RecapBook>,
    val topAuthors: List<Ranked>,
    val personality: Personality?,
    val hasBookDetail: Boolean,
)

private const val WEEKEND_SHARE_PERCENT = 45
private const val MARATHON_SECONDS = 5 * 3_600L
private const val STEADY_SHARE_PERCENT = 60
private const val TOP_BOOKS = 5

fun yearRange(year: Int): DayRange = DayRange(epochDayOf(year, 1, 1), epochDayOf(year, 12, 31))

/** The longest run of consecutive days inside [range] with at least [STREAK_MIN_SECONDS] of listening. */
fun longestStreak(totals: Map<Int, DayTotal>, range: DayRange): Int {
    var best = 0
    var run = 0
    for (day in range.first..range.last) {
        if ((totals[day]?.seconds ?: 0L) >= STREAK_MIN_SECONDS) {
            run++
            if (run > best) best = run
        } else {
            run = 0
        }
    }
    return best
}

/** True from 1 December of [year] on, in that year and every later one. */
fun recapOpen(today: Int, year: Int): Boolean = today >= epochDayOf(year, 12, 1)

/** The year the Home card shows: this year's recap from 1 December, unless it was dismissed or has no recap. */
fun homeRecapYear(today: Int, dismissedYear: Int, hasRecap: (Int) -> Boolean): Int? {
    val year = civilDate(today).year
    return year.takeIf { recapOpen(today, it) && it != dismissedYear && hasRecap(it) }
}

private fun yearSeconds(input: StatsInput, range: DayRange): Long =
    dayTotals(input.log, input.importedDays).filterKeys { it in range }.values.sumOf { it.seconds }

/** Years with a recap, newest first. */
fun recapYears(input: StatsInput): List<Int> =
    dayTotals(input.log, input.importedDays).filterValues { it.seconds > 0L }.keys
        .map { civilDate(it).year }.distinct().sortedDescending()
        .filter { yearSeconds(input, yearRange(it)) >= RECAP_MIN_SECONDS }

/** The recap of [year]; null when the year has under [RECAP_MIN_SECONDS] of listening. */
fun buildRecap(input: StatsInput, year: Int): RecapReport? {
    val range = yearRange(year)
    val totals = dayTotals(input.log, input.importedDays)
    val listened = totals.filterKeys { it in range }.values.sumOf { it.seconds }
    if (listened < RECAP_MIN_SECONDS) return null
    val log = input.log.filter { it.day in range }
    val hasDetail = log.isNotEmpty()
    val weekdays = weekdayTotals(totals, range)
    val byId = entriesById(input.items)
    val perBook = LinkedHashMap<String, Pair<BrowseItem, Long>>()
    for (e in log) {
        val entry = byId[e.bookId] ?: continue
        perBook[entry.book.id] = entry to ((perBook[entry.book.id]?.second ?: 0L) + e.wallSeconds)
    }
    fun recapBook(item: BrowseItem, seconds: Long, finishedAt: Long) =
        RecapBook(item.book.id, item.book.title, item.book.author.ifBlank { null }, seconds, finishedAt)
    val finished = if (!hasDetail) emptyList() else input.items.filter { item ->
        isDone(item) && epochDayOf(item.progress!!.lastPlayedAt, input.zone) in range
    }.sortedByDescending { it.progress!!.lastPlayedAt }
        .map { recapBook(it, perBook[it.book.id]?.second ?: 0L, it.progress!!.lastPlayedAt) }
    val top = if (!hasDetail) emptyList() else perBook.values
        .sortedWith(compareByDescending<Pair<BrowseItem, Long>> { it.second }.thenBy { it.first.book.title.lowercase() })
        .take(TOP_BOOKS).map { (item, seconds) -> recapBook(item, seconds, 0L) }
    return RecapReport(
        year = year,
        listenedSeconds = listened,
        longestDay = longestDay(totals, range),
        longestStreakDays = longestStreak(totals, range),
        busiestWeekday = weekdays.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0L }?.index,
        timeSavedSeconds = timeSaved(input.log, range),
        booksFinished = finished,
        booksStarted = if (hasDetail) log.map { it.bookId }.distinct().size else 0,
        seriesFinished = if (hasDetail) seriesProgress(input.items).finished.count { epochDayOf(it.finishedAt, input.zone) in range } else 0,
        topBooks = top,
        topAuthors = if (hasDetail) topListened(TopKind.AUTHORS, input.log, input.importedItems, input.items, range, includeEarlier = false) else emptyList(),
        personality = if (hasDetail) personalityOf(totals, range, input.today, listened) else null,
        hasBookDetail = hasDetail,
    )
}

private fun personalityOf(totals: Map<Int, DayTotal>, range: DayRange, today: Int, listened: Long): Personality? {
    val weekend = weekdayTotals(totals, range).let { it[5] + it[6] }
    val longest = longestDay(totals, range)?.second ?: 0L
    val elapsed = (minOf(range.last, today) - range.first + 1).coerceAtLeast(1)
    val activeDays = totals.count { it.key in range && it.value.seconds >= STREAK_MIN_SECONDS }
    return when {
        weekend * 100 >= listened * WEEKEND_SHARE_PERCENT -> Personality.WEEKEND
        longest >= MARATHON_SECONDS -> Personality.MARATHON
        activeDays * 100 >= elapsed * STEADY_SHARE_PERCENT -> Personality.STEADY
        else -> null
    }
}
