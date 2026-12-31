package com.chapterplayer.data.update

import com.chapterplayer.data.AppInfo
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.domain.update.AvailableUpdate
import com.chapterplayer.domain.update.updateDue
import com.chapterplayer.domain.whatsnew.isNewerVersion
import com.chapterplayer.domain.whatsnew.releaseVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val UNREACHABLE = "Could not reach the releases page. Check your connection and try again."
private const val DOWNLOAD_FAILED = "The download failed. Check your connection and try again."

/**
 * Looks for a newer release when the app comes to the front and in the background, automatically at most once in 6 hours
 * ([checkNow] always asks), and fetches and installs it when the person taps Update now. One check or download runs at a time. Nothing installs
 * without that tap; "Download in background" only fetches the file ahead. Later is remembered until the app is next opened,
 * Skip for that version for good. A tap's download and install run in [scope] (the app's), not in the pop-up that was tapped,
 * which closes the moment the download starts.
 */
class UpdateController(
    private val checker: UpdateChecker,
    private val settings: AppSettings,
    private val appInfo: AppInfo,
    private val installer: ApkInstaller,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val current = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = current.asStateFlow()

    private val postponed = MutableStateFlow<String?>(null)
    private val gate = Mutex()

    /** What the pop-up shows: an update nobody put off or skipped, a download or install in progress, or a failed tap; else Idle. */
    val dialog: Flow<UpdateState> = combine(current, postponed, settings.skippedUpdate) { s, later, skipped ->
        fun offered(update: AvailableUpdate) = update.version != later && update.version != skipped
        when (s) {
            is UpdateState.Available -> if (offered(s.update)) s else UpdateState.Idle
            is UpdateState.Ready -> if (offered(s.update)) s else UpdateState.Idle
            is UpdateState.Downloading -> if (s.byTap) s else UpdateState.Idle
            is UpdateState.Installing -> s
            is UpdateState.Failed -> if (s.update != null) s else UpdateState.Idle
            else -> UpdateState.Idle
        }
    }

    var appVisible: Boolean
        get() = installer.appVisible
        set(value) { installer.appVisible = value }

    init {
        installer.onEvent = ::onInstallEvent
    }

    fun canInstall() = installer.canInstall()

    fun openInstallPermission() = installer.openInstallPermission()

    /** The app came to the front: whatever was put off with Later is offered again, then the check runs if it is due. */
    suspend fun checkIfDue() {
        postponed.value = null
        checkAutomatically()
    }

    /** The automatic check (also the background worker's): only when switched on and 6 hours after the last one. */
    suspend fun checkAutomatically() {
        if (!settings.updateCheckEnabled.first()) return
        if (updateDue(settings.lastUpdateCheckMs.first(), clock())) check(manual = false) else offerFound()
    }

    /** Between checks, or after a restart: offers what the last check found, if it is still newer than this app. */
    private suspend fun offerFound() {
        val json = settings.foundUpdate.first() ?: return
        val found = runCatching { Json.decodeFromString<AvailableUpdate>(json) }.getOrNull() ?: return
        if (isNewerVersion(found.version, releaseVersion(appInfo.versionName))) {
            current.compareAndSet(UpdateState.Idle, UpdateState.Available(found))
        }
    }

    suspend fun checkNow() = check(manual = true)

    /** The tap on Update now (or Install in Settings): fetch if needed, then hand to the system. Returns at once. */
    fun install(update: AvailableUpdate) {
        // A download the background check already runs now belongs to the person: its progress shows.
        (current.value as? UpdateState.Downloading)?.takeIf { !it.byTap }?.let { current.value = it.copy(byTap = true) }
        scope.launch {
            gate.withLock {
                if (current.value is UpdateState.Installing) return@withLock
                fetchAndInstall(update, installNow = true)
            }
        }
    }

    /** Closes the "Installing" box when Android never answered: the update is offered again. */
    fun cancelInstall() {
        val installing = current.value as? UpdateState.Installing ?: return
        current.value = UpdateState.Ready(installing.update, needsPermission = false)
    }

    fun postpone(update: AvailableUpdate) { postponed.value = update.version }

    suspend fun skip(update: AvailableUpdate) = settings.setSkippedUpdate(update.version)

    /** Closes a failure message: back to offering the update, or to nothing. */
    fun clearFailure() {
        val failed = current.value as? UpdateState.Failed ?: return
        current.value = failed.update?.let { UpdateState.Available(it) } ?: UpdateState.Idle
    }

    private fun transferring() = current.value.let { it is UpdateState.Downloading || it is UpdateState.Installing }

    private suspend fun check(manual: Boolean) {
        // Looked at before waiting for the lock too: a download holds it for minutes and a check must not queue behind it.
        if (transferring()) return
        gate.withLock {
            if (transferring()) return
            val before = current.value
            if (manual) current.value = UpdateState.Checking
            val update = try {
                // Noted before asking, so a failed try also waits its 6 hours before the next automatic one.
                settings.setLastUpdateCheckMs(clock())
                checker.latest(appInfo.versionName)
            } catch (e: Exception) {
                if (e is CancellationException) {
                    // Leaving the screen must not leave "Checking" behind, which disables the button for good.
                    if (current.value == UpdateState.Checking) current.value = before
                    throw e
                }
                if (manual) current.value = UpdateState.Failed(UNREACHABLE, null)
                return
            }
            settings.setFoundUpdate(update?.let { Json.encodeToString(it) })
            if (update == null) {
                current.value = UpdateState.UpToDate
                installer.cleanUp(null)
                return
            }
            current.value = UpdateState.Available(update)
            val ahead = !manual && update.apk != null && settings.updateDownloadInBackground.first() &&
                settings.skippedUpdate.first() != update.version
            if (ahead) fetchAndInstall(update, installNow = false)
        }
    }

    private suspend fun fetchAndInstall(update: AvailableUpdate, installNow: Boolean) {
        if (update.apk == null) return
        val byTap = installNow
        current.value = UpdateState.Downloading(update, 0, byTap)
        try {
            installer.fetch(update) { done, total ->
                val now = current.value as? UpdateState.Downloading
                if (total > 0) current.value = UpdateState.Downloading(update, (done * PERCENT / total).toInt().coerceIn(0, PERCENT), now?.byTap ?: byTap)
            }
        } catch (e: Exception) {
            if (e is CancellationException) {
                current.value = UpdateState.Available(update)
                throw e
            }
            current.value = if (installNow) UpdateState.Failed((e as? UpdateFailure)?.message ?: DOWNLOAD_FAILED, update) else UpdateState.Available(update)
            return
        }
        if (!installNow || !installer.canInstall()) {
            current.value = UpdateState.Ready(update, needsPermission = !installer.canInstall())
            return
        }
        current.value = UpdateState.Installing(update)
        installer.commit(update)
    }

    private fun onInstallEvent(event: InstallEvent) {
        val update = (current.value as? UpdateState.Installing)?.update ?: return
        current.value = when (event) {
            InstallEvent.Success -> UpdateState.Idle.also { installer.cleanUp(null) }
            InstallEvent.Aborted, InstallEvent.NeedsVisibleApp -> UpdateState.Ready(update, needsPermission = false)
            is InstallEvent.Failed -> UpdateState.Failed(event.message, update)
        }
    }

    private companion object {
        const val PERCENT = 100
    }
}
