package com.chapterplayer.ui.details

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.chapterplayer.data.settings.ThemeMode
import com.chapterplayer.ui.screenshots.ScreenshotFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

/** The "Merge with…" sheet: the likeliest book carries its note, the others do not, and a tap picks the book. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h900dp-mdpi")
class MergeWithSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val sheet = MergeSheetUi(
        candidates = listOf(
            MergeCandidateRow(
                "q2", "Project Hail Mary: A Novel", "Andy Weir", "Plex", "Server two",
                matchNote = "Likely the same book · same author · similar length",
            ),
            MergeCandidateRow("q1", "Another Story", "Someone Else", "Plex", "Server two"),
        ),
    )

    private fun show(onChosen: (String) -> Unit) {
        val actions = SourceActions(
            onSourceChosen = {}, onSourceSheetDismissed = {}, onNotSameBook = {}, onMergeWith = {},
            onMergeQueryChanged = {}, onMergeCandidateChosen = onChosen, onMergeSheetDismissed = {},
        )
        compose.setContent { ScreenshotFrame(ThemeMode.DARK, 1.0f, padded = false) { MergeWithSheet(sheet, actions) } }
    }

    @Test
    fun `the likely book shows its note and the others do not`() {
        show {}
        compose.onNodeWithText("Project Hail Mary: A Novel").assertExists()
        compose.onNodeWithText("Likely the same book · same author · similar length").assertExists()
        compose.onNodeWithText("Another Story").assertExists()
        compose.onNodeWithText("The likeliest matches come first.", substring = true).assertExists()
    }

    @Test
    fun `a tap on a book picks it`() {
        var chosen: String? = null
        show { chosen = it }
        compose.onNodeWithText("Another Story").performClick()
        assertEquals("q1", chosen)
    }
}
