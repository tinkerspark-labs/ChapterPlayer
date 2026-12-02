package com.chapterplayer.ui.library

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.chapterplayer.data.PlatformFeatures
import com.chapterplayer.data.settings.ThemeMode
import com.chapterplayer.domain.browse.BrowseSort
import com.chapterplayer.ui.components.LocalPlatformFeatures
import com.chapterplayer.ui.screenshots.ScreenshotFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

/** The Library's Sort button: the menu of sorts with the one in use marked, "Reverse order", and what iOS does not offer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-mdpi")
class SortActionTest {

    @get:Rule
    val compose = createComposeRule()

    private class Calls {
        val sorts = mutableListOf<BrowseSort>()
        var reversed = 0
    }

    private fun show(
        calls: Calls,
        sort: BrowseSort = BrowseSort.RECENTLY_ADDED,
        reversed: Boolean = false,
        features: PlatformFeatures = PlatformFeatures.Full,
    ) {
        compose.setContent {
            ScreenshotFrame(ThemeMode.DARK, 1.0f, padded = false) {
                CompositionLocalProvider(LocalPlatformFeatures provides features) {
                    SortAction(sort, reversed, onSortSelected = { calls.sorts += it }, onReverse = { calls.reversed++ })
                }
            }
        }
    }

    @Test
    fun `the button says what the order is and opens the menu of sorts`() {
        show(Calls(), sort = BrowseSort.TITLE, reversed = true)
        compose.onNodeWithContentDescription("Sort, Title, Z to A").performClick()

        listOf("Recently added", "Recently played", "Title", "Author", "Length", "Release year", "Date downloaded", "Reverse order")
            .forEach { compose.onNodeWithText(it).assertExists() }
    }

    @Test
    fun `the sort in use is marked and picking another one tells the screen`() {
        val calls = Calls()
        show(calls, sort = BrowseSort.TITLE)
        compose.onNodeWithContentDescription("Sort, Title, A to Z").performClick()
        compose.onNodeWithText("Title").assertIsSelected()

        compose.onNodeWithText("Release year").performClick()

        assertEquals(listOf(BrowseSort.RELEASE_DATE), calls.sorts)
        // The menu closed.
        compose.onNodeWithText("Date downloaded").assertDoesNotExist()
    }

    @Test
    fun `reverse order is marked when on and flips the order when tapped`() {
        val calls = Calls()
        show(calls, reversed = true)
        compose.onNodeWithContentDescription("Sort, Recently added, oldest first").performClick()
        compose.onNodeWithText("Reverse order").assertIsOn()

        compose.onNodeWithText("Reverse order").performClick()

        assertEquals(1, calls.reversed)
        assertEquals(emptyList(), calls.sorts)
    }

    @Test
    fun `date downloaded is not offered where there are no downloads`() {
        show(Calls(), features = PlatformFeatures(downloads = false))
        compose.onNodeWithContentDescription("Sort, Recently added, newest first").performClick()

        compose.onNodeWithText("Release year").assertExists()
        compose.onNodeWithText("Date downloaded").assertDoesNotExist()
    }
}
