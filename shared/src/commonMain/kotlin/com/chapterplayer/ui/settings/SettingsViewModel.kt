package com.chapterplayer.ui.settings

import com.chapterplayer.domain.downloads.AutoDownloadNext
import com.chapterplayer.domain.downloads.AutoRemoveFinished
import com.chapterplayer.domain.playback.DEFAULT_SKIP_BACK_SEC
import com.chapterplayer.domain.playback.RewindOnResume
import com.chapterplayer.domain.playback.Equaliser
import com.chapterplayer.domain.playback.LevelVolume
import com.chapterplayer.domain.playback.VolumeBoost
import com.chapterplayer.domain.playback.DEFAULT_SKIP_FORWARD_SEC
import com.chapterplayer.domain.browse.SourceChoice
import com.chapterplayer.domain.settings.SourceChoiceCard
import com.chapterplayer.domain.settings.SourcePurpose
import com.chapterplayer.domain.settings.sourceChoiceCard
import com.chapterplayer.domain.settings.sourceChoicesApply
import com.chapterplayer.domain.settings.sourceChoicesSummary
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chapterplayer.data.downloads.DownloadController
import com.chapterplayer.data.downloads.DownloadOverview
import com.chapterplayer.data.downloads.DownloadStorage
import com.chapterplayer.domain.downloads.DownloadVolume
import com.chapterplayer.domain.downloads.INTERNAL_VOLUME_ID
import com.chapterplayer.domain.downloads.chooseVolume
import com.chapterplayer.domain.downloads.formatBytes
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.repository.ServerRepository
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.data.settings.AppFont
import com.chapterplayer.data.settings.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// ─────────────────────────────────────────────────────────────────────────────
// Settings screen state
// ─────────────────────────────────────────────────────────────────────────────

data class SettingsUiState(
    val servers: List<ServerConfig> = emptyList()
)

/**
 * The "Books on several servers" cards. [apply] is false with fewer than two servers (no book can be on several, so
 * the cards are hidden). The hub's part of the Downloads summary, for a platform with and without a downloader.
 */
data class SourceChoiceCards(
    val download: SourceChoiceCard = sourceChoiceCard(SourceChoice.Ask, emptyList(), SourcePurpose.DOWNLOAD),
    val play: SourceChoiceCard = sourceChoiceCard(SourceChoice.Ask, emptyList(), SourcePurpose.PLAY),
    val apply: Boolean = false,
    val summaryWithDownloads: String? = null,
    val summaryWithoutDownloads: String? = null,
) {
    fun summary(downloads: Boolean): String? = if (downloads) summaryWithDownloads else summaryWithoutDownloads
}

/** A place downloads can go, as the Settings list shows it: "SD card", "100 GB free". */
data class LocationOption(val id: String, val label: String, val detail: String)

/** The download locations available now and the one new downloads go to. */
data class DownloadLocationsUi(
    val options: List<LocationOption> = emptyList(),
    val selectedId: String = INTERNAL_VOLUME_ID,
    /** The saved choice, whether or not its volume has been read yet (null is internal storage). */
    val chosenId: String? = null
)

// ─────────────────────────────────────────────────────────────────────────────
// Settings ViewModel (server list + delete)
// ─────────────────────────────────────────────────────────────────────────────

