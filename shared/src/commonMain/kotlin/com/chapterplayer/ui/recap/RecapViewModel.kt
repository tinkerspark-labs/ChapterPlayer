package com.chapterplayer.ui.recap

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chapterplayer.data.DownloadStates
import com.chapterplayer.data.downloads.DownloadOverview
import com.chapterplayer.data.merge.MergedLibrary
import com.chapterplayer.data.merge.SourceMerging
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.stats.ListeningClock
import com.chapterplayer.data.stats.ListeningLog
import com.chapterplayer.domain.stats.DayZone
import com.chapterplayer.domain.stats.RecapCard
import com.chapterplayer.domain.stats.StatsInput
import com.chapterplayer.domain.stats.buildRecap
import com.chapterplayer.domain.stats.epochDayOf
import com.chapterplayer.domain.stats.recapCards
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** [cards] is empty for a year without a recap; [loading] holds until the first figures are worked out. */
data class RecapUiState(
    val year: Int,
    val cards: List<RecapCard> = emptyList(),
    val hideTitles: Boolean = false,
    val loading: Boolean = true,
    /** Cover URL by book id; empty while titles are hidden (the cards then draw spines). */
    val covers: Map<String, String?> = emptyMap(),
)

/** The recap of one [year]: the same inputs as the statistics page, worked out into cards. */
class RecapViewModel(
    private val year: Int,
    books: BookRepository,
    downloads: DownloadStates,
    overview: DownloadOverview,
    log: ListeningLog,
    servers: ServerRepository,
    private val zone: DayZone,
    private val clock: ListeningClock,
    dispatcher: CoroutineDispatcher,
    merging: SourceMerging = SourceMerging.None,
    private val library: MergedLibrary = MergedLibrary(books, downloads, merging),
) : ViewModel() {

    private val hideTitles = MutableStateFlow(false)

    private val serverIds = servers.observeAll().map { list -> list.mapTo(HashSet()) { it.id } }

    // shortcut: this input combine is repeated from StatsViewModel; extract a shared source when a third screen needs it.
    private val imported = combine(log.observeImportedDays(), log.observeImportedItems(), serverIds) { days, items, ids ->
        days.filter { it.serverId in ids } to items.filter { it.serverId in ids }
    }

    private val input = combine(library.items, log.observeLog(), imported, overview.storageUsedBytes()) { items, entries, (days, importedItems), bytes ->
        StatsInput(entries, days, importedItems, items, bytes, epochDayOf(clock.nowMs(), zone), zone)
    }

    private val report = input.map { buildRecap(it, year) to it.items.associate { item -> item.book.id to item.book.coverUrl } }.flowOn(dispatcher)

    val uiState: StateFlow<RecapUiState> = combine(report, hideTitles) { (report, covers), hide ->
        RecapUiState(year, report?.let { recapCards(it, hide) }.orEmpty(), hide, loading = false, covers = if (hide) emptyMap() else covers)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecapUiState(year))

    fun onHideTitles(value: Boolean) {
        hideTitles.value = value
    }
}
