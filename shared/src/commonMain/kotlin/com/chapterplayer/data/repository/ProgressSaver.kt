package com.chapterplayer.data.repository

import com.chapterplayer.data.local.dao.BookDao
import com.chapterplayer.data.local.dao.PendingProgressDao
import com.chapterplayer.data.local.dao.ProgressDao
import com.chapterplayer.data.local.entity.ProgressEntity
import com.chapterplayer.data.merge.ProgressMirrorPeers
import com.chapterplayer.data.model.ReadingProgress
import com.chapterplayer.domain.playback.CopySyncResult
import com.chapterplayer.domain.playback.MirrorPeer
import com.chapterplayer.domain.playback.PendingProgress
import com.chapterplayer.domain.playback.PinnedSave
import com.chapterplayer.domain.playback.ServerProgress
import com.chapterplayer.domain.playback.crossSyncPending
import com.chapterplayer.domain.playback.keepsFinishedMark
import com.chapterplayer.domain.playback.mergeServerProgress
import com.chapterplayer.domain.playback.mirrorRowYields
import com.chapterplayer.domain.playback.mirroredProgress
import com.chapterplayer.domain.playback.newestCopyProgress
import com.chapterplayer.domain.playback.pinnedSave
import com.chapterplayer.domain.playback.playedAgain
import com.chapterplayer.domain.playback.rewindStillFailed
import com.chapterplayer.domain.playback.staysFinishedAtStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock

/**
 * The local progress rows: what the player saves, what a server merge brings in, and the mirroring of a save to the other
 * copies of a book (also the manual copy sync). Split out of [BookRepositoryImpl] (review R13).
 */
