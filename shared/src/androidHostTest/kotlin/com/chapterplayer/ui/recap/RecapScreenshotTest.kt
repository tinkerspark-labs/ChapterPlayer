package com.chapterplayer.ui.recap

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.chapterplayer.data.settings.ThemeMode
import com.chapterplayer.domain.stats.RecapCard
import com.chapterplayer.domain.stats.ShelfBook
import com.chapterplayer.ui.screenshots.SCREENSHOT_OPTIONS
import com.chapterplayer.ui.screenshots.ScreenshotFrame
import com.chapterplayer.ui.screenshots.screenshotPath
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screenshot test of the recap cards: the number card, the shelf (with a spine for a missing cover or hidden title). Synthetic books only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-mdpi")
class RecapScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val hours = RecapCard.Hours(2026, "412", "hours of stories", "That is 17 days with a book in your ears.")
    private val shelf = RecapCard.Shelf(
        2026,
        (1..5).map { ShelfBook("book$it", "Synthetic Book $it") },
        "5 books",
        "finished in 2026",
    )
    private val hiddenShelf = shelf.copy(books = shelf.books.map { it.copy(title = null) })

    @Test fun hoursCard() = shot("recap_hours", hours)
    @Test fun shelfCard() = shot("recap_shelf", shelf)
    @Test fun missingCoverUsesSpine() = shot("recap_shelf_spines", hiddenShelf)
    @Test fun streakCard() = shot("recap_streak", RecapCard.Streak(2026, "12 days", "in a row: your longest run."))
    @Test fun topBookHidden() = shot("recap_top_hidden", RecapCard.TopBook(2026, "book1", null, null, "Your most listened book: 9 h 30 m."))

    private fun shot(name: String, card: RecapCard) {
        compose.setContent {
            ScreenshotFrame(ThemeMode.DARK, 1.0f, padded = false) {
                Box(Modifier.fillMaxWidth().aspectRatio(CARD_RATIO)) { RecapCardView(card, covers = emptyMap()) }
            }
        }
        compose.onRoot().captureRoboImage(screenshotPath(name), roborazziOptions = SCREENSHOT_OPTIONS)
    }
}
