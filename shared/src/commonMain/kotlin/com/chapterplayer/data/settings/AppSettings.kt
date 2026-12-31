package com.chapterplayer.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.compose.ui.text.intl.Locale
import androidx.datastore.preferences.core.stringPreferencesKey
import com.chapterplayer.domain.browse.AudibleStore
import com.chapterplayer.domain.browse.SourceChoice
import com.chapterplayer.domain.downloads.AutoDownloadNext
import com.chapterplayer.domain.downloads.AutoRemoveFinished
import com.chapterplayer.domain.browse.migratedSourceChoice
import com.chapterplayer.domain.browse.parseSourceChoice
import com.chapterplayer.domain.browse.stored
import com.chapterplayer.domain.playback.MAX_PLAYBACK_SPEED
import com.chapterplayer.domain.playback.DEFAULT_SKIP_BACK_SEC
import com.chapterplayer.domain.playback.DEFAULT_SKIP_FORWARD_SEC
import com.chapterplayer.domain.playback.MIN_PLAYBACK_SPEED
import com.chapterplayer.domain.playback.RewindOnResume
import com.chapterplayer.domain.playback.SleepOptions
import com.chapterplayer.domain.playback.Equaliser
import com.chapterplayer.domain.playback.LevelVolume
import com.chapterplayer.domain.playback.VolumeBoost
import com.chapterplayer.domain.playback.SKIP_BACK_CHOICES_SEC
import com.chapterplayer.domain.playback.SKIP_FORWARD_CHOICES_SEC
import com.chapterplayer.domain.playback.normalizedSkipSec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The user's app preferences. Every value has a default, so a new install needs no setup. */
interface AppSettings {
    val themeMode: Flow<ThemeMode>
    suspend fun setThemeMode(mode: ThemeMode)

    /** The app's font; [AppFont.CLASSIC] until chosen (an unknown stored name reads as Classic too). */
    val appFont: Flow<AppFont>
    suspend fun setAppFont(font: AppFont)

    val libraryLayout: Flow<LibraryLayout>
    suspend fun setLibraryLayout(layout: LibraryLayout)

    /** Whether Android Auto resumes the book when the car connects. */
    val resumeOnCarConnect: Flow<Boolean>
    suspend fun setResumeOnCarConnect(enabled: Boolean)

    /** The one-time question about running in the background overnight (R36) has been answered or dismissed. */
    val batteryPromptShown: Flow<Boolean>
    suspend fun setBatteryPromptShown()

    /** The release version ("0.5.4", no debug suffix) whose "What's new" the person last saw or skipped; null until then. */
    val lastSeenVersion: Flow<String?>
    suspend fun setLastSeenVersion(version: String)

    /** Offline-style browsing: only downloaded books play, even with a network. */
    val downloadedOnly: Flow<Boolean>
    suspend fun setDownloadedOnly(enabled: Boolean)

    /** The Audible country store the missing-books lookup asks and its search links open; the United States until chosen. */
    val audibleStore: Flow<AudibleStore>
    suspend fun setAudibleStore(store: AudibleStore)

    /** The year whose Home recap card the person dismissed (0 = none); the card shows again for the next year. */
    val recapDismissedYear: Flow<Int>
    suspend fun setRecapDismissedYear(year: Int)

    /** Look for a newer release when the app opens and about twice a day in the background; on by default, the person can turn it off. */
    val updateCheckEnabled: Flow<Boolean>
    suspend fun setUpdateCheckEnabled(enabled: Boolean)

    /** When the last successful update check ran (epoch milliseconds; 0 = never). */
    val lastUpdateCheckMs: Flow<Long>
    suspend fun setLastUpdateCheckMs(ms: Long)

    /** The newer release the last check found (JSON), so it is offered again after a restart without asking GitHub. */
    val foundUpdate: Flow<String?>
    suspend fun setFoundUpdate(json: String?)

    /** The release version the person chose Skip for; the pop-up stays quiet about it, a newer one is offered. Null until then. */
    val skippedUpdate: Flow<String?>
    suspend fun setSkippedUpdate(version: String)

    /** Fetch a newer release's APK as soon as it is found, so Update now is quick; off by default. It never installs. */
    val updateDownloadInBackground: Flow<Boolean>
    suspend fun setUpdateDownloadInBackground(enabled: Boolean)

