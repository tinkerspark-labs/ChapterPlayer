package com.chapterplayer.data.update

import com.chapterplayer.domain.update.AvailableUpdate

/** What the system said about an install that was handed to it. */
sealed interface InstallEvent {
    /** Installed; the app is about to be replaced. */
    data object Success : InstallEvent

    /** The person cancelled the system's confirm screen. */
    data object Aborted : InstallEvent
    data class Failed(val message: String) : InstallEvent

    /** The system wants a confirm screen but the app is not in front, where Android would not show it. */
    data object NeedsVisibleApp : InstallEvent
}

/** The downloaded file could not be fetched or is not safe to install; the message is for the person. */
class UpdateFailure(message: String) : Exception(message)

/** The platform part of an update: fetching the APK and handing it to the system installer. Only Android installs. */
interface ApkInstaller {
    /** Whether the app is in front; the system's confirm screen is only started then. */
    var appVisible: Boolean

    /** Where results of [commit] arrive, possibly long after it returned. */
    var onEvent: (InstallEvent) -> Unit

    /** Whether Android lets this app install apps. */
    fun canInstall(): Boolean

    /** Opens the system screen where the person allows installing from this app. */
    fun openInstallPermission()

    /**
     * Makes sure the update's APK is on the phone, complete and checked (our package, a higher version), reusing a file that is
     * already there. Throws [UpdateFailure] with a message for the person.
     */
    suspend fun fetch(update: AvailableUpdate, onProgress: (done: Long, total: Long) -> Unit)

    /** Hands the fetched file to the system installer; the outcome comes through [onEvent]. */
    fun commit(update: AvailableUpdate)

    /** Deletes fetched files that are not [keepVersion]'s (all of them for null). */
    fun cleanUp(keepVersion: String?)
}

/** For a platform that never installs (the iPhone): nothing is fetched. */
class NoApkInstaller : ApkInstaller {
    override var appVisible = false
    override var onEvent: (InstallEvent) -> Unit = {}
    override fun canInstall() = false
    override fun openInstallPermission() = Unit
    override suspend fun fetch(update: AvailableUpdate, onProgress: (Long, Long) -> Unit) = throw UpdateFailure("Updates are not installed here.")
    override fun commit(update: AvailableUpdate) = Unit
    override fun cleanUp(keepVersion: String?) = Unit
}
