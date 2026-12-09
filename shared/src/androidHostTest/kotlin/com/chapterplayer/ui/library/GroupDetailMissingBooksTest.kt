package com.chapterplayer.ui.library

import com.chapterplayer.data.connectivity.ConnectivityMonitor
import com.chapterplayer.data.series.InMemorySeriesCatalog
import com.chapterplayer.data.series.StoredSeries
import com.chapterplayer.domain.browse.seriesCatalogKey
import com.chapterplayer.domain.browse.BrowseQueryStore
import com.chapterplayer.domain.browse.KnownBook
import com.chapterplayer.testing.FakeAppSettings
import com.chapterplayer.testing.FakeBookRepository
import com.chapterplayer.testing.FakeDownloadStates
import com.chapterplayer.testing.testBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class GroupDetailMissingBooksTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private val online = object : ConnectivityMonitor { override val isOnline: Flow<Boolean> = MutableStateFlow(true) }
    private val books = listOf(testBook("a", seriesName = "Saga").copy(seriesSequence = "1", title = "One"))
    private val settings = FakeAppSettings()
    private val catalog = InMemorySeriesCatalog()

    private fun vm(kind: LibraryView = LibraryView.SERIES, key: String = "saga") =
        GroupDetailViewModel(kind, key, FakeBookRepository(books), FakeDownloadStates(), BrowseQueryStore(), online, settings, Dispatchers.Main, catalog = catalog)

    private fun TestScope.state(vm: GroupDetailViewModel): () -> GroupDetailUiState {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        return { vm.uiState.value }
    }

    private suspend fun save() = catalog.put(seriesCatalogKey(books.first().serverId, "saga"), StoredSeries(1L, listOf(KnownBook(1.0, "One"), KnownBook(2.0, "Two"))))

    @Test
    fun `with the setting on and a saved list the series page has the missing book`() = runTest {
        settings.missingBooksLookupFlow.value = true
        save()
        val view = state(vm())().seriesPage
        assertEquals(listOf("One", "Two"), assertNotNull(view).view.slots.map { it.title })
    }

    @Test
    fun `with the setting off there is no series view`() = runTest {
        save()
        assertNull(state(vm())().seriesPage)
    }

    @Test
    fun `nothing missing or another kind of group has no series view`() = runTest {
        settings.missingBooksLookupFlow.value = true
        assertNull(state(vm())().seriesPage)
        save()
        assertNull(state(vm(LibraryView.AUTHORS, "author"))().seriesPage)
    }
}
