package com.chapterplayer.data.downloads

import com.chapterplayer.data.favourites.InMemoryFavourites
import com.chapterplayer.data.merge.FixedSourceMerging
import com.chapterplayer.data.merge.MergedLibrary
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.playback.PlaybackState
import com.chapterplayer.data.upnext.InMemoryUpNext
import com.chapterplayer.domain.browse.MergeContext
import com.chapterplayer.domain.downloads.AutoDownloadNext
import com.chapterplayer.domain.downloads.AutoRemoveFinished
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AutoDownloadsRunTest {

    private val saga = listOf(
        testBook("s1", seriesName = "Saga").copy(seriesSequence = "1", durationMs = 100_000L),
        testBook("s2", seriesName = "Saga").copy(seriesSequence = "2", durationMs = 100_000L),
        testBook("s3", seriesName = "Saga").copy(seriesSequence = "3", durationMs = 100_000L),
    )
    private val other = testBook("x").copy(durationMs = 100_000L)
    private val player = FakePlaybackController()
    private val repo = FakeBookRepository(saga + other)
    private val states = FakeDownloadStates()
    private val controller = FakeDownloadController()
    private val overview = FakeDownloadOverview()
    private val favourites = InMemoryFavourites()
    private val settings = FakeAppSettings()
    private val connectivity = FakeConnectivity()
    private val queue = InMemoryUpNext()
    private var clock = 10L * 24 * 60 * 60 * 1000

    private fun TestScope.autoDownloads(): AutoDownloads {
        val merging = FixedSourceMerging(MergeContext(onlineServerIds = setOf("s1")))
        return AutoDownloads(
            player, MergedLibrary(repo, states, merging), queue, controller, overview, favourites, settings, merging, connectivity,
            backgroundScope, nowMs = { clock }, settleMs = 1_000L, clockEveryMs = 5_000L,
        ).also { it.start() }
    }

    private fun playing(id: String, position: Long, ended: Boolean = false) {
        player.playback.value = PlaybackState(bookId = id, isPlaying = true, positionMs = position, durationMs = 100_000L, ended = ended)
    }

    private fun finished(id: String, lastPlayedAt: Long = clock) {
        repo.progress.value = repo.progress.value.filter { it.bookId != id } +
            ReadingProgress(id, 100_000L, 100_000L, lastPlayedAt, isFinished = true)
    }

    private fun enqueued() = controller.calls.filter { it.startsWith("enqueue") }
    private fun removed() = controller.calls.filter { it.startsWith("remove") }

    // -- Fetching ahead --------------------------------------------------------------------------

    @Test
    fun `the next book of the series is queued once the playing book is at ninety percent`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoNext.value = AutoDownloadNext.NEXT_1
        autoDownloads()

        playing("s1", 50_000)
        assertEquals(emptyList(), enqueued())
        playing("s1", 91_000)
        advanceUntilIdle()

        assertEquals(listOf("enqueue s2"), enqueued())
        assertTrue(settings.autoDownloadHandled("s1"))
    }

    @Test
    fun `a book is handled once, so a download the person removed is not fetched again`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoNext.value = AutoDownloadNext.NEXT_1
        autoDownloads()

        playing("s1", 91_000)
        advanceUntilIdle()
        controller.calls.clear()
        // Paused and played again near the end, with the next book not downloaded.
        playing("s1", 92_000)
        player.playback.value = PlaybackState()
        playing("s1", 95_000)
        advanceUntilIdle()

        assertEquals(emptyList(), enqueued())
    }

    @Test
    fun `two books ahead and an Up next queue deciding first`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoNext.value = AutoDownloadNext.NEXT_2
        autoDownloads()
        playing("s1", 95_000)
        advanceUntilIdle()
        assertEquals(listOf("enqueue s2", "enqueue s3"), enqueued())

        controller.calls.clear()
        queue.ids.value = listOf("x")
        playing("s2", 95_000)
        advanceUntilIdle()
        assertEquals(listOf("enqueue x"), enqueued())
    }

    @Test
    fun `nothing is fetched while the setting is off or the next book is already on the phone`() = runTest(UnconfinedTestDispatcher()) {
        autoDownloads()
        playing("s1", 95_000)
        advanceUntilIdle()
        assertEquals(emptyList(), enqueued())

        states.states.value = mapOf("s2" to DownloadState.DOWNLOADED)
        settings.autoNext.value = AutoDownloadNext.NEXT_1
        advanceUntilIdle()
        // Already on the phone: nothing to fetch, and the book counts as handled.
        assertEquals(emptyList(), enqueued())
        assertTrue(settings.autoDownloadHandled("s1"))
    }

    @Test
    fun `turning the choice on while a book is already past ninety percent fetches the next one`() = runTest(UnconfinedTestDispatcher()) {
        autoDownloads()
        playing("s1", 95_000)
        advanceUntilIdle()
        assertEquals(emptyList(), enqueued())

        settings.autoNext.value = AutoDownloadNext.NEXT_1
        advanceUntilIdle()
        assertEquals(listOf("enqueue s2"), enqueued())
    }

    @Test
    fun `offline at the end of a book it waits for the network`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoNext.value = AutoDownloadNext.NEXT_1
        connectivity.online.value = false
        autoDownloads()
        playing("s1", 95_000)
        advanceUntilIdle()
        assertEquals(emptyList(), enqueued())

        connectivity.online.value = true
        advanceUntilIdle()
        assertEquals(listOf("enqueue s2"), enqueued())
    }

    @Test
    fun `a failing queue call never breaks the watcher`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoNext.value = AutoDownloadNext.NEXT_1
        controller.failWith = IllegalStateException("disk full")
        autoDownloads()
        playing("s1", 95_000)
        advanceUntilIdle()

        controller.failWith = null
        controller.calls.clear()
        playing("s2", 95_000)
        advanceUntilIdle()
        assertEquals(listOf("enqueue s3"), enqueued())
    }

    // -- Removing finished downloads --------------------------------------------------------------

    private fun done(vararg ids: String) {
        overview.rows.value = ids.map { downloadRow(it, DownloadStatus.DONE, doneBytes = 1_000, totalBytes = 1_000) }
        states.states.value = ids.associateWith { DownloadState.DOWNLOADED }
    }

    @Test
    fun `right away removes a finished download after the library settles and keeps the book playing`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoRemove.value = AutoRemoveFinished.RIGHT_AWAY
        autoDownloads()
        done("s1", "s2", "x")
        finished("s1")
        finished("s2")
        player.playback.value = PlaybackState(bookId = "s2", isPlaying = true, positionMs = 10, durationMs = 100_000L)

        runCurrent()
        assertEquals(emptyList(), removed())
        advanceTimeBy(1_500)
        runCurrent()

        // s1 is finished and not playing; s2 is the loaded book; x is not finished.
        assertEquals(listOf("remove s1"), removed())
    }

    @Test
    fun `progress written every few seconds while another book plays does not hold the removal back`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoRemove.value = AutoRemoveFinished.RIGHT_AWAY
        autoDownloads()
        done("s1", "s2")
        finished("s1")
        player.playback.value = PlaybackState(bookId = "s2", isPlaying = true, positionMs = 10, durationMs = 100_000L)
        // The playing book's progress is saved every 400 ms (faster than the 1 s wait), and each save changes the library.
        repeat(8) { n ->
            repo.progress.value = repo.progress.value.filter { it.bookId != "s2" } +
                ReadingProgress("s2", 1_000L * (n + 1), 100_000L, clock + n)
            advanceTimeBy(400)
            runCurrent()
        }
        assertEquals(listOf("remove s1"), removed())
    }

    @Test
    fun `a finished book downloaded again on purpose stays until it is played`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoRemove.value = AutoRemoveFinished.RIGHT_AWAY
        autoDownloads()
        // Finished a week ago; downloaded again just now (after it was last played).
        finished("s1", lastPlayedAt = clock - 7L * 24 * 60 * 60 * 1000)
        overview.rows.value = listOf(downloadRow("s1", DownloadStatus.DONE, doneBytes = 1_000, totalBytes = 1_000, updatedAt = clock))
        states.states.value = mapOf("s1" to DownloadState.DOWNLOADED)
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(emptyList(), removed())

        // Played to the end after the download: it goes.
        finished("s1", lastPlayedAt = clock + 1_000)
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(listOf("remove s1"), removed())
    }

    @Test
    fun `a book whose next book could not be reached is not marked handled`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoNext.value = AutoDownloadNext.NEXT_1
        val offlineMerging = FixedSourceMerging(MergeContext(onlineServerIds = setOf("other-server")))
        AutoDownloads(
            player, MergedLibrary(repo, states, offlineMerging), queue, controller, overview, favourites, settings, offlineMerging,
            connectivity, backgroundScope, nowMs = { clock }, settleMs = 1_000L, clockEveryMs = 5_000L,
        ).start()
        playing("s1", 95_000)
        advanceUntilIdle()
        assertEquals(emptyList(), enqueued())
        assertEquals(false, settings.autoDownloadHandled("s1"))
    }

    @Test
    fun `a favourite and the book Up next starts are kept`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoRemove.value = AutoRemoveFinished.RIGHT_AWAY
        autoDownloads()
        done("s1", "s2", "s3")
        finished("s1")
        finished("s2")
        finished("s3")
        favourites.add(listOf("s1"))
        queue.ids.value = listOf("s2")

        advanceTimeBy(1_500)
        runCurrent()

        assertEquals(listOf("remove s3"), removed())
    }

    @Test
    fun `off removes nothing and a week waits for the age`() = runTest(UnconfinedTestDispatcher()) {
        autoDownloads()
        done("s1")
        finished("s1")
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(emptyList(), removed())

        settings.autoRemove.value = AutoRemoveFinished.AFTER_7_DAYS
        advanceTimeBy(1_500)
        runCurrent()
        // Played a moment ago: too recent.
        assertEquals(emptyList(), removed())

        clock += 8L * 24 * 60 * 60 * 1000
        // Nothing else changed: the clock input notices that a week has passed.
        advanceTimeBy(6_500)
        runCurrent()
        assertEquals(listOf("remove s1"), removed())
    }

    @Test
    fun `a removal that fails is tried again later and breaks nothing`() = runTest(UnconfinedTestDispatcher()) {
        settings.autoRemove.value = AutoRemoveFinished.RIGHT_AWAY
        controller.failWith = IllegalStateException("busy")
        autoDownloads()
        done("s1")
        finished("s1")
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(listOf("remove s1"), removed())

        controller.failWith = null
        advanceTimeBy(6_500)
        runCurrent()
        assertTrue(removed().size >= 2)
    }
}
