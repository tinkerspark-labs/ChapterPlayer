package com.chapterplayer.ui.settings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.chapterplayer.data.settings.ThemeMode
import com.chapterplayer.domain.downloads.AutoDownloadNext
import com.chapterplayer.ui.screenshots.ScreenshotFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The one-row choice (Settings, Downloads and offline): the value on the row, a dialog of choices, nothing saved by a dismiss. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-mdpi")
class ChoiceRowCardTest {

    @get:Rule
    val compose = createComposeRule()

    private val next = listOf(
        ChoiceLine(AutoDownloadNext.OFF, "Off"),
        ChoiceLine(AutoDownloadNext.NEXT_1, "The next book"),
        ChoiceLine(AutoDownloadNext.NEXT_2, "The next two books"),
    )

    private fun show(
        onSelect: (AutoDownloadNext) -> Unit,
        choices: List<ChoiceLine<AutoDownloadNext>> = next,
        warning: String? = null,
        fontScale: Float = 1.0f,
    ) {
        compose.setContent {
            ScreenshotFrame(ThemeMode.DARK, fontScale, padded = false) {
                ChoiceRowCard(
                    title = "Download the next book",
                    choices = choices,
                    selected = AutoDownloadNext.OFF,
                    onSelect = onSelect,
                    note = "A note above the choices.",
                    warning = warning,
                )
            }
        }
    }

    @Test
    fun `the row shows the choice in effect and the others only after a tap`() {
        show(onSelect = {})
        compose.onNodeWithText("Download the next book").assertExists()
        compose.onNodeWithText("Off").assertExists()
        compose.onNodeWithText("The next book").assertDoesNotExist()
        compose.onNodeWithText("A note above the choices.").assertDoesNotExist()

        compose.onNodeWithText("Download the next book").performClick()

        compose.onNodeWithText("A note above the choices.").assertExists()
        compose.onNodeWithText("The next book").assertExists()
        compose.onNodeWithText("The next two books").assertExists()
        // The value on the row and the line in the dialog.
        compose.onAllNodesWithText("Off").assertCountEquals(2)
    }

    @Test
    fun `with large text the value sits under the title and the row still works`() {
        var chosen: AutoDownloadNext? = null
        show(onSelect = { chosen = it }, fontScale = 2.0f)
        compose.onNodeWithText("Download the next book").assertExists()
        compose.onNodeWithText("Off").assertExists()

        compose.onNodeWithText("Download the next book").performClick()
        compose.onNodeWithText("The next book").performClick()
        assertEquals(AutoDownloadNext.NEXT_1, chosen)
    }

    @Test
    fun `picking a choice saves it and closes the dialog`() {
        var chosen: AutoDownloadNext? = null
        show(onSelect = { chosen = it })
        compose.onNodeWithText("Download the next book").performClick()
        compose.onNodeWithText("The next two books").performClick()

        assertEquals(AutoDownloadNext.NEXT_2, chosen)
        compose.onNodeWithText("A note above the choices.").assertDoesNotExist()
    }

    @Test
    fun `closing the dialog saves nothing`() {
        var chosen: AutoDownloadNext? = null
        show(onSelect = { chosen = it })
        compose.onNodeWithText("Download the next book").performClick()
        compose.onNodeWithText("Close").performClick()

        assertNull(chosen)
        compose.onNodeWithText("A note above the choices.").assertDoesNotExist()
    }

    @Test
    fun `a row without choices opens nothing and a warning stays on the row`() {
        show(onSelect = {}, choices = emptyList(), warning = "The server chosen before was removed, so it asks.")
        compose.onNodeWithText("The server chosen before was removed, so it asks.").assertExists()
        compose.onNodeWithText("Download the next book").performClick()
        compose.onNodeWithText("A note above the choices.").assertDoesNotExist()
    }

    @Test
    fun `a row with one choice shows it and opens nothing`() {
        show(onSelect = {}, choices = listOf(ChoiceLine(AutoDownloadNext.OFF, "Off")))
        compose.onNodeWithText("Off").assertExists()
        compose.onNodeWithText("Download the next book").performClick()
        compose.onNodeWithText("A note above the choices.").assertDoesNotExist()
    }

    @Test
    fun `a saved storage limit the list does not offer still reads as itself`() {
        compose.setContent {
            ScreenshotFrame(ThemeMode.DARK, 1.0f, padded = false) { StorageLimitCard(limitBytes = 3_000_000_000L) {} }
        }
        compose.onNodeWithText("3 GB").assertExists()
    }

    @Test
    fun `the download location row shows the place and its free space and the dialog changes it`() {
        var picked: String? = null
        val locations = DownloadLocationsUi(
            options = listOf(LocationOption("internal", "Internal storage", "21 GB free"), LocationOption("sd", "SD card", "58 GB free")),
            selectedId = "internal",
        )
        compose.setContent {
            ScreenshotFrame(ThemeMode.DARK, 1.0f, padded = false) { DownloadLocationCard(locations) { picked = it } }
        }
        compose.onNodeWithText("Internal storage").assertExists()
        compose.onNodeWithText("21 GB free").assertExists()
        compose.onNodeWithText("SD card").assertDoesNotExist()

        compose.onNodeWithText("Download location").performClick()
        compose.onNodeWithText("SD card").performClick()
        assertEquals("sd", picked)
    }

    @Test
    fun `the storage limit row reads no limit for none and saves the chosen size`() {
        var picked: Long? = -1L
        compose.setContent {
            ScreenshotFrame(ThemeMode.DARK, 1.0f, padded = false) { StorageLimitCard(limitBytes = null) { picked = it } }
        }
        compose.onNodeWithText("No limit").assertExists()
        compose.onNodeWithText("Storage limit").performClick()
        compose.onNodeWithText("5 GB").performClick()
        assertEquals(5_000_000_000L, picked)
    }
}
