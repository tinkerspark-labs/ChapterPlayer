package com.chapterplayer.ui.downloads

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.settings.ThemeMode
import com.chapterplayer.domain.downloads.DownloadStatus
import com.chapterplayer.testing.FakeAppSettings
import com.chapterplayer.testing.FakeBookRepository
import com.chapterplayer.testing.FakeConnectivity
import com.chapterplayer.testing.FakeDownloadController
import com.chapterplayer.testing.FakeDownloadOverview
import com.chapterplayer.testing.FakeDownloadStates
import com.chapterplayer.testing.FakePlaybackController
import com.chapterplayer.testing.downloadRow
import com.chapterplayer.testing.testBook
import com.chapterplayer.ui.screenshots.ScreenshotFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

/** The review list of "Remove finished downloads" and the card that opens it: ticking, the select all or none link, the button. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-mdpi")
class FinishedDownloadsContentTest {

    @get:Rule
    val compose = createComposeRule()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun rows(vararg ticked: Boolean) = listOf(
        FinishedDownloadRow("a", "Alpha", "Author · last played 40 days ago", "2 GB", ticked[0]),
        FinishedDownloadRow("b", "Bravo", "Author · last played 10 days ago", "1 GB", ticked[1]),
        FinishedDownloadRow("c", "Charlie", "", "1 GB", ticked[2]),
    )

    private class Calls {
        val toggled = mutableListOf<String>()
        var all = 0
        var none = 0
        var removed = 0
    }

    private fun show(state: FinishedDownloadsUi, calls: Calls, fontScale: Float = 1.0f) {
        compose.setContent {
            ScreenshotFrame(ThemeMode.DARK, fontScale, padded = false) {
                FinishedDownloadsContent(
                    state = state,
                    snackbar = SnackbarHostState(),
                    onBack = {},
                    onToggle = { calls.toggled += it },
                    onSelectAll = { calls.all++ },
                    onSelectNone = { calls.none++ },
                    onRemove = { calls.removed++ },
                )
            }
        }
    }

    @Test
    fun `a tap on a book ticks or unticks it`() {
        val calls = Calls()
        show(FinishedDownloadsUi(rows = rows(true, true, true), selectedCount = 3, removeLabel = "Remove 3 books · 4 GB"), calls)
        compose.onNodeWithText("Alpha").assertExists()
        compose.onNodeWithText("Author · last played 40 days ago").assertExists()
        compose.onNodeWithText("2 GB").assertExists()

        compose.onNodeWithText("Bravo").performClick()
        assertEquals(listOf("b"), calls.toggled)
    }

    @Test
    fun `the link reads select none while everything is ticked and select all otherwise`() {
        val calls = Calls()
        show(FinishedDownloadsUi(rows = rows(true, true, true), selectedCount = 3, removeLabel = "Remove 3 books · 4 GB"), calls)
        compose.onNodeWithText("3 of 3 selected").assertExists()
        compose.onNodeWithText("Select none").performClick()
        assertEquals(1, calls.none)
    }

    @Test
    fun `with some unticked the link selects all`() {
        val calls = Calls()
        show(FinishedDownloadsUi(rows = rows(true, false, true), selectedCount = 2, removeLabel = "Remove 2 books · 3 GB"), calls)
        compose.onNodeWithText("2 of 3 selected").assertExists()
        compose.onNodeWithText("Select all").performClick()
        assertEquals(1, calls.all)
    }

    @Test
    fun `the button names what is ticked and removes`() {
        val calls = Calls()
        show(FinishedDownloadsUi(rows = rows(true, false, true), selectedCount = 2, removeLabel = "Remove 2 books · 3 GB"), calls)
        compose.onNodeWithText("Remove 2 books · 3 GB").assertIsEnabled().performClick()
        assertEquals(1, calls.removed)
    }

    @Test
    fun `the button is off with nothing ticked and while removing`() {
        show(FinishedDownloadsUi(rows = rows(false, false, false), selectedCount = 0, removeLabel = "Remove"), Calls())
        compose.onNodeWithText("Remove").assertIsNotEnabled()
    }

    @Test
    fun `while the downloads go the button says so and is off`() {
        show(FinishedDownloadsUi(rows = rows(true, true, true), selectedCount = 3, removeLabel = "Remove 3 books · 4 GB", removing = true), Calls())
        compose.onNodeWithText("Removing…").assertIsNotEnabled()
    }

    @Test
    fun `with nothing to remove the list says so and has no button`() {
        show(FinishedDownloadsUi(), Calls())
        compose.onNodeWithText("Nothing to remove. Downloads of books you have finished show up here.").assertExists()
        compose.onNodeWithText("Remove").assertDoesNotExist()
    }

    @Test
    fun `with large text the page still works`() {
        val calls = Calls()
        show(FinishedDownloadsUi(rows = rows(true, true, true), selectedCount = 3, removeLabel = "Remove 3 books · 4 GB"), calls, fontScale = 2.0f)
        compose.onNodeWithText("Alpha").performClick()
        assertEquals(listOf("a"), calls.toggled)
    }

    @Test
    fun `the card shows the count and space and opens the list`() {
        val repo = FakeBookRepository(listOf(testBook("a", title = "Alpha")))
        repo.progress.value = listOf(ReadingProgress("a", 100L, 100L, 5L, isFinished = true))
        val overview = FakeDownloadOverview(listOf(downloadRow("a", DownloadStatus.DONE, doneBytes = 2_000_000_000L, totalBytes = 2_000_000_000L)))
        val vm = FinishedDownloadsViewModel(
            repo, FakeDownloadStates(), overview, FakeDownloadController(), FakePlaybackController(), Dispatchers.Main,
            FakeConnectivity(), FakeAppSettings(),
        )
        var opened = 0
        compose.setContent {
            ScreenshotFrame(ThemeMode.DARK, 1.0f, padded = false) { RemoveFinishedDownloadsCard(onReview = { opened++ }, viewModel = vm) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Remove finished downloads").assertExists()
        compose.onNodeWithText("1 download of a finished book · 2 GB").assertExists()

        compose.onNodeWithText("Remove finished downloads").performClick()
        assertEquals(1, opened)
    }
}
