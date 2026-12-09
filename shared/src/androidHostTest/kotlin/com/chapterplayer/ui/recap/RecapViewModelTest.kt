package com.chapterplayer.ui.recap

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.stats.ListeningClock
import com.chapterplayer.data.stats.ListeningLogEntry
import com.chapterplayer.domain.stats.DayZone
import com.chapterplayer.domain.stats.MS_PER_DAY
import com.chapterplayer.domain.stats.RecapCard
import com.chapterplayer.domain.stats.epochDayOf
import com.chapterplayer.testing.FakeBookRepository
import com.chapterplayer.testing.FakeDownloadOverview
import com.chapterplayer.testing.FakeDownloadStates
import com.chapterplayer.testing.FakeListeningLog
import com.chapterplayer.testing.FakeServerList
import com.chapterplayer.testing.testServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RecapViewModelTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private val today = epochDayOf(2026, 12, 3)

    private inner class Setup(year: Int = 2026) {
        val books = FakeBookRepository(listOf(AudioBook("abs_a", "Secret Title", "Ann Lee", "", 36_000_000L, emptyList(), "", null, ServerSource.ABS, "s1")))
        val log = FakeListeningLog()
        val vm = RecapViewModel(
            year, books, FakeDownloadStates(), FakeDownloadOverview(), log, FakeServerList(listOf(testServer("s1"))), DayZone.UTC,
            object : ListeningClock {
                override fun monoMs() = 0L
                override fun nowMs() = today * MS_PER_DAY + 3_600_000L
            },
            Dispatchers.Main,
        )
    }

    private val hourDay = epochDayOf(2026, 5, 1)

    @Test
    fun `cards follow the hide switch`() = runTest {
        val s = Setup()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { s.vm.uiState.collect {} }
        s.log.log.value = listOf(ListeningLogEntry(hourDay, "abs_a", "s1", ServerSource.ABS, 7_200, 7_200))
        assertFalse(s.vm.uiState.value.loading)
        val top = { s.vm.uiState.value.cards.filterIsInstance<RecapCard.TopBook>().singleOrNull() }
        assertEquals("Secret Title", top()?.title)

        s.vm.onHideTitles(true)

        assertTrue(s.vm.uiState.value.hideTitles)
        assertNull(top()?.title)
    }

    @Test
    fun `no recap year gives empty cards`() = runTest {
        val s = Setup()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { s.vm.uiState.collect {} }
        s.log.log.value = listOf(ListeningLogEntry(hourDay, "abs_a", "s1", ServerSource.ABS, 600, 600))
        assertEquals(emptyList(), s.vm.uiState.value.cards)
        assertFalse(s.vm.uiState.value.loading)
    }
}