    /** Look for the missing books of a series (see `SeriesCatalogLookup`); off until the person turns it on. */
    val missingBooksLookup: Flow<Boolean>
    suspend fun setMissingBooksLookup(enabled: Boolean)

    /** Downloads run on Wi-Fi (unmetered networks) only; on by default. */
    val downloadWifiOnly: Flow<Boolean>
    suspend fun setDownloadWifiOnly(enabled: Boolean)

    /** At most this many bytes of downloads; null is no limit (the default). */
    val downloadStorageLimitBytes: Flow<Long?>
    /** Saves [limitBytes]; null or 0 and below mean no limit. */
    suspend fun setDownloadStorageLimitBytes(limitBytes: Long?)

    /** Where new downloads go, a `DownloadVolume` id; null is internal storage (the default). */
    val downloadLocationId: Flow<String?>
    suspend fun setDownloadLocationId(id: String?)

    /** The listening speed applied when a book starts; 1.0 is normal. */
    val playbackSpeed: Flow<Float>
    /** Saves [speed], clamped to 0.5..3.0. */
    suspend fun setPlaybackSpeed(speed: Float)

    /** How far the back and forward buttons jump (player, notification, widgets, car, headset), in seconds; 15 and 30 by default. */
    val skipBackSeconds: Flow<Int>
    suspend fun setSkipBackSeconds(seconds: Int)
    val skipForwardSeconds: Flow<Int>
    suspend fun setSkipForwardSeconds(seconds: Int)

    /**
     * Both lengths as one pair (back, forward), in seconds, emitted only when one of them changes; the defaults when the
     * setting cannot be read. What the player, the widgets, the notification and iOS follow.
     */
    val skipLengths: Flow<Pair<Int, Int>>
        get() = combine(skipBackSeconds, skipForwardSeconds) { back, forward -> back to forward }
            .distinctUntilChanged()
            .catch { emit(DEFAULT_SKIP_BACK_SEC to DEFAULT_SKIP_FORWARD_SEC) }

    /** How far playback steps back when it resumes after a pause: Off, Normal (5, 10 or 20 s by the pause) or Long (twice that). */
    val rewindOnResume: Flow<RewindOnResume>
    suspend fun setRewindOnResume(level: RewindOnResume)

    /** Shake the phone to add ten minutes to the sleep timer (in its last minute, and for a minute after it ended); on by default. */
    val sleepShakeToExtend: Flow<Boolean>
    suspend fun setSleepShakeToExtend(enabled: Boolean)

    /** Let the volume fall over the last 20 seconds before the sleep timer ends; on by default. */
    val sleepFadeOut: Flow<Boolean>
    suspend fun setSleepFadeOut(enabled: Boolean)

    /** Skip the silent stretches of a book (Android; off by default). */
    val skipSilence: Flow<Boolean>
    suspend fun setSkipSilence(enabled: Boolean)

    /** How much louder than the file the book plays (Android; off by default). */
    val volumeBoost: Flow<VolumeBoost>
    suspend fun setVolumeBoost(boost: VolumeBoost)

    /** Evening out loud and quiet, and the equaliser preset (Android 9 or later; both off by default). */
    val levelVolume: Flow<LevelVolume>
    suspend fun setLevelVolume(level: LevelVolume)
    val equaliser: Flow<Equaliser>
    suspend fun setEqualiser(preset: Equaliser)

    /** Both sleep timer extras as one value, emitted only on a change; the defaults when the setting cannot be read. */
    val sleepOptions: Flow<SleepOptions>
        get() = combine(sleepShakeToExtend, sleepFadeOut) { shake, fade -> SleepOptions(shake, fade) }
            .distinctUntilChanged()
            .catch { emit(SleepOptions()) }

    /** How many of the next books are downloaded while the playing one nears its end (Settings, Downloads); off by default. */
    val autoDownloadNext: Flow<AutoDownloadNext>
    suspend fun setAutoDownloadNext(choice: AutoDownloadNext)

    /** When a finished book's download is removed by itself (Settings, Downloads); off by default. */
    val autoRemoveFinished: Flow<AutoRemoveFinished>
    suspend fun setAutoRemoveFinished(choice: AutoRemoveFinished)

