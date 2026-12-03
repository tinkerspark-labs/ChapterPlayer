package com.chapterplayer.data

import com.chapterplayer.data.local.dao.DownloadDao
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.domain.downloads.DownloadStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Download states from the `downloads` table: DONE is on the phone, any other status is in progress. */
class RoomDownloadStates(private val dao: DownloadDao) : DownloadStates {
    override fun observe(): Flow<Map<String, DownloadState>> = dao.observeAll().map { rows ->
        rows.associate { row ->
            row.bookId to if (row.status == DownloadStatus.DONE.name) DownloadState.DOWNLOADED else DownloadState.DOWNLOADING
        }
    }

    // A finished download's row is last written when it completes, so its time is the download's.
    override fun observeDownloadedAt(): Flow<Map<String, Long>> = dao.observeAll().map { rows ->
        rows.filter { it.status == DownloadStatus.DONE.name }.associate { it.bookId to it.updatedAt }
    }.distinctUntilChanged()
}
