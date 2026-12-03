package com.chapterplayer.ui.downloads

import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.upnext.InMemoryUpNext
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FinishedDownloadsViewModelTest {

    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private val gb = 1_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private class Setup(queue: List<String> = emptyList()) {
        val repo = FakeBookRepository(
            listOf(testBook("a", title = "Alpha"), testBook("b", title = "Bravo"), testBook("c", title = "Charlie"), testBook("d", title = "Delta"))
        )
        val overview = FakeDownloadOverview()
        val controller = FakeDownloadController()
        val upNext = InMemoryUpNext(queue)
        val vm = FinishedDownloadsViewModel(
            repo, FakeDownloadStates(), overview, controller, FakePlaybackController(), Dispatchers.Main,
            FakeConnectivity(), FakeAppSettings(), upNext = upNext, nowMs = { 100L * 24 * 60 * 60 * 1000 },
        )
    }

    // The card or the list is on screen: its state is followed (the view model's flows run only then).
    private fun TestScope.shown(s: Setup) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { s.vm.uiState.collect {} }
    }

    private fun finished(id: String, lastPlayedAt: Long = 5L) = ReadingProgress(id, 100L, 100L, lastPlayedAt, isFinished = true)

    private fun done(id: String, bytes: Long) = downloadRow(id, DownloadStatus.DONE, doneBytes = bytes, totalBytes = bytes)

    private fun Setup.ticked(): Set<String> = vm.uiState.value.rows.filter { it.selected }.map { it.key }.toSet()

    /** a, b and c finished with downloads (a played longest ago), d not finished. */
    private fun Setup.threeFinished() {
        repo.progress.value = listOf(
            finished("a", lastPlayedAt = 100L * day - 40 * day), finished("b", lastPlayedAt = 100L * day - 10 * day),
            finished("c", lastPlayedAt = 100L * day - 20 * day), ReadingProgress("d", 10L, 100L, 5L),
        )
        overview.rows.value = listOf(done("a", 2 * gb), done("b", gb), done("c", gb), done("d", gb))
    }

    @Test
    fun `the card is hidden when no finished book has a download`() = runTest {
        val s = Setup()
        shown(s)
        s.repo.progress.value = listOf(finished("a"))
        s.overview.rows.value = listOf(downloadRow("b", DownloadStatus.DONE, doneBytes = gb, totalBytes = gb))
        assertNull(s.vm.uiState.value.summary)
        assertEquals(emptyList(), s.vm.uiState.value.rows)
    }

    @Test
    fun `the card and the list show the finished downloads, played longest ago first, all ticked`() = runTest {
        val s = Setup()
        shown(s)
        s.threeFinished()

        val ui = s.vm.uiState.value
        assertEquals("3 downloads of finished books · 4 GB", ui.summary)
        assertEquals(listOf("Alpha", "Charlie", "Bravo"), ui.rows.map { it.title })
        assertEquals(listOf("2 GB", "1 GB", "1 GB"), ui.rows.map { it.size })
        assertEquals("Author · last played 40 days ago", ui.rows.first().details)
        assertTrue(ui.rows.all { it.selected })
        assertEquals(3, ui.selectedCount)
        assertEquals("Remove 3 books · 4 GB", ui.removeLabel)
    }

    @Test
    fun `unticking a book keeps it out of the removal and the label follows`() = runTest {
        val s = Setup()
        shown(s)
        s.threeFinished()
        val keyOfBravo = s.vm.uiState.value.rows.first { it.title == "Bravo" }.key

        s.vm.onToggle(keyOfBravo)
        assertEquals(2, s.vm.uiState.value.selectedCount)
        assertEquals("Remove 2 books · 3 GB", s.vm.uiState.value.removeLabel)

        s.vm.onRemoveSelected(s.ticked())
        advanceUntilIdle()
        assertEquals(listOf("remove a", "remove c"), s.controller.calls)
        assertEquals("Removed 2 downloads and freed 3 GB", s.vm.message.value)
    }

    @Test
    fun `select none and select all`() = runTest {
        val s = Setup()
        shown(s)
        s.threeFinished()

        s.vm.onSelectNone()
        assertEquals(0, s.vm.uiState.value.selectedCount)
        assertEquals("Remove", s.vm.uiState.value.removeLabel)
        // Nothing ticked: the button does nothing.
        s.vm.onRemoveSelected(s.ticked())
        advanceUntilIdle()
        assertEquals(emptyList(), s.controller.calls)

        s.vm.onSelectAll()
        assertEquals(3, s.vm.uiState.value.selectedCount)
    }

    @Test
    fun `a book that starts to qualify later is ticked and one that stops qualifying drops out`() = runTest {
        val s = Setup()
        shown(s)
        s.repo.progress.value = listOf(finished("a"))
        s.overview.rows.value = listOf(done("a", gb), done("b", gb))
        s.vm.onSelectNone()
        assertEquals(0, s.vm.uiState.value.selectedCount)

        // b is finished too: it is new to the list, so it is ticked (a stays unticked).
        s.repo.progress.value = listOf(finished("a"), finished("b"))
        assertEquals(listOf("Alpha", "Bravo"), s.vm.uiState.value.rows.map { it.title }.sorted())
        assertEquals(1, s.vm.uiState.value.selectedCount)

        // A sync un-finishes a: it drops out of the list.
        s.repo.progress.value = listOf(ReadingProgress("a", 10L, 100L, 6L), finished("b"))
        assertEquals(listOf("Bravo"), s.vm.uiState.value.rows.map { it.title })

        // It is finished again later: it forgot the untick, so it comes back ticked.
        s.repo.progress.value = listOf(finished("a"), finished("b"))
        assertEquals(listOf("Alpha", "Bravo"), s.vm.uiState.value.rows.map { it.title }.sorted())
        assertTrue(s.vm.uiState.value.rows.all { it.selected })
    }

    @Test
    fun `only the books ticked when the button was tapped are removed`() = runTest {
        val s = Setup()
        shown(s)
        s.threeFinished()
        val seen = s.ticked()
        assertEquals(3, seen.size)

        // d is finished and downloaded a moment later, after the list was drawn.
        s.repo.progress.value = s.repo.progress.value.filter { it.bookId != "d" } + finished("d", lastPlayedAt = 1L)
        s.vm.onRemoveSelected(seen)
        advanceUntilIdle()

        assertEquals(setOf("remove a", "remove b", "remove c"), s.controller.calls.toSet())
    }

    @Test
    fun `the book Up next starts stays out of the list`() = runTest {
        val s = Setup(queue = listOf("c"))
        shown(s)
        s.threeFinished()
        assertEquals(listOf("Alpha", "Bravo"), s.vm.uiState.value.rows.map { it.title })
    }

    @Test
    fun `a failed removal is counted and the others still go`() = runTest {
        val s = Setup()
        shown(s)
        s.threeFinished()
        s.controller.failWith = IllegalStateException("busy")
        s.vm.onRemoveSelected(s.ticked())
        advanceUntilIdle()
        assertEquals("No download could be removed. Try again.", s.vm.message.value)
        assertEquals(false, s.vm.uiState.value.removing)

        s.vm.onMessageShown()
        assertNull(s.vm.message.value)
    }
}
