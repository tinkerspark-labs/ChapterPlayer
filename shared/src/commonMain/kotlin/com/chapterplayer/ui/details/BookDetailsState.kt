package com.chapterplayer.ui.details

import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.downloads.DownloadRow
import com.chapterplayer.data.model.BookDetails
import com.chapterplayer.data.model.DownloadState
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.data.playback.PLAYBACK_NOT_ON_IOS_TEXT
import com.chapterplayer.data.PlatformFeatures
import com.chapterplayer.data.playback.PlaybackState
import com.chapterplayer.domain.browse.BrowseItem
import com.chapterplayer.domain.browse.MergeContext
import com.chapterplayer.domain.browse.sourceOptions
import com.chapterplayer.domain.browse.sourcesDescription
import com.chapterplayer.domain.browse.BookLinks
import com.chapterplayer.domain.browse.SeriesEntry
import com.chapterplayer.domain.browse.aboutInfo
import com.chapterplayer.domain.browse.chapterRows
import com.chapterplayer.domain.browse.formatLength
import com.chapterplayer.domain.browse.formatTimeLeft
import com.chapterplayer.domain.browse.isPlayable
import com.chapterplayer.domain.playback.markActionFor
import com.chapterplayer.domain.browse.favouriteRowIds
import com.chapterplayer.domain.browse.isFavourite
import com.chapterplayer.domain.playback.startPositionFor
import kotlinx.coroutines.flow.first
import com.chapterplayer.domain.browse.member
import com.chapterplayer.domain.browse.shortLabel
import kotlinx.coroutines.flow.map

/** The server's details of the page's book, while and after they are fetched. */
internal class LiveDetails(val details: BookDetails? = null, val loading: Boolean = false, val error: String? = null)

internal class BookWhole(
    val book: AudioBook?,
    val series: List<SeriesEntry>,
    val links: BookLinks,
    val downloadState: DownloadState = DownloadState.NOT_DOWNLOADED,
    /** The list entry this book belongs to (several copies when other servers have it too), and the whole list. */
    val entry: BrowseItem? = null,
    val all: List<BrowseItem> = emptyList()
)

/**
 * The merging inputs, the server names, the open source sheet, the "Merge with" sheet (null: closed), a notice, and
 * the download sizes the other copies' servers gave (by book id).
 */
internal class BookExtras(
    val context: MergeContext?,
    val serverNames: Map<String, String>,
    val sheet: SourceAction?,
    val mergeSheet: MergeSheetUi?,
    val notice: String?,
    val copySizes: Map<String, Long>,
)

/**
 * The play control's own state: a start under way, the last start failure, and a player error the
 * person has dismissed (so the same text does not come back until playback is tried again).
 */
internal class BookLocal(val starting: Boolean = false, val error: String? = null, val dismissedPlayerError: String? = null)

internal class BookEnv(
    val player: PlaybackState,
    val local: BookLocal,
    val online: Boolean,
    val downloadedOnly: Boolean,
    /** Every copy of this book that has a download row (this page's copy first); empty when none has. */
    val rows: List<Pair<String, DownloadRow>>,
    /** The copy whose "Remove download" waits for the confirmation. */
    val confirmingRemoveId: String?
) {
    val downloadBookId: String? get() = rows.firstOrNull()?.first
    val download: DownloadRow? get() = rows.firstOrNull()?.second
}

/** The stored favourites and the Up next rows (by book id). */
internal class BookMarks(val favouriteIds: Set<String>, val queue: List<String>)

