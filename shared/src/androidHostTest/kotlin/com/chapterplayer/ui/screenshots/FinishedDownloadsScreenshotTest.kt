package com.chapterplayer.ui.screenshots

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.chapterplayer.data.settings.ThemeMode
import com.chapterplayer.ui.downloads.FinishedDownloadRow
import com.chapterplayer.ui.downloads.FinishedDownloadsContent
import com.chapterplayer.ui.downloads.FinishedDownloadsUi
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshot test of the review list of "Remove finished downloads": the books, one unticked, the link and the button; dark and
 * light, at font scale 2.0, and with nothing to remove. Synthetic titles only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-mdpi")
class FinishedDownloadsScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test fun dark() = shot("finished_downloads_dark", ThemeMode.DARK, 1.0f, list)
    @Test fun light() = shot("finished_downloads_light", ThemeMode.LIGHT, 1.0f, list)
    @Test @Config(qualifiers = "w360dp-h1800dp-mdpi") fun scale200() = shot("finished_downloads_200", ThemeMode.DARK, 2.0f, list)
    @Test fun empty() = shot("finished_downloads_empty", ThemeMode.DARK, 1.0f, FinishedDownloadsUi())

    private val list = FinishedDownloadsUi(
        rows = listOf(
            FinishedDownloadRow("1", "The Lantern Road", "A. Writer · last played 212 days ago", "2.4 GB", true),
            FinishedDownloadRow("2", "Salt and Cinder", "B. Author · last played 97 days ago", "1.1 GB", true),
            FinishedDownloadRow("3", "A Very Long Title That Needs Two Lines To Show In Full Here", "C. Penname · last played 61 days ago", "860 MB", false),
            FinishedDownloadRow("4", "Quiet Harbour", "D. Novelist · last played 33 days ago", "540 MB", true),
            FinishedDownloadRow("5", "Ninth Orbit", "last played 12 days ago", "1.8 GB", true),
        ),
        selectedCount = 4,
        removeLabel = "Remove 4 books · 5.8 GB",
    )

    private fun shot(name: String, theme: ThemeMode, fontScale: Float, state: FinishedDownloadsUi) {
        compose.setContent {
            ScreenshotFrame(theme, fontScale, padded = false) {
                FinishedDownloadsContent(
                    state = state,
                    snackbar = SnackbarHostState(),
                    onBack = {},
                    onToggle = {},
                    onSelectAll = {},
                    onSelectNone = {},
                    onRemove = {},
                )
            }
        }
        compose.onRoot().captureRoboImage(screenshotPath(name), roborazziOptions = SCREENSHOT_OPTIONS)
    }
}
