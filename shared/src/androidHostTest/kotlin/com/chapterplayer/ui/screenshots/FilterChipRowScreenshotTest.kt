package com.chapterplayer.ui.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.chapterplayer.data.settings.ThemeMode
import com.chapterplayer.domain.browse.BrowseSort
import com.chapterplayer.domain.browse.FilterChip
import com.chapterplayer.ui.library.FilterChipRow
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshot test of the Library's quick filters with the Sort and Filter buttons: the default order (grey Sort icon), a changed
 * order (amber icon) with a server filter, and at font scale 2.0. Synthetic labels only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h120dp-mdpi")
class FilterChipRowScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test fun defaultOrder() = shot("library_chips_default", ThemeMode.DARK, 1.0f, BrowseSort.RECENTLY_ADDED, false, null)
    @Test fun changedOrder() = shot("library_chips_sorted", ThemeMode.DARK, 1.0f, BrowseSort.RELEASE_DATE, true, "Server one")
    @Test fun light() = shot("library_chips_light", ThemeMode.LIGHT, 1.0f, BrowseSort.TITLE, false, null)
    @Test @Config(qualifiers = "w360dp-h160dp-mdpi") fun scale200() = shot("library_chips_200", ThemeMode.DARK, 2.0f, BrowseSort.RECENTLY_ADDED, false, null)

    private fun shot(name: String, theme: ThemeMode, fontScale: Float, sort: BrowseSort, reversed: Boolean, serverChip: String?) {
        compose.setContent {
            ScreenshotFrame(theme, fontScale, padded = false) {
                FilterChipRow(
                    selected = FilterChip.ALL,
                    onSelected = {},
                    onOpenSheet = {},
                    serverChip = serverChip,
                    sort = sort,
                    sortReversed = reversed,
                )
            }
        }
        compose.onRoot().captureRoboImage(screenshotPath(name), roborazziOptions = SCREENSHOT_OPTIONS)
    }
}
