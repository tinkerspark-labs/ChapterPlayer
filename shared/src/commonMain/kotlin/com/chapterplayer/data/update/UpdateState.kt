package com.chapterplayer.data.update

import com.chapterplayer.domain.update.AvailableUpdate

/** Where the update check and install stand. [Failed.update] is set when the person's own tap failed, so the dialog can say why. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val update: AvailableUpdate) : UpdateState
    /** [byTap] is false for a download started by the background check: the pop-up stays quiet about it until the person taps. */
    data class Downloading(val update: AvailableUpdate, val percent: Int, val byTap: Boolean = true) : UpdateState

    /** Downloaded and checked, waiting for a tap, or for the permission to install apps from this one. */
    data class Ready(val update: AvailableUpdate, val needsPermission: Boolean) : UpdateState
    data class Installing(val update: AvailableUpdate) : UpdateState
    data class Failed(val message: String, val update: AvailableUpdate?) : UpdateState
}
