package com.chapterplayer.data.repository

import com.chapterplayer.data.local.dao.HistoryDao
import com.chapterplayer.data.local.entity.HistoryEntity
import com.chapterplayer.domain.playback.HistoryEntry
import com.chapterplayer.domain.playback.addToHistory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The listening history of each book (what the history sheet lists). Split out of [BookRepositoryImpl] (review R13). */
internal class HistoryStore(
    private val historyDao: HistoryDao,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit,
) {
    fun observeHistory(bookId: String): Flow<List<HistoryEntry>> =
        historyDao.observeForBook(bookId).map { rows -> rows.map { it.toDomain() } }

    suspend fun recordHistory(entry: HistoryEntry) {
        inTransaction {
            val existing = historyDao.getForBook(entry.bookId)
            val kept = addToHistory(existing.map { it.toDomain() }, entry).drop(1)
            // The kept entries are the old ones in the same order, so walk both lists together to find the dropped rows.
            var next = 0
            val dropped = mutableListOf<Long>()
            for (row in existing) {
                if (next < kept.size && row.toDomain() == kept[next]) next++ else dropped += row.id
            }
            if (dropped.isNotEmpty()) historyDao.deleteByIds(dropped)
            historyDao.insert(HistoryEntity.fromDomain(entry))
        }
    }
}