internal class ProgressSaver(
    private val bookDao: BookDao,
    private val progressDao: ProgressDao,
    private val pendingDao: PendingProgressDao,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit,
    private val clock: () -> Long,
    private val onQueued: () -> Unit,
    private val mirrorPeers: ProgressMirrorPeers,
    private val link: ServerLink,
    private val queue: PendingQueue,
    private val state: ProgressState,
) {
    fun observeProgress(bookId: String): Flow<ReadingProgress?> =
        progressDao.observe(bookId).map { it?.toDomain() }

    fun observeInProgressBooks(): Flow<List<ReadingProgress>> =
        progressDao.observeInProgress().map { entities -> entities.map { it.toDomain() } }

    fun observeAllProgress(): Flow<List<ReadingProgress>> =
        progressDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    suspend fun saveProgress(progress: ReadingProgress) {
        progressDao.upsert(ProgressEntity.fromDomain(progress))
    }

    suspend fun savePlaybackProgress(progress: ReadingProgress, loadedSinceMs: Long) {
        val peers = state.peersOf(progress.bookId)
        val loaded = state.loadedOrNull()
        val serverId = try {
            bookDao.getById(progress.bookId)?.serverId
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        var reopened = false
        state.progressLock.withLock {
            inTransaction {
                val existing = progressDao.get(progress.bookId)?.toDomain()
                val pinned = keepsFinishedMark(existing, state.userMarks[progress.bookId], loadedSinceMs)
                // The user's finished mark of the loaded book: the old place stays the mark's 0, the start keeps the
                // mark, and anything past the start is listening again, which ends it (not while a failed rewind may
                // have left the player at the old place).
                val outcome = if (pinned) {
                    pinnedSave(progress.positionMs, clock(), state.rewinds[progress.bookId], rewindFailed = rewindStillFailed(state.rewindFailed[progress.bookId], clock()))
                } else null
                if (outcome != PinnedSave.OLD_PLACE) {
                    state.rewinds.remove(progress.bookId)
                    state.rewindFailed.remove(progress.bookId)
                }
                val keep = outcome == PinnedSave.OLD_PLACE || outcome == PinnedSave.KEEP
                if (keep) state.userMarks[progress.bookId] = progress.lastPlayedAt else endFinishedPin(progress.bookId, peers)
                // The player's save is listening on this copy: never a mirrored row.
                val saved = when (outcome) {
                    PinnedSave.OLD_PLACE -> progress.copy(positionMs = 0L, isFinished = true)
                    PinnedSave.KEEP -> progress.copy(isFinished = true)
                    PinnedSave.LISTENING_AGAIN -> progress
                    // A finished book only touched at the start (Play then Pause) stays finished.
                    null -> if (staysFinishedAtStart(existing, progress)) progress.copy(isFinished = true) else progress
                }.copy(mirrored = false)
                progressDao.upsert(ProgressEntity.fromDomain(saved))
                if (mirrorLocked(saved, peers, loaded, reopenPeers = true)) reopened = true
                // A finished book played again is no longer finished on its server either: queued in this same write,
                // so it cannot be lost to a cancelled save, and delivered by the flusher (the saver never waits for a
                // server). The other copies follow through the mirror pusher.
                if (serverId != null && playedAgain(existing, saved)) {
                    queue.queueLocked(
                        PendingProgress(
                            saved.bookId, serverId, saved.positionMs, saved.durationMs, listenedMs = 0L,
                            updatedAtMs = saved.lastPlayedAt, markedFinished = false,
                        )
                    )
                    reopened = true
                }
            }
        }
        if (reopened) onQueued()
    }

    /** Ends the finished pin of [bookId] and of its other copies, and the hold on its live reports. With [state.progressLock] held. */
    private fun endFinishedPin(bookId: String, peers: List<MirrorPeer>) {
        state.userMarks.remove(bookId)
        state.silenced.remove(bookId)
        state.rewinds.remove(bookId)
        state.rewindFailed.remove(bookId)
        for (peer in peers) state.userMarks.remove(peer.bookId)
    }

    /**
     * Moves the other copies' local rows to where [source] is (see `mirroredProgress`: by fraction, newest wins, flagged
     * mirrored). Never the copy [loaded] in the player (its own saves own its row), and never a copy whose row is the
     * user's finished mark of this session (the player's pin, `keepsFinishedMark`, would be lost). Call with
     * [state.progressLock] held, inside the transaction that wrote [source]. True when it queued a reopen of a copy ([reopenPeers]).
     */
    private suspend fun mirrorLocked(source: ReadingProgress, peers: List<MirrorPeer>, loaded: String?, reopenPeers: Boolean = false): Boolean {
        var queued = false
        for (peer in peers) {
            if (peer.bookId == loaded) continue
            val existing = progressDao.get(peer.bookId)?.toDomain()
            val pinned = state.userMarks[peer.bookId]?.let { at -> existing != null && existing.isFinished && existing.lastPlayedAt == at } == true
            if (pinned) continue
            val mirror = mirroredProgress(source, peer.bookId, peer.durationMs, existing) ?: continue
            progressDao.upsert(ProgressEntity.fromDomain(mirror))
            // A finished copy that playing another copy un-finishes is reopened on its own server like a book played
            // again (an explicit not finished: Audiobookshelf keeps the place instead of resetting a finished item to 0).
            // Only from the player's saves: a server merge mirrors locally only.
            if (reopenPeers && playedAgain(existing, mirror)) {
                queue.queueLocked(
                    PendingProgress(
                        peer.bookId, peer.serverId, mirror.positionMs, mirror.durationMs, listenedMs = 0L,
                        updatedAtMs = mirror.lastPlayedAt, markedFinished = false,
                    )
                )
                queued = true
            }
        }
        return queued
    }

    suspend fun saveServerProgress(bookId: String, server: ServerProgress) {
        // A book that is not in the library gets no orphan progress row.
        if (bookDao.getById(bookId) == null) return
        saveServerProgress(bookId, server, state.peersOf(bookId))
    }

    /**
     * [saveServerProgress] with the other copies already looked up ([peers]). A queued mirror older than [server] is out of
     * date: it is removed and the merge goes ahead ([mirrorRowYields]); the book's own queued row or a mark holds it back.
     * The server's time is never later than now, and a mirrored row the server only echoes stays (see `mergeServerProgress`).
     */
    private suspend fun saveServerProgress(bookId: String, server: ServerProgress, peers: List<MirrorPeer>) {
        val loaded = state.loadedOrNull()
        // Read, decide and write together (the other copies' rows too), so a save from the player cannot slip in between.
        state.progressLock.withLock {
            inTransaction {
                val local = progressDao.get(bookId)?.toDomain()
                val queued = pendingDao.get(bookId)
                val blocked = when {
                    queued == null -> false
                    mirrorRowYields(queued.toDomain(), server, nowMs = clock()) -> {
                        pendingDao.delete(bookId, queued.updatedAtMs)
                        false
                    }
                    else -> true
                }
                val merged = mergeServerProgress(bookId, local, server, hasPendingLocal = blocked, nowMs = clock())
                if (merged != null) {
                    progressDao.upsert(ProgressEntity.fromDomain(merged))
                    mirrorLocked(merged, peers, loaded)
                }
            }
        }
    }

    suspend fun mergeAllServerProgress(serverId: String) {
        try {
            val (server, source) = link.serverAndSource(serverId)
            val all = source.fetchAllProgress(server)
            if (all.isEmpty()) return
            val cached = bookDao.getByServer(serverId).map { it.id }.toSet()
            // The other copies are looked up once for the whole pass.
            val ids = all.keys.filter { it in cached }
            val peers = try {
                mirrorPeers.peersOfAll(ids) ?: emptyMap()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            for (bookId in ids) saveServerProgress(bookId, all.getValue(bookId), peers[bookId].orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort: the library sync never fails over progress.
        }
    }

    suspend fun syncCopies(serverId: String?): CopySyncResult {
        try {
            val books = if (serverId == null) bookDao.observeAll().first() else bookDao.getByServer(serverId)
            val ids = books.map { it.id }
            val peers = mirrorPeers.peersOfAll(ids) ?: return CopySyncResult()
            val byId = books.associateBy { it.id }
            val loaded = state.loadedOrNull()
            val seen = HashSet<String>()
            var checked = 0
            var updated = 0
            for (id in ids) {
                val others = peers[id].orEmpty()
                if (others.isEmpty() || id in seen) continue
                val book = byId[id] ?: continue
                val members = others + MirrorPeer(id, book.serverId, book.durationMs)
                seen += members.map { it.bookId }
                checked++
                // Each book on its own: read, decide and write together (as a save from the player does), never all at once.
                state.progressLock.withLock {
                    inTransaction { updated += crossSyncLocked(members, loaded) }
                }
            }
            if (updated > 0) onQueued()
            return CopySyncResult(checked, updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort: nothing here may fail a sync or a tap; the rows already written stay consistent one book at a time.
            return CopySyncResult()
        }
    }

    /**
     * One book's copies ([members], all of them): the newest listening ([newestCopyProgress]) becomes the source and each other
     * copy follows. A copy whose local row changes is queued for its server; so is a copy whose local row is already the
     * mirror of this source (the earlier server merge moved it, but its server was never told). The queue's flusher asks that
     * server first and sends only when it holds something older. Never the copy loaded in the player and (the newest-wins rule keeps a copy the person just marked).
     * Call with [state.progressLock] held, inside a transaction. Returns the
     * copies brought up to date.
     */
    private suspend fun crossSyncLocked(members: List<MirrorPeer>, loaded: String?): Int {
        val rows = members.mapNotNull { progressDao.get(it.bookId)?.toDomain() }
        val source = newestCopyProgress(rows) ?: return 0
        var count = 0
        for (peer in members) {
            if (peer.bookId == source.bookId || peer.bookId == loaded) continue
            val existing = progressDao.get(peer.bookId)?.toDomain()
            val mirror = mirroredProgress(source, peer.bookId, peer.durationMs, existing)
            val told = when {
                mirror != null -> {
                    progressDao.upsert(ProgressEntity.fromDomain(mirror))
                    mirror
                }
                // Already moved here by a server merge, from this very source: only its server may not know yet.
                existing != null && existing.mirrored && existing.lastPlayedAt == source.lastPlayedAt &&
                    existing.isFinished == source.isFinished -> existing
                else -> null
            } ?: continue
            queue.queueLocked(crossSyncPending(source, peer, told))
            count++
        }
        return count
    }
}