class SettingsViewModel(
    private val serverRepository: ServerRepository,
    private val appSettings: AppSettings,
    private val downloads: DownloadController,
    private val storage: DownloadStorage,
    /** Lives as long as the app: a setting change finishes even when Settings is closed at once. */
    private val appScope: CoroutineScope,
    overview: DownloadOverview
) : ViewModel() {

    val settingsUiState: StateFlow<SettingsUiState> =
        serverRepository.observeAll()
            .map { SettingsUiState(servers = it) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = SettingsUiState()
            )

    fun deleteServer(serverId: String) {
        viewModelScope.launch {
            try {
                serverRepository.delete(serverId)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The row stays visible so the user can try again.
            }
        }
    }

    val themeMode: StateFlow<ThemeMode> =
        appSettings.themeMode.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = ThemeMode.SYSTEM
        )

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            try {
                appSettings.setThemeMode(mode)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The choice is not saved; the screen keeps showing the saved one.
            }
        }
    }

    val appFont: StateFlow<AppFont> =
        appSettings.appFont.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AppFont.CLASSIC
        )

    fun setAppFont(font: AppFont) {
        viewModelScope.launch {
            try {
                appSettings.setAppFont(font)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The choice is not saved; the screen keeps showing the saved one.
            }
        }
    }

    val downloadedOnly: StateFlow<Boolean> =
        appSettings.downloadedOnly.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false
        )

    fun setDownloadedOnly(enabled: Boolean) {
        viewModelScope.launch {
            try {
                appSettings.setDownloadedOnly(enabled)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The choice is not saved; the screen keeps showing the saved one.
            }
        }
    }

    /** The saved "Download from" choice for a book on several servers. */
    val downloadSourceChoice: StateFlow<SourceChoice> =
        appSettings.downloadSourceChoice.stateIn(viewModelScope, SharingStarted.Eagerly, initialValue = SourceChoice.Ask)

    /** The saved "Play from (when not downloaded)" choice. */
    val playSourceChoice: StateFlow<SourceChoice> =
        appSettings.playSourceChoice.stateIn(viewModelScope, SharingStarted.Eagerly, initialValue = SourceChoice.Ask)

    /** The two cards of "Books on several servers", worded with the servers there are now. */
    val sourceChoiceCards: StateFlow<SourceChoiceCards> =
        combine(downloadSourceChoice, playSourceChoice, serverRepository.observeAll()) { download, play, servers ->
            SourceChoiceCards(
                download = sourceChoiceCard(download, servers, SourcePurpose.DOWNLOAD),
                play = sourceChoiceCard(play, servers, SourcePurpose.PLAY),
                apply = sourceChoicesApply(servers),
                summaryWithDownloads = sourceChoicesSummary(download, play, servers, downloads = true),
                summaryWithoutDownloads = sourceChoicesSummary(download, play, servers, downloads = false),
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SourceChoiceCards())

    fun setDownloadSourceChoice(choice: SourceChoice) = saveChoice { appSettings.setDownloadSourceChoice(choice) }

    fun setPlaySourceChoice(choice: SourceChoice) = saveChoice { appSettings.setPlaySourceChoice(choice) }

    private fun saveChoice(save: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                save()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The choice is not saved; the screen keeps showing the saved one.
            }
        }
    }

    /** The copies of a book on several servers keep their progress in step (on for new installs). */
    val mirrorProgress: StateFlow<Boolean> =
        appSettings.mirrorProgress.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = true
        )

    /** When a server is added its books' other copies are brought to the newest listening (off by default). */
    val crossSyncOnAdd: StateFlow<Boolean> =
        appSettings.crossSyncOnAdd.stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = false)

    fun setCrossSyncOnAdd(enabled: Boolean) {
        viewModelScope.launch {
            try {
                appSettings.setCrossSyncOnAdd(enabled)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The choice is not saved; the screen keeps showing the saved one.
            }
        }
    }

    fun setMirrorProgress(enabled: Boolean) {
        viewModelScope.launch {
            try {
                appSettings.setMirrorProgress(enabled)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The choice is not saved; the screen keeps showing the saved one.
            }
        }
    }

    /** How far the back and forward buttons jump, in seconds (15 and 30 until chosen). */
    val skipBackSeconds: StateFlow<Int> =
        appSettings.skipBackSeconds.stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_SKIP_BACK_SEC)
    val skipForwardSeconds: StateFlow<Int> =
        appSettings.skipForwardSeconds.stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_SKIP_FORWARD_SEC)

    fun setSkipBackSeconds(seconds: Int) = saveSetting { appSettings.setSkipBackSeconds(seconds) }

    fun setSkipForwardSeconds(seconds: Int) = saveSetting { appSettings.setSkipForwardSeconds(seconds) }

    /** How far playback steps back when it resumes after a pause (Normal until chosen). */
    val rewindOnResume: StateFlow<RewindOnResume> =
        appSettings.rewindOnResume.stateIn(viewModelScope, SharingStarted.Eagerly, RewindOnResume.NORMAL)

    fun setRewindOnResume(level: RewindOnResume) = saveSetting { appSettings.setRewindOnResume(level) }

    /** The two sleep timer extras (shake to add ten minutes, fade out); both on until turned off. */
    val sleepShakeToExtend: StateFlow<Boolean> =
        appSettings.sleepShakeToExtend.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val sleepFadeOut: StateFlow<Boolean> =
        appSettings.sleepFadeOut.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setSleepShakeToExtend(enabled: Boolean) = saveSetting { appSettings.setSleepShakeToExtend(enabled) }

    fun setSleepFadeOut(enabled: Boolean) = saveSetting { appSettings.setSleepFadeOut(enabled) }

    /** Skip silent stretches and play louder than the file (Android; both off until chosen). */
    val skipSilence: StateFlow<Boolean> = appSettings.skipSilence.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val volumeBoost: StateFlow<VolumeBoost> =
        appSettings.volumeBoost.stateIn(viewModelScope, SharingStarted.Eagerly, VolumeBoost.OFF)

    /** Level volume and the equaliser (Android 9 or later; both off until chosen). */
    val levelVolume: StateFlow<LevelVolume> =
        appSettings.levelVolume.stateIn(viewModelScope, SharingStarted.Eagerly, LevelVolume.OFF)
    val equaliser: StateFlow<Equaliser> =
        appSettings.equaliser.stateIn(viewModelScope, SharingStarted.Eagerly, Equaliser.OFF)

    fun setLevelVolume(level: LevelVolume) = saveSetting { appSettings.setLevelVolume(level) }

    fun setEqualiser(preset: Equaliser) = saveSetting { appSettings.setEqualiser(preset) }

    fun setSkipSilence(enabled: Boolean) = saveSetting { appSettings.setSkipSilence(enabled) }

    fun setVolumeBoost(boost: VolumeBoost) = saveSetting { appSettings.setVolumeBoost(boost) }

    /** Download the next books ahead, and remove finished books' downloads by itself (both off until chosen). */
    val autoDownloadNext: StateFlow<AutoDownloadNext> =
        appSettings.autoDownloadNext.stateIn(viewModelScope, SharingStarted.Eagerly, AutoDownloadNext.OFF)
    val autoRemoveFinished: StateFlow<AutoRemoveFinished> =
        appSettings.autoRemoveFinished.stateIn(viewModelScope, SharingStarted.Eagerly, AutoRemoveFinished.OFF)

    fun setAutoDownloadNext(choice: AutoDownloadNext) = saveSetting { appSettings.setAutoDownloadNext(choice) }

    fun setAutoRemoveFinished(choice: AutoRemoveFinished) = saveSetting { appSettings.setAutoRemoveFinished(choice) }

    // A choice that cannot be saved leaves the screen showing the saved one.
    private fun saveSetting(save: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                save()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }

    /** Android Auto starts the last book by itself when the phone connects to the car (on for new installs). */
    val resumeOnCarConnect: StateFlow<Boolean> =
        appSettings.resumeOnCarConnect.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = true
        )

    fun setResumeOnCarConnect(enabled: Boolean) {
        viewModelScope.launch {
            try {
                appSettings.setResumeOnCarConnect(enabled)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The choice is not saved; the screen keeps showing the saved one.
            }
        }
    }

    // Downloads

    /** Downloads wait for Wi-Fi (on for new installs). */
    val downloadWifiOnly: StateFlow<Boolean> =
        appSettings.downloadWifiOnly.stateIn(viewModelScope, SharingStarted.Eagerly, initialValue = true)

    /** Saves the choice, then gives waiting and running downloads the new network rule (in the app scope). */
    fun setDownloadWifiOnly(enabled: Boolean) {
        appScope.launch {
            try {
                appSettings.setDownloadWifiOnly(enabled)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                return@launch // Not saved, so nothing to apply.
            }
            try {
                downloads.reapplyWifiSetting()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The downloads keep their old rule until they are scheduled again (pause and resume, or app start).
            }
        }
    }

    /** At most this many bytes of downloads; null is no limit. */
    val downloadStorageLimit: StateFlow<Long?> =
        appSettings.downloadStorageLimitBytes.stateIn(viewModelScope, SharingStarted.Eagerly, initialValue = null)

    fun setDownloadStorageLimit(limitBytes: Long?) {
        viewModelScope.launch {
            try {
                appSettings.setDownloadStorageLimitBytes(limitBytes)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }

    /** Bytes the downloads hold on the device now (Downloads and offline page). */
    val downloadStorageUsed: StateFlow<Long> =
        overview.storageUsedBytes().stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    private val volumes = MutableStateFlow<List<DownloadVolume>>(emptyList())

    /** Where new downloads go; downloads already on the phone stay where they are. */
    val downloadLocations: StateFlow<DownloadLocationsUi> =
        combine(volumes, appSettings.downloadLocationId) { available, chosen ->
            DownloadLocationsUi(
                options = available.map { LocationOption(it.id, it.label, "${formatBytes(it.freeBytes)} free") },
                selectedId = chooseVolume(chosen, available)?.id ?: INTERNAL_VOLUME_ID,
                chosenId = chosen
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, DownloadLocationsUi())

    init {
        refreshDownloadLocations()
    }

    /** Reads the volumes and their free space again (a card may have been put in or taken out). */
    fun refreshDownloadLocations() {
        viewModelScope.launch {
            try {
                volumes.value = storage.volumes()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }

    fun setDownloadLocation(id: String) {
        viewModelScope.launch {
            try {
                appSettings.setDownloadLocationId(id.takeIf { it != INTERNAL_VOLUME_ID })
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }
}
