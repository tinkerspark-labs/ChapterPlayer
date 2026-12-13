package com.chapterplayer.data.playback

import android.content.Intent
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.chapterplayer.data.DownloadStates
import com.chapterplayer.data.connectivity.ConnectivityMonitor
import com.chapterplayer.data.diagnostics.NoPlaybackJournal
import com.chapterplayer.data.diagnostics.PlaybackJournal
import com.chapterplayer.data.merge.SourceMerging
import com.chapterplayer.data.upnext.NoUpNext
import com.chapterplayer.data.upnext.UpNextRepository
import com.chapterplayer.domain.playback.resolveUpNext
import com.chapterplayer.data.model.AudioBook
import com.chapterplayer.data.repository.BookRepository
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.domain.covers.coverAuthority
import com.chapterplayer.domain.diagnostics.journalPackage
import com.chapterplayer.domain.car.parseCarNodeId
import com.chapterplayer.domain.car.CarAccess
import com.chapterplayer.domain.car.CarConnectionTracker
import com.chapterplayer.domain.car.CarData
import com.chapterplayer.domain.car.CarFailure
import com.chapterplayer.domain.car.CarNowPlaying
import com.chapterplayer.domain.car.CarPlay
import com.chapterplayer.domain.car.CarRequest
import com.chapterplayer.domain.car.carAccess
import com.chapterplayer.domain.car.carChildrenFor
import com.chapterplayer.domain.car.carConnectResume
import com.chapterplayer.domain.car.carFailureMessage
import com.chapterplayer.domain.car.carItemFor
import com.chapterplayer.domain.car.carPage
import com.chapterplayer.domain.car.carRootItem
import com.chapterplayer.domain.car.carSearchResults
import com.chapterplayer.domain.car.parseCarRequest
import com.chapterplayer.domain.car.playerHoldsBook
import com.chapterplayer.domain.car.resolveCarRequest
import com.chapterplayer.domain.car.resumeLast
import com.chapterplayer.domain.playback.isOwnTrackRequest
import com.chapterplayer.domain.playback.locate
import com.chapterplayer.data.merge.MergedLibrary
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A car request that could not be played; the message is safe to show and to speak. */
class CarRequestException(message: String) : Exception(message)

/**
 * The playback service's answers to Android Auto, the Assistant and the system, and the gate for every
 * controller. Who may do what comes from [carAccess] (the framework-checked package name); the tree,
 * the request resolution and the resume rule are pure code in `domain/car`. Books are always started
 * through [starter], the same load path as the phone; the car's request is then answered with the
 * player's current items so they are not loaded a second time (see [expectAnswer]).
 *
 * Every callback runs on the main thread, like [scope].
 *
 * @param player the session's player, to read what it holds.
 * @param expectAnswer told the exact items an answer hands back, so the player does not set them again.
 */
