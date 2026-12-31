package com.chapterplayer.testing

import com.chapterplayer.domain.playback.RewindOnResume
import com.chapterplayer.domain.playback.Equaliser
import com.chapterplayer.domain.playback.LevelVolume
import com.chapterplayer.domain.playback.VolumeBoost
import com.chapterplayer.data.settings.AppFont
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.data.settings.LibraryLayout
import com.chapterplayer.data.settings.ThemeMode
import com.chapterplayer.domain.browse.SourceChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** An in-memory [AppSettings] for view model tests. The theme, layout, car resume and Downloaded only are writable. */
class FakeAppSettings(
    initialTheme: ThemeMode = ThemeMode.SYSTEM,
    private val failOnSet: Boolean = false
) : AppSettings {
    val theme = MutableStateFlow(initialTheme)
    override val themeMode: Flow<ThemeMode> = theme
    override suspend fun setThemeMode(mode: ThemeMode) {
        if (failOnSet) error("storage unavailable")
        theme.value = mode
    }
    val font = MutableStateFlow(AppFont.CLASSIC)
    override val appFont: Flow<AppFont> = font
    override suspend fun setAppFont(font: AppFont) {
        if (failOnSet) error("storage unavailable")
        this.font.value = font
    }
    val layout = MutableStateFlow(LibraryLayout.LARGE_GRID)
    override val libraryLayout: Flow<LibraryLayout> = layout
    override suspend fun setLibraryLayout(layout: LibraryLayout) { this.layout.value = layout }
    val carResume = MutableStateFlow(true)
    override val resumeOnCarConnect: Flow<Boolean> = carResume
    override suspend fun setResumeOnCarConnect(enabled: Boolean) { carResume.value = enabled }
    val batteryShown = MutableStateFlow(false)
    override val batteryPromptShown: Flow<Boolean> = batteryShown
    override suspend fun setBatteryPromptShown() { batteryShown.value = true }
    val lastSeen = MutableStateFlow<String?>(null)
    override val lastSeenVersion: Flow<String?> = lastSeen
    override suspend fun setLastSeenVersion(version: String) { lastSeen.value = version }
    val downloadedOnlyFlow = MutableStateFlow(false)
    override val downloadedOnly: Flow<Boolean> = downloadedOnlyFlow
    override suspend fun setDownloadedOnly(enabled: Boolean) { downloadedOnlyFlow.value = enabled }
    val audibleStoreFlow = kotlinx.coroutines.flow.MutableStateFlow(com.chapterplayer.domain.browse.AudibleStore.US)
    override val audibleStore: Flow<com.chapterplayer.domain.browse.AudibleStore> = audibleStoreFlow
    override suspend fun setAudibleStore(store: com.chapterplayer.domain.browse.AudibleStore) { audibleStoreFlow.value = store }
    val updateCheckEnabledFlow = kotlinx.coroutines.flow.MutableStateFlow(true)
    override val updateCheckEnabled: Flow<Boolean> = updateCheckEnabledFlow
    override suspend fun setUpdateCheckEnabled(enabled: Boolean) { updateCheckEnabledFlow.value = enabled }
    val lastUpdateCheckMsFlow = kotlinx.coroutines.flow.MutableStateFlow(0L)
    override val lastUpdateCheckMs: Flow<Long> = lastUpdateCheckMsFlow
    override suspend fun setLastUpdateCheckMs(ms: Long) { lastUpdateCheckMsFlow.value = ms }
    val foundUpdateFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    override val foundUpdate: Flow<String?> = foundUpdateFlow
    override suspend fun setFoundUpdate(json: String?) { foundUpdateFlow.value = json }
    val skippedUpdateFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    override val skippedUpdate: Flow<String?> = skippedUpdateFlow
    override suspend fun setSkippedUpdate(version: String) { skippedUpdateFlow.value = version }
    val updateDownloadInBackgroundFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val updateDownloadInBackground: Flow<Boolean> = updateDownloadInBackgroundFlow
    override suspend fun setUpdateDownloadInBackground(enabled: Boolean) { updateDownloadInBackgroundFlow.value = enabled }
    val recapDismissedYearFlow =kotlinx.coroutines.flow.MutableStateFlow(0)
    override val recapDismissedYear: Flow<Int> = recapDismissedYearFlow
    override suspend fun setRecapDismissedYear(year: Int) { recapDismissedYearFlow.value = year }
    val missingBooksLookupFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val missingBooksLookup: Flow<Boolean> = missingBooksLookupFlow
    override suspend fun setMissingBooksLookup(enabled: Boolean) { missingBooksLookupFlow.value = enabled }
    val wifiOnly = MutableStateFlow(true)
    override val downloadWifiOnly: Flow<Boolean> = wifiOnly
    override suspend fun setDownloadWifiOnly(enabled: Boolean) {
        if (failOnSet) error("storage unavailable")
        wifiOnly.value = enabled
    }
    val storageLimit = MutableStateFlow<Long?>(null)
    override val downloadStorageLimitBytes: Flow<Long?> = storageLimit
    override suspend fun setDownloadStorageLimitBytes(limitBytes: Long?) {
        if (failOnSet) error("storage unavailable")
        storageLimit.value = limitBytes
    }
    val locationId = MutableStateFlow<String?>(null)
    override val downloadLocationId: Flow<String?> = locationId
    override suspend fun setDownloadLocationId(id: String?) {
        if (failOnSet) error("storage unavailable")
        locationId.value = id
    }
    val speed = MutableStateFlow(1.0f)
    override val playbackSpeed: Flow<Float> = speed
    override suspend fun setPlaybackSpeed(speed: Float) { this.speed.value = speed }
    val skipBack = MutableStateFlow(15)
    override val skipBackSeconds: Flow<Int> = skipBack
    override suspend fun setSkipBackSeconds(seconds: Int) { skipBack.value = seconds }
    val skipForward = MutableStateFlow(30)
    override val skipForwardSeconds: Flow<Int> = skipForward
    override suspend fun setSkipForwardSeconds(seconds: Int) { skipForward.value = seconds }
    val rewind = MutableStateFlow(RewindOnResume.NORMAL)
    override val rewindOnResume: Flow<RewindOnResume> = rewind
    override suspend fun setRewindOnResume(level: RewindOnResume) { rewind.value = level }
    val sleepShake = MutableStateFlow(true)
    override val sleepShakeToExtend: Flow<Boolean> = sleepShake
    override suspend fun setSleepShakeToExtend(enabled: Boolean) { sleepShake.value = enabled }
    val sleepFade = MutableStateFlow(true)
    override val sleepFadeOut: Flow<Boolean> = sleepFade
    override suspend fun setSleepFadeOut(enabled: Boolean) { sleepFade.value = enabled }
    val silence = MutableStateFlow(false)
    override val skipSilence: Flow<Boolean> = silence
    override suspend fun setSkipSilence(enabled: Boolean) { silence.value = enabled }
    val boost = MutableStateFlow(VolumeBoost.OFF)
    override val volumeBoost: Flow<VolumeBoost> = boost
    override suspend fun setVolumeBoost(boost: VolumeBoost) { this.boost.value = boost }
    val level = MutableStateFlow(LevelVolume.OFF)
    override val levelVolume: Flow<LevelVolume> = level
    override suspend fun setLevelVolume(level: LevelVolume) { this.level.value = level }
    val preset = MutableStateFlow(Equaliser.OFF)
    override val equaliser: Flow<Equaliser> = preset
    override suspend fun setEqualiser(preset: Equaliser) { this.preset.value = preset }
    val autoNext = MutableStateFlow(com.chapterplayer.domain.downloads.AutoDownloadNext.OFF)
    override val autoDownloadNext: Flow<com.chapterplayer.domain.downloads.AutoDownloadNext> = autoNext
    override suspend fun setAutoDownloadNext(choice: com.chapterplayer.domain.downloads.AutoDownloadNext) { autoNext.value = choice }
    val autoRemove = MutableStateFlow(com.chapterplayer.domain.downloads.AutoRemoveFinished.OFF)
    override val autoRemoveFinished: Flow<com.chapterplayer.domain.downloads.AutoRemoveFinished> = autoRemove
    override suspend fun setAutoRemoveFinished(choice: com.chapterplayer.domain.downloads.AutoRemoveFinished) { autoRemove.value = choice }
    val autoHandled = mutableSetOf<String>()
    override suspend fun autoDownloadHandled(bookId: String): Boolean = bookId in autoHandled
    override suspend fun markAutoDownloadHandled(bookId: String) { autoHandled += bookId }
    val bookSpeeds = mutableMapOf<String, Float>()
    override suspend fun bookSpeed(bookId: String): Float? = bookSpeeds[bookId]
    override suspend fun setBookSpeed(bookId: String, speed: Float) { bookSpeeds[bookId] = speed }
    val downloadChoiceFlow = MutableStateFlow<SourceChoice>(SourceChoice.Ask)
    override val downloadSourceChoice: Flow<SourceChoice> = downloadChoiceFlow
    override suspend fun setDownloadSourceChoice(choice: SourceChoice) {
        if (failOnSet) error("storage unavailable")
        downloadChoiceFlow.value = choice
    }
    val playChoiceFlow = MutableStateFlow<SourceChoice>(SourceChoice.Ask)
    override val playSourceChoice: Flow<SourceChoice> = playChoiceFlow
    override suspend fun setPlaySourceChoice(choice: SourceChoice) {
        if (failOnSet) error("storage unavailable")
        playChoiceFlow.value = choice
    }
    val crossSyncOnAddFlow = MutableStateFlow(false)
    override val crossSyncOnAdd: Flow<Boolean> = crossSyncOnAddFlow
    override suspend fun setCrossSyncOnAdd(enabled: Boolean) {
        if (failOnSet) throw IllegalStateException("disk full")
        crossSyncOnAddFlow.value = enabled
    }
    val mirrorProgressFlow = MutableStateFlow(true)
    override val mirrorProgress: Flow<Boolean> = mirrorProgressFlow
    override suspend fun setMirrorProgress(enabled: Boolean) {
        if (failOnSet) error("storage unavailable")
        mirrorProgressFlow.value = enabled
    }
    val browseFiltersFlow = MutableStateFlow<String?>(null)
    override val browseFilters: Flow<String?> = browseFiltersFlow
    override suspend fun setBrowseFilters(encoded: String) {
        if (failOnSet) error("storage unavailable")
        browseFiltersFlow.value = encoded
    }
    val libraryViewFlow = MutableStateFlow<String?>(null)
    override val libraryView: Flow<String?> = libraryViewFlow
    override suspend fun setLibraryView(name: String) {
        if (failOnSet) error("storage unavailable")
        libraryViewFlow.value = name
    }
}