    /** Whether the books after [bookId] were already fetched ahead once, so a download the person removed is not fetched again. */
    suspend fun autoDownloadHandled(bookId: String): Boolean
    suspend fun markAutoDownloadHandled(bookId: String)

    /** The speed last chosen for this book (the copy that played), clamped; null when none was, so [playbackSpeed] applies. */
    suspend fun bookSpeed(bookId: String): Float?
    /** Remembers [speed] for this book; it wins over [playbackSpeed] the next time the book starts. */
    suspend fun setBookSpeed(bookId: String, speed: Float)

    /** Which copy Download fetches when a book is on several servers; Ask by default. */
    val downloadSourceChoice: Flow<SourceChoice>
    suspend fun setDownloadSourceChoice(choice: SourceChoice)

    /** Which copy plays when a book is on several servers and none is downloaded (a downloaded copy always plays first); Ask by default. */
    val playSourceChoice: Flow<SourceChoice>
    suspend fun setPlaySourceChoice(choice: SourceChoice)

    /** Whether the copies of a book on several servers keep their progress in step (on by default). */
    val mirrorProgress: Flow<Boolean>
    suspend fun setMirrorProgress(enabled: Boolean)

    /** When a server is added, bring every other copy of its books to where listening is newest (off by default: it writes to servers). */
    val crossSyncOnAdd: Flow<Boolean>
    suspend fun setCrossSyncOnAdd(enabled: Boolean)

    /** The Library filters and sort as `encodeBrowseQuery` writes them (never the search text); null until first changed. */
    val browseFilters: Flow<String?>
    suspend fun setBrowseFilters(encoded: String)

    /** The Library tab's last view (`LibraryView` name: Library, Authors, …); null until first chosen. */
    val libraryView: Flow<String?>
    suspend fun setLibraryView(name: String)
}

class DataStoreAppSettings(private val store: DataStore<Preferences>) : AppSettings {

    private object Keys {
        val theme = stringPreferencesKey("theme_mode")
        val font = stringPreferencesKey("app_font")
        val layout = stringPreferencesKey("library_layout")
        val carResume = booleanPreferencesKey("resume_on_car_connect")
        val batteryPromptShown = booleanPreferencesKey("battery_prompt_shown")
        val lastSeenVersion = stringPreferencesKey("last_seen_version")
        val downloadedOnly = booleanPreferencesKey("downloaded_only")
        val missingBooksLookup = booleanPreferencesKey("missing_books_lookup")
        val audibleStore = stringPreferencesKey("audible_store")
        val recapDismissedYear = intPreferencesKey("recap_dismissed_year")
        val updateCheck = booleanPreferencesKey("update_check_enabled")
        val lastUpdateCheck = longPreferencesKey("last_update_check_ms")
        // The key keeps its first name: the stored value is the version the person chose to skip.
        val skippedUpdate = stringPreferencesKey("dismissed_update")
        val foundUpdate = stringPreferencesKey("found_update")
        val updateDownloadInBackground = booleanPreferencesKey("update_download_background")
        val playbackSpeed = floatPreferencesKey("playback_speed")
        val downloadWifiOnly = booleanPreferencesKey("download_wifi_only")
        val downloadLimit = longPreferencesKey("download_storage_limit_bytes")
        val downloadLocation = stringPreferencesKey("download_location_id")
        /** The old single several-servers setting; read only to migrate it into the two choices below. */
        val oldSourcePreference = stringPreferencesKey("source_preference")
        val downloadSourceChoice = stringPreferencesKey("download_source_choice")
        val playSourceChoice = stringPreferencesKey("play_source_choice")
        val mirrorProgress = booleanPreferencesKey("mirror_progress")
        val crossSyncOnAdd = booleanPreferencesKey("cross_sync_on_add")
        val browseFilters = stringPreferencesKey("browse_filters")
        val libraryView = stringPreferencesKey("library_view")
        val skipBack = intPreferencesKey("skip_back_seconds")
        val skipForward = intPreferencesKey("skip_forward_seconds")
        val rewindOnResume = stringPreferencesKey("rewind_on_resume")
        val sleepShakeToExtend = booleanPreferencesKey("sleep_shake_to_extend")
        val sleepFadeOut = booleanPreferencesKey("sleep_fade_out")
        val skipSilence = booleanPreferencesKey("skip_silence")
        val volumeBoost = stringPreferencesKey("volume_boost")
        val levelVolume = stringPreferencesKey("level_volume")
        val equaliser = stringPreferencesKey("equaliser")
        val autoDownloadNext = stringPreferencesKey("auto_download_next")
        val autoRemoveFinished = stringPreferencesKey("auto_remove_finished")
    }

