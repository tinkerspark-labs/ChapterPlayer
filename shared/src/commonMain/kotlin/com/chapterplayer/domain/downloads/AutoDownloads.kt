package com.chapterplayer.domain.downloads

import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.browse.SourceChoice
import com.chapterplayer.domain.browse.canDownload
import com.chapterplayer.domain.browse.groupBySeries
import com.chapterplayer.domain.browse.names

/*
 * Automatic downloads (Settings, Downloads): the next book is fetched while the loaded one nears its end, and a finished
 * book's download goes by itself. Both are off until chosen. The rules here are pure; `data/downloads/AutoDownloads`
 * watches the player and the library and does the work.
 */

/** How many of the next books are downloaded while the loaded one nears its end (Settings, Downloads). */
enum class AutoDownloadNext(val count: Int) {
    OFF(0),
    NEXT_1(1),
    NEXT_2(2);

    companion object {
        /** The choice saved under [name]; [OFF] when there is none or it is not one of these. */
        fun fromName(name: String?): AutoDownloadNext = entries.firstOrNull { it.name == name } ?: OFF
    }
}

/**
 * When the download of a finished book goes by itself (Settings, Downloads): never, as soon as it is finished, or a week
 * after it was last played. The book in the player, the one Up next starts next and the favourites always stay.
 */
enum class AutoRemoveFinished(val afterMs: Long?) {
    OFF(null),
    RIGHT_AWAY(0L),
    AFTER_7_DAYS(7L * 24 * 60 * 60 * 1000);

    companion object {
        fun fromName(name: String?): AutoRemoveFinished = entries.firstOrNull { it.name == name } ?: OFF
    }
}

/** The loaded book counts as nearly done at this share of its length, or when it ended. */
const val PREFETCH_FRACTION = 0.9

/** Whether a book at [positionMs] of [durationMs] is close enough to its end to fetch the next one ([ended]: it played to the end). */
fun nearEnd(positionMs: Long, durationMs: Long, ended: Boolean): Boolean =
    ended || (durationMs > 0L && positionMs >= (durationMs * PREFETCH_FRACTION).toLong())

/**
 * The next entries to download after the book [currentBookId] (any copy of it): [count] of them. A queue in Up next decides
 * first (its entries in order, the current book left out); with none the books after it in its series, in the series
 * order the series list shows, skipping the ones already finished. Empty when the book is in no list.
 */
fun nextToDownload(items: List<BrowseItem>, currentBookId: String, upNextQueue: List<String>, count: Int): List<BrowseItem> {
    if (count <= 0) return emptyList()
    val current = items.firstOrNull { entry -> entry.allSources.any { it.book.id == currentBookId } } ?: return emptyList()
    fun sameEntry(a: BrowseItem, b: BrowseItem) = a.allSources.any { x -> b.allSources.any { it.book.id == x.book.id } }
    val queued = ArrayList<BrowseItem>()
    upNextQueue
        .mapNotNull { id -> items.firstOrNull { e -> e.allSources.any { it.book.id == id } } }
        .filter { entry -> !sameEntry(entry, current) }
        .forEach { entry -> if (queued.none { sameEntry(it, entry) }) queued += entry }
    if (queued.isNotEmpty()) return queued.take(count)
    val series = groupBySeries(items).firstOrNull { group -> group.items.any { sameEntry(it, current) } } ?: return emptyList()
    val after = series.items.dropWhile { !sameEntry(it, current) }.drop(1)
    return after.filter { it.progress?.isFinished != true }.take(count)
}

/**
 * The copy of [entry] to download, or null when none should be: a copy already on the phone or on its way means the book is
 * covered. The "Download from" [choice] names the copy when it can (its server answers); otherwise (Ask, or the named copy
 * cannot be reached) the first copy, in the list's order, whose server answers and which can be downloaded.
 */
fun autoDownloadCopy(entry: BrowseItem, choice: SourceChoice, onlineServerIds: Set<String>): BrowseItem? {
    val copies = entry.allSources
    if (copies.any { it.downloadState != DownloadState.NOT_DOWNLOADED }) return null
    val usable = copies.filter { it.book.source.canDownload() && it.book.serverId in onlineServerIds }
    return usable.firstOrNull { choice.names(it) } ?: usable.firstOrNull()
}
