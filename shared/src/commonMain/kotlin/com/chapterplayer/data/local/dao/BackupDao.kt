package com.chapterplayer.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.chapterplayer.data.local.entity.BookMergeEntity
import com.chapterplayer.data.local.entity.BookmarkEntity
import com.chapterplayer.data.local.entity.FavouriteEntity
import com.chapterplayer.data.local.entity.HistoryEntity
import com.chapterplayer.data.local.entity.ImportedListeningDayEntity
import com.chapterplayer.data.local.entity.ImportedListeningItemEntity
import com.chapterplayer.data.local.entity.ListeningImportEntity
import com.chapterplayer.data.local.entity.ListeningLogEntity
import com.chapterplayer.data.local.entity.PendingProgressEntity
import com.chapterplayer.data.local.entity.ProgressEntity
import com.chapterplayer.data.local.entity.UpNextEntity
import kotlinx.serialization.Serializable

/** Every table that holds what the person made; the library itself is a cache and syncs again. */
@Serializable
data class BackupRows(
    val progress: List<ProgressEntity> = emptyList(),
    val pending: List<PendingProgressEntity> = emptyList(),
    val history: List<HistoryEntity> = emptyList(),
    val listening: List<ListeningLogEntity> = emptyList(),
    val importedDays: List<ImportedListeningDayEntity> = emptyList(),
    val importedItems: List<ImportedListeningItemEntity> = emptyList(),
    val imports: List<ListeningImportEntity> = emptyList(),
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val favourites: List<FavouriteEntity> = emptyList(),
    val upNext: List<UpNextEntity> = emptyList(),
    val merges: List<BookMergeEntity> = emptyList(),
)

/** The full backup's reads and writes, apart from the DAOs the app works with. */
@Dao
interface BackupDao {
    @Query("SELECT * FROM progress ORDER BY bookId")
    suspend fun progress(): List<ProgressEntity>
    @Query("SELECT * FROM pending_progress ORDER BY bookId")
    suspend fun pending(): List<PendingProgressEntity>
    @Query("SELECT * FROM position_history ORDER BY recordedAt, id")
    suspend fun history(): List<HistoryEntity>
    @Query("SELECT * FROM listening_log ORDER BY day, bookId")
    suspend fun listening(): List<ListeningLogEntity>
    @Query("SELECT * FROM imported_listening_days ORDER BY serverId, day")
    suspend fun importedDays(): List<ImportedListeningDayEntity>
    @Query("SELECT * FROM imported_listening_items ORDER BY serverId, bookId")
    suspend fun importedItems(): List<ImportedListeningItemEntity>
    @Query("SELECT * FROM listening_imports ORDER BY serverId")
    suspend fun imports(): List<ListeningImportEntity>
    @Query("SELECT * FROM bookmarks ORDER BY bookId, timeSec")
    suspend fun bookmarks(): List<BookmarkEntity>
    @Query("SELECT * FROM favourites ORDER BY bookId")
    suspend fun favourites(): List<FavouriteEntity>
    @Query("SELECT * FROM up_next ORDER BY position, addedAt")
    suspend fun upNext(): List<UpNextEntity>
    @Query("SELECT * FROM book_merges ORDER BY bookIdA, bookIdB")
    suspend fun merges(): List<BookMergeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putProgress(rows: List<ProgressEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPending(rows: List<PendingProgressEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putHistory(rows: List<HistoryEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putListening(rows: List<ListeningLogEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putImportedDays(rows: List<ImportedListeningDayEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putImportedItems(rows: List<ImportedListeningItemEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putImports(rows: List<ListeningImportEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putBookmarks(rows: List<BookmarkEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putFavourites(rows: List<FavouriteEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putUpNext(rows: List<UpNextEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMerges(rows: List<BookMergeEntity>)

    @Transaction
    suspend fun read() = BackupRows(
        progress(), pending(), history(), listening(), importedDays(), importedItems(), imports(), bookmarks(),
        favourites(), upNext(), merges(),
    )

    /** All or nothing. */
    @Transaction
    suspend fun write(rows: BackupRows) {
        putProgress(rows.progress)
        putPending(rows.pending)
        putHistory(rows.history)
        putListening(rows.listening)
        putImportedDays(rows.importedDays)
        putImportedItems(rows.importedItems)
        putImports(rows.imports)
        putBookmarks(rows.bookmarks)
        putFavourites(rows.favourites)
        putUpNext(rows.upNext)
        putMerges(rows.merges)
    }
}