    /** One entry per book that had its speed changed; the book id is only ever stored on this phone. */
    private fun clampSpeed(speed: Float) = speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)

    private fun bookSpeedKey(bookId: String) = floatPreferencesKey("book_speed:$bookId")

    private fun autoDownloadHandledKey(bookId: String) = booleanPreferencesKey("auto_dl_handled:$bookId")

    // A damaged settings file reads as "nothing saved", so the defaults apply.
    private val prefs: Flow<Preferences> = store.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    override val themeMode: Flow<ThemeMode> = prefs.map { p ->
        p[Keys.theme]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } } ?: ThemeMode.SYSTEM
    }

    override val appFont: Flow<AppFont> = prefs.map { p ->
        p[Keys.font]?.let { name -> AppFont.entries.firstOrNull { it.name == name } } ?: AppFont.CLASSIC
    }

    override val libraryLayout: Flow<LibraryLayout> = prefs.map { p ->
        p[Keys.layout]?.let { name -> LibraryLayout.entries.firstOrNull { it.name == name } } ?: LibraryLayout.LARGE_GRID
    }

    override val resumeOnCarConnect: Flow<Boolean> = prefs.map { it[Keys.carResume] ?: true }
    override val batteryPromptShown: Flow<Boolean> = prefs.map { it[Keys.batteryPromptShown] ?: false }
    override val lastSeenVersion: Flow<String?> = prefs.map { it[Keys.lastSeenVersion] }

    override val downloadedOnly: Flow<Boolean> = prefs.map { it[Keys.downloadedOnly] ?: false }

    // Until the person chooses, the store follows the phone's region.
    override val audibleStore: Flow<AudibleStore> = prefs.map { p ->
        p[Keys.audibleStore]?.let(AudibleStore::fromCode) ?: AudibleStore.forRegion(Locale.current.region)
    }

    override val recapDismissedYear: Flow<Int> = prefs.map { it[Keys.recapDismissedYear] ?: 0 }

    override val updateCheckEnabled: Flow<Boolean> = prefs.map { it[Keys.updateCheck] ?: true }
    override val lastUpdateCheckMs: Flow<Long> = prefs.map { it[Keys.lastUpdateCheck] ?: 0L }
    override val skippedUpdate: Flow<String?> = prefs.map { it[Keys.skippedUpdate] }
    override val foundUpdate: Flow<String?> = prefs.map { it[Keys.foundUpdate] }
    override val updateDownloadInBackground: Flow<Boolean> = prefs.map { it[Keys.updateDownloadInBackground] ?: false }

    override val missingBooksLookup: Flow<Boolean> = prefs.map { it[Keys.missingBooksLookup] ?: false }

    override val downloadWifiOnly: Flow<Boolean> = prefs.map { it[Keys.downloadWifiOnly] ?: true }

    override val downloadStorageLimitBytes: Flow<Long?> = prefs.map { p -> p[Keys.downloadLimit]?.takeIf { it > 0L } }

    override val downloadLocationId: Flow<String?> = prefs.map { it[Keys.downloadLocation] }

    override val playbackSpeed: Flow<Float> = prefs.map { (it[Keys.playbackSpeed] ?: 1.0f).coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED) }

    // Until a choice is saved it is what the old single setting migrates to.
    private fun choiceOf(p: Preferences, key: Preferences.Key<String>): SourceChoice =
        p[key]?.let(::parseSourceChoice) ?: migratedSourceChoice(p[Keys.oldSourcePreference])

    override val downloadSourceChoice: Flow<SourceChoice> = prefs.map { choiceOf(it, Keys.downloadSourceChoice) }

    override val playSourceChoice: Flow<SourceChoice> = prefs.map { choiceOf(it, Keys.playSourceChoice) }

    override val mirrorProgress: Flow<Boolean> = prefs.map { it[Keys.mirrorProgress] ?: true }
    override val crossSyncOnAdd: Flow<Boolean> = prefs.map { it[Keys.crossSyncOnAdd] ?: false }

    override val browseFilters: Flow<String?> = prefs.map { it[Keys.browseFilters] }

    override val libraryView: Flow<String?> = prefs.map { it[Keys.libraryView] }

    override suspend fun setThemeMode(mode: ThemeMode) { store.edit { it[Keys.theme] = mode.name } }
    override suspend fun setAppFont(font: AppFont) { store.edit { it[Keys.font] = font.name } }
    override suspend fun setLibraryLayout(layout: LibraryLayout) { store.edit { it[Keys.layout] = layout.name } }
    override suspend fun setResumeOnCarConnect(enabled: Boolean) { store.edit { it[Keys.carResume] = enabled } }
    override suspend fun setBatteryPromptShown() { store.edit { it[Keys.batteryPromptShown] = true } }
    override suspend fun setLastSeenVersion(version: String) { store.edit { it[Keys.lastSeenVersion] = version } }
    override suspend fun setDownloadedOnly(enabled: Boolean) { store.edit { it[Keys.downloadedOnly] = enabled } }
    override suspend fun setRecapDismissedYear(year: Int) { this.store.edit { it[Keys.recapDismissedYear] = year } }
    override suspend fun setUpdateCheckEnabled(enabled: Boolean) { store.edit { it[Keys.updateCheck] = enabled } }
    override suspend fun setLastUpdateCheckMs(ms: Long) { store.edit { it[Keys.lastUpdateCheck] = ms } }
    override suspend fun setSkippedUpdate(version: String) { store.edit { it[Keys.skippedUpdate] = version } }
    override suspend fun setFoundUpdate(json: String?) {
        store.edit { if (json == null) it.remove(Keys.foundUpdate) else it[Keys.foundUpdate] = json }
    }
    override suspend fun setUpdateDownloadInBackground(enabled: Boolean) { store.edit { it[Keys.updateDownloadInBackground] = enabled } }
    override suspend fun setAudibleStore(store: AudibleStore) { this.store.edit { it[Keys.audibleStore] = store.name } }
    override suspend fun setMissingBooksLookup(enabled: Boolean) { store.edit { it[Keys.missingBooksLookup] = enabled } }
    override suspend fun setDownloadWifiOnly(enabled: Boolean) { store.edit { it[Keys.downloadWifiOnly] = enabled } }
    override suspend fun setDownloadStorageLimitBytes(limitBytes: Long?) {
        store.edit { p -> if (limitBytes == null || limitBytes <= 0L) p.remove(Keys.downloadLimit) else p[Keys.downloadLimit] = limitBytes }
    }
    override suspend fun setDownloadLocationId(id: String?) {
        store.edit { p -> if (id == null) p.remove(Keys.downloadLocation) else p[Keys.downloadLocation] = id }
    }
    override suspend fun setPlaybackSpeed(speed: Float) {
        if (speed.isNaN()) return
        store.edit { it[Keys.playbackSpeed] = speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED) }
    }
    override val skipBackSeconds: Flow<Int> =
        prefs.map { normalizedSkipSec(it[Keys.skipBack], SKIP_BACK_CHOICES_SEC, DEFAULT_SKIP_BACK_SEC) }
    override val skipForwardSeconds: Flow<Int> =
        prefs.map { normalizedSkipSec(it[Keys.skipForward], SKIP_FORWARD_CHOICES_SEC, DEFAULT_SKIP_FORWARD_SEC) }
    override suspend fun setSkipBackSeconds(seconds: Int) {
        if (seconds in SKIP_BACK_CHOICES_SEC) store.edit { it[Keys.skipBack] = seconds }
    }
    override suspend fun setSkipForwardSeconds(seconds: Int) {
        if (seconds in SKIP_FORWARD_CHOICES_SEC) store.edit { it[Keys.skipForward] = seconds }
    }
    override val rewindOnResume: Flow<RewindOnResume> =
        prefs.map { RewindOnResume.fromName(it[Keys.rewindOnResume]) }
    override suspend fun setRewindOnResume(level: RewindOnResume) {
        store.edit { it[Keys.rewindOnResume] = level.name }
    }
    override val sleepShakeToExtend: Flow<Boolean> = prefs.map { it[Keys.sleepShakeToExtend] ?: true }
    override suspend fun setSleepShakeToExtend(enabled: Boolean) {
        store.edit { it[Keys.sleepShakeToExtend] = enabled }
    }
    override val sleepFadeOut: Flow<Boolean> = prefs.map { it[Keys.sleepFadeOut] ?: true }
    override suspend fun setSleepFadeOut(enabled: Boolean) {
        store.edit { it[Keys.sleepFadeOut] = enabled }
    }
    override val skipSilence: Flow<Boolean> = prefs.map { it[Keys.skipSilence] ?: false }
    override suspend fun setSkipSilence(enabled: Boolean) {
        store.edit { it[Keys.skipSilence] = enabled }
    }
    override val volumeBoost: Flow<VolumeBoost> = prefs.map { VolumeBoost.fromName(it[Keys.volumeBoost]) }
    override suspend fun setVolumeBoost(boost: VolumeBoost) {
        store.edit { it[Keys.volumeBoost] = boost.name }
    }
    override val levelVolume: Flow<LevelVolume> = prefs.map { LevelVolume.fromName(it[Keys.levelVolume]) }
    override suspend fun setLevelVolume(level: LevelVolume) {
        store.edit { it[Keys.levelVolume] = level.name }
    }
    override val equaliser: Flow<Equaliser> = prefs.map { Equaliser.fromName(it[Keys.equaliser]) }
    override suspend fun setEqualiser(preset: Equaliser) {
        store.edit { it[Keys.equaliser] = preset.name }
    }
    override val autoDownloadNext: Flow<AutoDownloadNext> = prefs.map { AutoDownloadNext.fromName(it[Keys.autoDownloadNext]) }
    override suspend fun setAutoDownloadNext(choice: AutoDownloadNext) {
        store.edit { it[Keys.autoDownloadNext] = choice.name }
    }
    override val autoRemoveFinished: Flow<AutoRemoveFinished> = prefs.map { AutoRemoveFinished.fromName(it[Keys.autoRemoveFinished]) }
    override suspend fun setAutoRemoveFinished(choice: AutoRemoveFinished) {
        store.edit { it[Keys.autoRemoveFinished] = choice.name }
    }
    override suspend fun autoDownloadHandled(bookId: String): Boolean = prefs.first()[autoDownloadHandledKey(bookId)] == true
    override suspend fun markAutoDownloadHandled(bookId: String) {
        store.edit { it[autoDownloadHandledKey(bookId)] = true }
    }
    override suspend fun bookSpeed(bookId: String): Float? =
        prefs.first()[bookSpeedKey(bookId)]?.takeIf { !it.isNaN() }?.let(::clampSpeed)
    override suspend fun setBookSpeed(bookId: String, speed: Float) {
        if (speed.isNaN()) return
        store.edit { it[bookSpeedKey(bookId)] = clampSpeed(speed) }
    }
    override suspend fun setDownloadSourceChoice(choice: SourceChoice) = setChoice(Keys.downloadSourceChoice, choice)
    override suspend fun setPlaySourceChoice(choice: SourceChoice) = setChoice(Keys.playSourceChoice, choice)

    // The first save migrates the old setting once: both choices are written, then the old key goes.
    private suspend fun setChoice(key: Preferences.Key<String>, choice: SourceChoice) {
        store.edit { p ->
            val old = migratedSourceChoice(p[Keys.oldSourcePreference]).stored()
            if (p[Keys.downloadSourceChoice] == null) p[Keys.downloadSourceChoice] = old
            if (p[Keys.playSourceChoice] == null) p[Keys.playSourceChoice] = old
            p[key] = choice.stored()
            p.remove(Keys.oldSourcePreference)
        }
    }
    override suspend fun setCrossSyncOnAdd(enabled: Boolean) { store.edit { it[Keys.crossSyncOnAdd] = enabled } }
    override suspend fun setMirrorProgress(enabled: Boolean) { store.edit { it[Keys.mirrorProgress] = enabled } }
    override suspend fun setBrowseFilters(encoded: String) { store.edit { it[Keys.browseFilters] = encoded } }
    override suspend fun setLibraryView(name: String) { store.edit { it[Keys.libraryView] = name } }
}
