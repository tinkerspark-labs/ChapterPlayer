package com.chapterplayer.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chapterplayer.data.DownloadStates
import com.chapterplayer.data.connectivity.ConnectivityMonitor
import com.chapterplayer.data.merge.SourceMerging
import com.chapterplayer.data.favourites.FavouritesRepository
import com.chapterplayer.data.favourites.NoFavourites
import com.chapterplayer.data.model.BookCollection
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.data.series.NoSeriesCatalog
import com.chapterplayer.data.series.SeriesCatalogLookup
import com.chapterplayer.data.series.SeriesCatalogRepository
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.data.settings.LibraryLayout
import com.chapterplayer.domain.browse.AudibleStore
import com.chapterplayer.domain.browse.BookGroup
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.browse.BrowseQuery
import com.chapterplayer.domain.browse.BrowseQueryStore
import com.chapterplayer.domain.browse.DownloadFilter
import com.chapterplayer.domain.browse.ProgressFilter
import com.chapterplayer.domain.browse.SeriesView
import com.chapterplayer.domain.browse.seriesCatalogKey
import com.chapterplayer.domain.browse.seriesView
import com.chapterplayer.domain.browse.seriesServerId
import com.chapterplayer.domain.browse.applyQuery
import com.chapterplayer.domain.browse.isDimmed
import com.chapterplayer.domain.browse.isFiltering
import com.chapterplayer.data.merge.MergedLibrary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * @param title the group's name; null when the group no longer exists.
 * @param exists whether the group has any book at all, before the filters (a deleted or emptied group does not).
 * @param items the group's books that pass the current filters.
 */
data class GroupDetailUiState(
    val title: String? = null,
    val exists: Boolean = false,
    val items: List<BrowseItem> = emptyList(),
    val layout: LibraryLayout = LibraryLayout.LARGE_GRID,
    val isFiltering: Boolean = false,
    val isLoading: Boolean = true,
    val online: Boolean = true,
    val downloadedOnly: Boolean = false,
    val nothingDownloaded: Boolean = false,
    /** The stored favourites (by book id), for the heart on the tiles. */
    val favouriteIds: Set<String> = emptySet(),
    /** A series page with missing books to show (the setting is on and a saved list names some); null otherwise. */
    val seriesPage: SeriesPage? = null,
) {
    /** The group has books but the filters hide them all. */
    val emptyBecauseOfFilter: Boolean get() = exists && items.isEmpty() && isFiltering

    fun dimmed(item: BrowseItem): Boolean = isDimmed(item.downloadState, online, downloadedOnly)
}

/** The series page's content: the books in order and the Audible store the links open. */
data class SeriesPage(val view: SeriesView, val store: AudibleStore)

/** The books of one author, narrator, series or collection, under the same filters as the Library screen. */
class GroupDetailViewModel(
    private val kind: LibraryView,
    private val key: String,
    books: BookRepository,
    downloads: DownloadStates,
    private val queryStore: BrowseQueryStore,
    connectivity: ConnectivityMonitor,
    private val settings: AppSettings,
    dispatcher: CoroutineDispatcher,
    merging: SourceMerging = SourceMerging.None,
    favourites: FavouritesRepository = NoFavourites,
    /** The app's one merged library (one merge shared by every reader); without Koin (tests) a private one. */
    private val library: MergedLibrary = MergedLibrary(books, downloads, merging),
    private val catalog: SeriesCatalogRepository = NoSeriesCatalog,
    private val lookup: SeriesCatalogLookup? = null,
) : ViewModel() {

    /** The Downloaded chip is on and none of the group's books is on the phone (the Library list shows the same text). */
    private fun nothingDownloaded(query: BrowseQuery, shown: BookGroup?) =
        shown?.items.orEmpty().isEmpty() && query.download == DownloadFilter.DOWNLOADED && query.progress == ProgressFilter.ALL &&
            query.serverIds.isEmpty() && !query.favouritesOnly

    private class Found(
        val title: String?, val exists: Boolean, val items: List<BrowseItem>, val filtering: Boolean, val nothingDownloaded: Boolean,
        val favouriteIds: Set<String>,
    )

    private class Whole(val all: List<BrowseItem>, val collections: List<BookCollection>, val group: BookGroup?)

    // The title and existence come from the unfiltered groups, so a filter never makes the group "vanish".
    // They do not depend on the filters, so they are built when the books change, not on every filter change.
    private val whole = combine(library.items, books.observeCollections()) { all, collections ->
        Whole(all, collections, groupsFor(kind, applyQuery(all, BrowseQuery()), collections).firstOrNull { it.key == key })
    }

    private val found = combine(whole, queryStore.settledQuery, favourites.favouriteIds) { whole, query, favouriteIds ->
        // Without a filter the shown group is the unfiltered one, so the groups are built only once.
        val shown = if (query == BrowseQuery()) whole.group
        else groupsFor(kind, applyQuery(whole.all, query, favouriteIds), whole.collections).firstOrNull { it.key == key }
        Found(whole.group?.title, whole.group != null, shown?.items.orEmpty(), isFiltering(query), nothingDownloaded(query, shown), favouriteIds)
    }.flowOn(dispatcher)

    // The saved list of a series' known books, with the person's own books (never asks the network: see [lookup]).
    private val seriesPageFlow: Flow<SeriesPage?> = if (kind != LibraryView.SERIES) flowOf(null) else
        combine(whole, settings.missingBooksLookup, catalog.lists, settings.audibleStore) { whole, on, lists, store ->
            val group = whole.group
            val first = group?.items?.firstOrNull()
            if (!on || group == null || first == null) null
            else seriesView(group, lists[seriesCatalogKey(first.seriesServerId, group.key)]?.books.orEmpty())
                .takeIf { view -> view.slots.any { it.isMissing } }
                ?.let { SeriesPage(it, store) }
        }.flowOn(dispatcher)

    init {
        // Once per visit: refresh a stale saved list in the background (the lookup itself checks the setting and the age).
        if (kind == LibraryView.SERIES && lookup != null) viewModelScope.launch {
            val group = whole.map { it.group }.filterNotNull().first()
            group.items.firstOrNull()?.let { lookup.refreshIfStale(it.seriesServerId, key, group.title, it.book.author) }
        }
    }

    val uiState: StateFlow<GroupDetailUiState> = combine(
        found, settings.libraryLayout, connectivity.isOnline, settings.downloadedOnly, seriesPageFlow
    ) { found, layout, online, downloadedOnly, seriesPage ->
        GroupDetailUiState(
            title = found.title,
            exists = found.exists,
            items = found.items,
            layout = layout,
            isFiltering = found.filtering,
            nothingDownloaded = found.nothingDownloaded,
            isLoading = false,
            online = online,
            downloadedOnly = downloadedOnly,
            favouriteIds = found.favouriteIds,
            seriesPage = seriesPage,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GroupDetailUiState())

    fun onLayoutSelected(layout: LibraryLayout) {
        viewModelScope.launch { settings.setLibraryLayout(layout) }
    }

    fun onClearFilters() = queryStore.update { BrowseQuery() }
}