/** The page's state from everything it is built of. A pure function: [BookControls] only collects the inputs. */
internal fun bookDetailsState(
    bookId: String,
    features: PlatformFeatures,
    canEditMerges: Boolean,
    whole: BookWhole,
    extras: BookExtras,
    marks: BookMarks,
    progress: ReadingProgress?,
    live: LiveDetails,
    tab: DetailsTab,
    env: BookEnv,
): BookDetailsUiState {
    val favouriteIds = marks.favouriteIds
    val book = whole.book
    return if (book == null) {
        BookDetailsUiState(phase = DetailsPhase.NOT_FOUND, selectedTab = tab)
    } else {
        val chapters = live.details?.chapters ?: book.chapters
        // A copy whose length is not known yet (a Plex album before it was opened) shows another copy's.
        val knownLength = book.durationMs.takeIf { it > 0L }
            ?: whole.entry?.allSources?.firstOrNull { it.book.durationMs > 0L }?.book?.durationMs ?: book.durationMs
        val timeLeft = when {
            progress == null -> null
            progress.isFinished || progress.positionMs >= knownLength -> "Finished"
            progress.positionMs > 0 -> formatTimeLeft(knownLength, progress.positionMs)
            else -> null
        }
        val entry = whole.entry
        val context = extras.context
        val merged = entry != null && entry.isMerged && context != null
        val thisLoaded = env.player.bookId == bookId
        // Another copy of this book in the player counts as this book playing (Pause, Open player), but its
        // position belongs to that copy: the chapters keep the saved position and chapter taps are off.
        val otherCopy = env.player.bookId?.takeIf { merged && !thisLoaded }?.let { id -> entry!!.member(id) }
        val loaded = thisLoaded || otherCopy != null
        val playback = when {
            env.local.starting -> DetailsPlayback.STARTING
            // Buffering before the first sound still counts as playing: Pause is offered at once.
            loaded && (env.player.isPlaying || (env.player.isBuffering && env.player.playWhenReady)) -> DetailsPlayback.PLAYING
            loaded -> DetailsPlayback.PAUSED
            else -> DetailsPlayback.NOT_PLAYING
        }
        val canPlay = features.playback && book.serverId.isNotBlank() && (
            isPlayable(whole.downloadState, env.online, env.downloadedOnly) ||
                (merged && entry.sources.any { isPlayable(it.downloadState, env.online, env.downloadedOnly) })
            )
        val options = if (merged) sourceOptions(entry, context.onlineServerIds, context.deviceOnline) else emptyList()
        val mainDownloadId = env.downloadBookId ?: bookId
        val rowIds = env.rows.mapTo(HashSet()) { it.first }
        fun copyLabel(id: String): String? = entry?.member(id)?.let { copy ->
            val name = extras.serverNames[copy.book.serverId]
            copy.book.source.shortLabel() + (if (name.isNullOrBlank()) "" else " · $name")
        }
        val rows = options.map { sourceRow(it, extras.serverNames, lastPlayedId = entry?.progress?.bookId) }
        // While this book is loaded in the player the highlight follows the live position.
        val shown = if (thisLoaded) ReadingProgress(bookId, env.player.positionMs, book.durationMs, 0L) else progress
        // No local progress: let the server say where; a book finished here starts over.
        val savedStart = startPositionFor(progress, book.durationMs)
        BookDetailsUiState(
            phase = DetailsPhase.LOADED,
            book = book,
            chapters = chapterRows(chapters, shown),
            about = aboutInfo(book, live.details),
            series = whole.series,
            links = whole.links,
            timeLeft = timeLeft,
            lengthText = formatLength(knownLength),
            loadingDetails = live.loading,
            detailsLoaded = live.details != null,
            error = live.error,
            selectedTab = tab,
            playback = playback,
            canPlay = canPlay,
            cannotPlayReason = when {
                canPlay -> null
                !features.playback -> PLAYBACK_NOT_ON_IOS_TEXT
                else -> NEEDS_CONNECTION_TEXT
            },
            playError = env.local.error
                ?: env.player.error?.takeIf { loaded && it != env.local.dismissedPlayerError },
            currentPositionMs = if (thisLoaded) env.player.positionMs else progress?.positionMs ?: 0L,
            resumePositionMs = savedStart,
            finished = progress?.isFinished == true,
            // No copy on a server the app can download from (none now; a Jellyfin book until J3) and no download: no control at
            // all, rather than a Download that could only fail.
            download = if (env.download == null && entry != null && downloadableMembers(entry).isEmpty()) DetailsDownload() else detailsDownload(
                env.download, env.online,
                // A shown download of another copy has its own size; this page's server only knows this copy's.
                knownSizeBytes = env.download?.totalBytes?.takeIf { it > 0L }
                    ?: live.details?.downloadSizeBytes?.takeIf { mainDownloadId == bookId },
                confirmingRemove = env.confirmingRemoveId == mainDownloadId,
                available = features.downloads,
            ).let { d ->
                // A copy has a download: another copy is fetched only when the person asks for it, and only one
                // with no download yet whose server answers can be.
                val another = merged && features.downloads && env.online && env.rows.isNotEmpty() &&
                    downloadableMembers(entry).any {
                        it.book.id !in rowIds && it.downloadState == DownloadState.NOT_DOWNLOADED &&
                            it.book.serverId in context.onlineServerIds
                    }
                if (another) d.copy(canDownloadAnotherCopy = true) else d
            },
            downloadBookId = mainDownloadId,
            downloadCopyLabel = if (merged && env.rows.isNotEmpty()) copyLabel(mainDownloadId) else null,
            otherCopyDownloads = if (!merged) emptyList() else env.rows.drop(1).map { (id, row) ->
                CopyDownloadUi(
                    bookId = id,
                    label = copyLabel(id).orEmpty(),
                    download = detailsDownload(
                        row, env.online, knownSizeBytes = row.totalBytes.takeIf { it > 0L },
                        confirmingRemove = env.confirmingRemoveId == id, available = features.downloads,
                    ),
                )
            },
            sources = rows,
            sourcesDescription = if (merged) sourcesDescription(entry) else null,
            sourceSheet = extras.sheet?.takeIf { merged }?.let { action ->
                val sizes = extras.copySizes + listOfNotNull(live.details?.downloadSizeBytes?.let { bookId to it })
                val statuses = env.rows.associate { it.first to it.second.status }
                SourceSheetUi(action, if (action == SourceAction.PLAY) rows else downloadRows(entry!!, rows, context!!, sizes, statuses))
            },
            canSplit = merged && canEditMerges,
            canMerge = context != null && entry != null && canEditMerges,
            mergeSheet = extras.mergeSheet,
            playingFrom = otherCopy?.let { copy ->
                val name = extras.serverNames[copy.book.serverId]
                "Playing from ${copy.book.source.shortLabel()}" + (if (name.isNullOrBlank()) "" else " · $name")
            },
            notice = extras.notice,
            entry = if (merged) entry else null,
            mergeContext = context,
            favourite = entry?.let { isFavourite(it, favouriteIds) } ?: (bookId in favouriteIds),
            favouriteCopyIds = entry?.let(::favouriteRowIds) ?: listOf(bookId),
            // The entry's progress is the copy played last, as the tiles show it.
            mark = markActionFor(entry?.progress ?: progress),
            inUpNext = (entry?.let(::favouriteRowIds) ?: listOf(bookId)).let { copies -> marks.queue.any { it in copies } },
            inPlayer = loaded,
        )
    }
}
