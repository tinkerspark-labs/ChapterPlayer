package com.chapterplayer.data.update

import com.chapterplayer.data.AppInfo
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.domain.update.AvailableUpdate
import com.chapterplayer.domain.update.updateDue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlin.time.Clock

/** What a check found. */
sealed interface UpdateResult {
    data object UpToDate : UpdateResult
    data class Available(val update: AvailableUpdate) : UpdateResult
    data object Failed : UpdateResult
}

/**
 * Looks for a newer release: automatically at most once a day (when the app opens, if the person left it on), or when they
 * ask. A newer version is held in [available] for the dialog; "Later" remembers that version so the daily check stays quiet
 * about it, while a manual check always shows it. A failed check is not counted, so the next app start tries again.
 */
class UpdateController(
    private val checker: UpdateChecker,
    private val settings: AppSettings,
    private val appInfo: AppInfo,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val found = MutableStateFlow<AvailableUpdate?>(null)
    val available: StateFlow<AvailableUpdate?> = found.asStateFlow()

    suspend fun checkIfDue() {
        if (!settings.updateCheckEnabled.first()) return
        if (!updateDue(settings.lastUpdateCheckMs.first(), clock())) return
        check(manual = false)
    }

    suspend fun checkNow(): UpdateResult = check(manual = true)

    /** Closes the dialog and remembers the version, so the daily check does not ask about it again. */
    suspend fun dismiss() {
        val update = found.value ?: return
        found.value = null
        settings.setDismissedUpdate(update.version)
    }

    private suspend fun check(manual: Boolean): UpdateResult {
        val update = try {
            checker.latest(appInfo.versionName)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return UpdateResult.Failed
        }
        settings.setLastUpdateCheckMs(clock())
        if (update == null) return UpdateResult.UpToDate
        if (manual || settings.dismissedUpdate.first() != update.version) found.value = update
        return UpdateResult.Available(update)
    }
}
