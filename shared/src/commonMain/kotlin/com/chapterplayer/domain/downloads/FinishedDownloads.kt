package com.chapterplayer.domain.downloads

import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.playback.planUpNext
import com.chapterplayer.domain.settings.timeAgo

/*
 * "Remove finished downloads" (the Downloads tab and Settings, Downloads and offline): the downloads of books the
 * person has finished, to free their space in one go. A book counts by its list entry's progress, so a book several
 * servers have is finished when the copy played last is (a mirrored row included), and then every copy of it that is
 * on the phone goes. Two books always stay: the one in the player and the book Up next will start when it ends, found
 * with the advancer's own rule (`planUpNext`: the first queued entry other than the loaded book that can play now).
 * The card opens a review list (`FinishedDownloadsScreen`): every such book ticked, so the person can untick some and remove the rest.
 * The automatic removal (Settings, Downloads) also keeps the favourites, and with a minimum age only books last played that long ago.
 * With [playedAfterDownload] it only takes a copy whose download finished (see [downloadedAt]) before the book was last played, so a
 * finished book that was downloaded again on purpose stays until it is played.
 */

/** The downloads that would go ([bookIds], one per downloaded copy) and the space they hold. */
data class FinishedDownloads(val bookIds: List<String>, val bytes: Long) {
    val count: Int get() = bookIds.size
}

/** One book whose downloads would go: the list entry's id ([key]), its [title] and [author], its downloaded copies and their space. */
data class FinishedDownloadEntry(
    val key: String,
    val title: String,
    val author: String,
    val bookIds: List<String>,
    val bytes: Long,
    val lastPlayedAt: Long,
)

/**
 * The finished downloads to remove, one entry per book in the list's order. [items] is the merged list; [doneBytes] the bytes of
 * each copy whose download is complete (by book id); [loadedBookId] the copy in the player; [upNextQueue] the stored Up next rows,
 * in order; [canPlay] whether a copy can play now (the advancer's `upNextCanPlay` with the current network and settings).
 */
fun finishedDownloadEntries(
    items: List<BrowseItem>,
    doneBytes: Map<String, Long>,
    loadedBookId: String?,
    upNextQueue: List<String>,
    canPlay: (BrowseItem) -> Boolean = { true },
    favouriteIds: Set<String> = emptySet(),
    nowMs: Long = 0L,
    minAgeMs: Long = 0L,
    downloadedAt: Map<String, Long> = emptyMap(),
    playedAfterDownload: Boolean = false,
): List<FinishedDownloadEntry> {
    if (doneBytes.isEmpty()) return emptyList()
    val keep = HashSet<String>()
    if (upNextQueue.isNotEmpty()) {
        // The loaded book counts as the one ending, so its own row does not stand for "next".
        val next = planUpNext(upNextQueue, items, loadedBookId, canPlay).start
        val nextEntry = next?.let { pick -> items.firstOrNull { e -> e.allSources.any { it.book.id == pick.copy.book.id } } }
        nextEntry?.allSources?.forEach { keep += it.book.id }
    }
    val seen = HashSet<String>()
    val entries = ArrayList<FinishedDownloadEntry>()
    for (entry in items) {
        if (entry.progress?.isFinished != true) continue
        val copies = entry.allSources
        if (loadedBookId != null && copies.any { it.book.id == loadedBookId }) continue
        if (copies.any { it.book.id in keep }) continue
        if (copies.any { it.book.id in favouriteIds }) continue
        if (minAgeMs > 0L) {
            val last = entry.progress?.lastPlayedAt ?: 0L
            if (last <= 0L || nowMs - last < minAgeMs) continue
        }
        val lastPlayedAt = entry.progress?.lastPlayedAt ?: 0L
        val ids = ArrayList<String>()
        var bytes = 0L
        for (copy in copies) {
            val size = doneBytes[copy.book.id] ?: continue
            if (playedAfterDownload && (downloadedAt[copy.book.id] ?: Long.MAX_VALUE) > lastPlayedAt) continue
            if (!seen.add(copy.book.id)) continue
            ids += copy.book.id
            bytes += size.coerceAtLeast(0L)
        }
        if (ids.isNotEmpty()) {
            entries += FinishedDownloadEntry(entry.book.id, entry.book.title, entry.book.author, ids, bytes, lastPlayedAt)
        }
    }
    return entries
}

/** The finished downloads to remove, as one list of downloaded copies and their space (see [finishedDownloadEntries]). */
fun finishedDownloadsToRemove(
    items: List<BrowseItem>,
    doneBytes: Map<String, Long>,
    loadedBookId: String?,
    upNextQueue: List<String>,
    canPlay: (BrowseItem) -> Boolean = { true },
    favouriteIds: Set<String> = emptySet(),
    nowMs: Long = 0L,
    minAgeMs: Long = 0L,
    downloadedAt: Map<String, Long> = emptyMap(),
    playedAfterDownload: Boolean = false,
): FinishedDownloads {
    val entries = finishedDownloadEntries(
        items, doneBytes, loadedBookId, upNextQueue, canPlay, favouriteIds, nowMs, minAgeMs, downloadedAt, playedAfterDownload,
    )
    return FinishedDownloads(entries.flatMap { it.bookIds }, entries.sumOf { it.bytes })
}

/** The review list's order: the book last played longest ago first (never played counts as longest ago), then by title. */
fun reviewOrder(entries: List<FinishedDownloadEntry>): List<FinishedDownloadEntry> =
    entries.sortedWith(compareBy<FinishedDownloadEntry> { it.lastPlayedAt }.thenBy { it.title.lowercase() })

private fun downloadsCount(n: Int) = if (n == 1) "1 download" else "$n downloads"

/** The second line of the row; null hides the row (nothing qualifies). */
fun removeFinishedSummary(pick: FinishedDownloads): String? = when (pick.count) {
    0 -> null
    1 -> "1 download of a finished book · ${formatBytes(pick.bytes)}"
    else -> "${pick.count} downloads of finished books · ${formatBytes(pick.bytes)}"
}

/** The button of the review list: "Remove 3 books · 1.2 GB"; just "Remove" while nothing is ticked. */
fun reviewRemoveLabel(books: Int, bytes: Long): String =
    if (books == 0) "Remove" else "Remove ${if (books == 1) "1 book" else "$books books"} · ${formatBytes(bytes)}"

/** "5 of 7 selected". */
fun reviewSelectedText(selected: Int, total: Int): String = "$selected of $total selected"

/** A row's second line: "Author · last played 12 days ago"; either part left out when unknown. */
fun finishedDownloadDetails(author: String, lastPlayedAt: Long, nowMs: Long): String {
    val played = if (lastPlayedAt > 0L) "last played ${timeAgo(nowMs - lastPlayedAt)}" else null
    return listOfNotNull(author.takeIf { it.isNotBlank() }, played).joinToString(" · ")
}

/** The one snackbar after the removal. */
fun removeFinishedResult(removed: Int, failed: Int, freedBytes: Long): String {
    if (removed == 0 && failed > 0) return "No download could be removed. Try again."
    val done = "Removed ${downloadsCount(removed)} and freed ${formatBytes(freedBytes)}"
    return if (failed > 0) "$done. $failed could not be removed" else done
}

const val REMOVE_FINISHED_TITLE = "Remove finished downloads"