@UnstableApi
class CarLibraryCallback(
    private val ownPackage: String,
    /** A debuggable build also trusts the Desktop Head Unit simulator (review R19); a release never does. */
    private val debuggable: Boolean = false,
    private val player: Player,
    private val expectAnswer: (List<MediaItem>) -> Unit,
    private val books: BookRepository,
    private val downloads: DownloadStates,
    private val connectivity: ConnectivityMonitor,
    private val settings: AppSettings,
    private val starter: PlaybackStarter,
    private val playback: PlaybackController,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val merging: SourceMerging = SourceMerging.None,
    /** Up next: the car's "Up next" folder lists it while it has a book. */
    private val upNext: UpNextRepository = NoUpNext,
    /** The app's one merged library (one merge shared by every reader); without Koin (tests) a private one. */
    private val library: MergedLibrary = MergedLibrary(books, downloads, merging),
    /** Records who connected to browse and what was answered (package names and node kinds only, never a title), for "Report a problem". */
    private val journal: PlaybackJournal = NoPlaybackJournal,
) : MediaLibrarySession.Callback {

    // Book rows point at the app's cover provider; the car reads covers there.
    private val coverAuthority = coverAuthority(ownPackage)

    private val carConnections = CarConnectionTracker<MediaSession.ControllerInfo>(debuggable)

    private fun access(controller: MediaSession.ControllerInfo): CarAccess =
        carAccess(controller.packageName, ownPackage, controller.isPackageNameVerified, debuggable)

    // -- Connecting --------------------------------------------------------------------------

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): ConnectionResult {
        val access = access(controller)
        // Media3 1.11's super.onConnect is a placeholder with NO commands (it only tells the library to use its own
        // defaults), so a result built from it left the car without the library-root command: the car connected, never got
        // a root, and Android dropped the connection. Start from the full default sets instead.
        if (access == CarAccess.FULL) return super.onConnect(session, controller)
        journal.add("controller connected: ${journalPackage(controller.packageName)} verified=${controller.isPackageNameVerified} access=$access")
        // Nobody but this app edits the playlist; only a car may ask for a book (which we then load).
        val playerCommands = ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
            .removeAll(Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_PLAYLIST_METADATA)
            .apply { if (!access.canStartBooks) remove(Player.COMMAND_SET_MEDIA_ITEM) }
            .build()
        val sessionCommands =
            if (access.canBrowse) ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS else ConnectionResult.DEFAULT_SESSION_COMMANDS
        return ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(sessionCommands)
            .setAvailablePlayerCommands(playerCommands)
            .build()
    }

    /**
     * Play pressed with nothing in the player (the service ended its session after 10 idle minutes but the car stayed
     * connected and still shows Play): the press would do nothing. Load the last book from its saved position instead and
     * skip the empty press.
     */
    override fun onPlayerCommandRequest(session: MediaSession, controller: MediaSession.ControllerInfo, playerCommand: Int): Int {
        // Who asked: the journal's "paused" line cannot tell the person from a watch or another app.
        if (playerCommand == Player.COMMAND_PLAY_PAUSE) {
            val notification = if (session.isMediaNotificationController(controller)) " (notification)" else ""
            journal.add("play/pause asked by ${journalPackage(controller.packageName)}$notification")
        }
        if (playerCommand != Player.COMMAND_PLAY_PAUSE || !access(controller).canStartBooks) {
            return super.onPlayerCommandRequest(session, controller, playerCommand)
        }
        val empty = player.mediaItemCount == 0 && playback.state.value.bookId == null
        if (!empty) return super.onPlayerCommandRequest(session, controller, playerCommand)
        journal.add("car pressed play with nothing loaded: resuming the last book")
        scope.launch { resumeEmptyPlayer() }
        return SessionResult.RESULT_INFO_SKIPPED
    }

    // Headset, watch and car buttons: the key and who sent it. Media3 then handles the press as usual (false).
    override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
        val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        if (key?.action == KeyEvent.ACTION_DOWN) {
            journal.add("media button ${KeyEvent.keyCodeToString(key.keyCode)} from ${journalPackage(controllerInfo.packageName)}")
        }
        return false
    }

    private suspend fun resumeEmptyPlayer() {
        try {
            val snap = snapshot()
            when (val r = resumeLast(snap.data.items, snap.online, nowPlaying(snap.data))) {
                is CarPlay.Start -> {
                    carStarts++
                    starter.start(r.book, ignoreDownloadedOnly = true).onFailure { journal.add("resume after idle failed: ${it::class.simpleName}") }
                }
                is CarPlay.Fail -> journal.add("resume after idle: nothing to start (${r.reason})")
                is CarPlay.SeekChapter -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            journal.add("resume after idle failed: ${e::class.simpleName}")
        }
    }

    override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
        if (carConnections.connected(controller, controller.packageName, controller.isPackageNameVerified)) {
            scope.launch { resumeOnConnect(controller) }
        }
    }

    override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
        carConnections.disconnected(controller)
    }

    // Counts books the car asked for; a resume on connect gives way to the listener's own request.
    private var carStarts = 0

    private suspend fun resumeOnConnect(controller: MediaSession.ControllerInfo) {
        try {
            val startsBefore = carStarts
            val enabled = settings.resumeOnCarConnect.first()
            val snap = snapshot()
            val busy = playback.state.value.bookId != null || player.isPlaying || player.mediaItemCount > 0
            val book = carConnectResume(
                enabled, controller.packageName, controller.isPackageNameVerified, busy, snap.data.items, snap.online, now(), debuggable,
            ) ?: return
            val busyNow = playback.state.value.bookId != null || player.isPlaying || player.mediaItemCount > 0
            if (carStarts != startsBefore || busyNow) return
            starter.start(book, ignoreDownloadedOnly = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best effort: the car shows the library; the listener can start a book by hand.
        }
    }

    // -- Browsing ----------------------------------------------------------------------------

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        if (!access(browser).canBrowse) {
            journal.add("browse root refused: ${journalPackage(browser.packageName)} verified=${browser.isPackageNameVerified} access=${access(browser)}")
            return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
        }
        journal.add("browse root served to ${journalPackage(browser.packageName)}")
        return Futures.immediateFuture(LibraryResult.ofItem(carMediaSpec(carRootItem()).toMediaItem(), params))
    }

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (!access(browser).canBrowse) {
            journal.add("browse children refused: ${journalPackage(browser.packageName)} verified=${browser.isPackageNameVerified} access=${access(browser)}")
            return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
        }
        return future {
            val started = now()
            val kind = parseCarNodeId(parentId)?.kind ?: "other"
            try {
                val snap = snapshot()
                val rows = carChildrenFor(parentId, snap.data, snap.online, nowPlaying(snap.data))?.let { carPage(it, page, pageSize) }
                journal.add("browse children node=$kind rows=${rows?.size ?: "none"} took=${now() - started}ms")
                if (rows == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE, params)
                else LibraryResult.ofItemList(rows.map { carMediaSpec(it, coverAuthority).toMediaItem() }, params)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The class of the failure and where, never its message (it could hold a title).
                journal.add("browse children node=$kind FAILED ${e::class.simpleName} after ${now() - started}ms")
                throw e
            }
        }
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        if (!access(browser).canBrowse) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
        return future {
            val snap = snapshot()
            val item = carItemFor(mediaId, snap.data, snap.online, nowPlaying(snap.data))
            if (item == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            else LibraryResult.ofItem(carMediaSpec(item, coverAuthority).toMediaItem(), null)
        }
    }

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        if (!access(browser).canBrowse) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
        return future {
            val snap = snapshot()
            session.notifySearchResultChanged(browser, query, carSearchResults(query, snap.data, snap.online).size, params)
            LibraryResult.ofVoid(params)
        }
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (!access(browser).canBrowse) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
        return future {
            val snap = snapshot()
            val rows = carPage(carSearchResults(query, snap.data, snap.online), page, pageSize)
            if (rows == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE, params)
            else LibraryResult.ofItemList(rows.map { carMediaSpec(it, coverAuthority).toMediaItem() }, params)
        }
    }

    // -- Playing -----------------------------------------------------------------------------

    // The service is exported: only this app may queue items, and only our own tracks.
    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> =
        if (access(controller).canSetOwnTracks && mediaItems.all { isOwnTrackRequest(controller.packageName, ownPackage, it.mediaId) }) {
            Futures.immediateFuture(mediaItems)
        } else {
            Futures.immediateFailedFuture(fail(mediaSession, controller, CarFailure.REFUSED))
        }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaItemsWithStartPosition> {
        val access = access(controller)
        journal.add("car set items: ${mediaItems.size} item(s) access=$access")
        // This app: the track rule in onAddMediaItems decides.
        if (access.canSetOwnTracks) return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        if (!access.canStartBooks || mediaItems.size != 1) {
            return Futures.immediateFailedFuture(fail(mediaSession, controller, CarFailure.REFUSED))
        }
        val item = mediaItems[0]
        val request = parseCarRequest(
            mediaId = item.mediaId,
            searchQuery = item.requestMetadata.searchQuery,
            hasUri = item.localConfiguration != null || item.requestMetadata.mediaUri != null,
        )
        return future { play(mediaSession, controller, request) }
    }

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaItemsWithStartPosition> = future {
        journal.add("playback resumption asked forPlayback=$isForPlayback")
        val snap = snapshot()
        when (val r = resumeLast(snap.data.items, snap.online, nowPlaying(snap.data))) {
            is CarPlay.Start ->
                if (isForPlayback) startAndAnswer(mediaSession, controller, r.book)
                // Only for the system's "resume" card: describe the book, load nothing.
                else MediaItemsWithStartPosition(listOf(preview(r.book)), 0, C.TIME_UNSET)
            is CarPlay.Fail -> throw CarRequestException(carFailureMessage(r.reason))
            is CarPlay.SeekChapter -> throw CarRequestException(carFailureMessage(CarFailure.NOTHING_TO_RESUME))
        }
    }

    private suspend fun play(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        request: CarRequest,
    ): MediaItemsWithStartPosition {
        val snap = snapshot()
        val plan = resolveCarRequest(request, snap.data.items, snap.online, nowPlaying(snap.data))
        // The kind of request and what it became, never an id or a title.
        journal.add("car play ${request::class.simpleName} -> ${plan::class.simpleName}${(plan as? CarPlay.Fail)?.let { " " + it.reason } ?: ""}")
        return when (plan) {
            is CarPlay.Start -> startAndAnswer(session, controller, plan.book)
            is CarPlay.SeekChapter -> chapterAnswer(session, controller, plan.index)
            is CarPlay.Fail -> throw fail(session, controller, plan.reason)
        }
    }

    // One load through the starter (server session, saved speed, progress saver), then the player's own items.
    private suspend fun startAndAnswer(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        book: AudioBook,
    ): MediaItemsWithStartPosition {
        carStarts++
        starter.start(book, ignoreDownloadedOnly = true).onFailure {
            journal.add("car start failed: ${it::class.simpleName}")
            throw report(session, controller, SessionError.ERROR_IO, it.message ?: PlaybackStartException.DEFAULT_MESSAGE)
        }
        // The starter's controller hands the items to the player asynchronously: wait until it holds them.
        val holds = withTimeoutOrNull(PLAYER_WAIT_MS) {
            while (!playerHoldsBook(mediaIds(), book.id)) delay(PLAYER_POLL_MS)
            true
        } ?: false
        if (!holds) journal.add("car start: the player never held the book")
        if (!holds) throw report(session, controller, SessionError.ERROR_UNKNOWN, PlaybackStartException.DEFAULT_MESSAGE)
        return answer(player.currentMediaItemIndex, player.currentPosition)
    }

    // A chapter of the loaded book: the answer starts at the chapter, which the player turns into a seek.
    private fun chapterAnswer(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        index: Int,
    ): MediaItemsWithStartPosition {
        val chapter = playback.state.value.chapters.getOrNull(index)
        val at = chapter?.let { c -> player.bookSpans()?.let { locate(it, c.startMs) } }
            ?: throw fail(session, controller, CarFailure.NO_CHAPTER)
        return answer(at.trackIndex, at.offsetMs)
    }

    private fun answer(index: Int, positionMs: Long): MediaItemsWithStartPosition {
        val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        expectAnswer(items)
        return MediaItemsWithStartPosition(items, index, positionMs)
    }

    private fun preview(book: AudioBook): MediaItem =
        MediaItem.Builder()
            .setMediaId(book.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(book.title)
                    .setArtist(book.author)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                    .build()
            )
            .build()

    // -- Helpers -----------------------------------------------------------------------------

    private class Snapshot(val data: CarData, val online: Boolean)

    // One consistent view of the visible books (the same set Home and Library show) per call.
    private suspend fun snapshot(): Snapshot = withContext(Dispatchers.Default) {
        // The shared merged list (it can lag a write just committed by a few ms; the car's next request sees it).
        val items = library.items.first()
        val collections = books.observeCollections().first()
        val online = connectivity.isOnline.first()
        val queued = resolveUpNext(upNext.queue.first(), items).entries.map { it.entry }
        Snapshot(CarData(items, collections, queued), online)
    }

    private fun mediaIds(): List<String> = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }

    // The loaded book's chapters, only while the player really holds that book.
    private fun nowPlaying(data: CarData): CarNowPlaying? {
        val state = playback.state.value
        val id = state.bookId ?: return null
        if (!playerHoldsBook(mediaIds(), id)) return null
        // The playing copy may be a merged book's other member.
        val title = data.items.firstNotNullOfOrNull { item -> item.allSources.firstOrNull { it.book.id == id } }?.book?.title.orEmpty()
        return CarNowPlaying(id, title, state.chapters)
    }

    private fun fail(session: MediaSession, controller: MediaSession.ControllerInfo, reason: CarFailure): Exception =
        report(session, controller, carErrorCode(reason), carFailureMessage(reason))

    // Tells the controller why (Android Auto shows it, the Assistant says it); the message holds no secrets.
    private fun report(session: MediaSession, controller: MediaSession.ControllerInfo, code: Int, message: String): Exception {
        try {
            session.sendError(controller, SessionError(code, message))
        } catch (_: Exception) {
            // The controller is gone; the failed future is answer enough.
        }
        return CarRequestException(message)
    }

    // Runs [block] in the service scope; cancelling the future cancels the work.
    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        val job = scope.launch {
            try {
                result.set(block())
            } catch (e: CancellationException) {
                result.cancel(false)
                throw e
            } catch (e: Exception) {
                result.setException(e)
            }
        }
        result.addListener({ if (result.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
        return result
    }

    private companion object {
        const val PLAYER_WAIT_MS = 5_000L
        const val PLAYER_POLL_MS = 50L
    }
}
