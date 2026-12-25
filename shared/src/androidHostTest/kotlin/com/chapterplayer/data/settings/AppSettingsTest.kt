package com.chapterplayer.data.settings

import com.chapterplayer.domain.playback.RewindOnResume
import com.chapterplayer.domain.playback.SleepOptions
import com.chapterplayer.domain.playback.Equaliser
import com.chapterplayer.domain.playback.LevelVolume
import com.chapterplayer.domain.playback.VolumeBoost
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import com.chapterplayer.testing.InMemoryPreferencesDataStore
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.domain.browse.SourceChoice

class AppSettingsTest {

    private fun TestScope.newStore(file: File) =
        PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file })

    private fun tempFile(): File = File.createTempFile("settings", ".preferences_pb").also { it.delete(); it.deleteOnExit() }

    @Test
    fun `dismissed recap year survives a restart`() = runTest {
        val store = InMemoryPreferencesDataStore()
        assertEquals(0, DataStoreAppSettings(store).recapDismissedYear.first())
        DataStoreAppSettings(store).setRecapDismissedYear(2026)
        assertEquals(2026, DataStoreAppSettings(store).recapDismissedYear.first())
    }

    @Test
    fun `update check settings default on and survive a restart`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val first = DataStoreAppSettings(store)
        assertEquals(true, first.updateCheckEnabled.first())
        assertEquals(0L, first.lastUpdateCheckMs.first())
        assertEquals(null, first.skippedUpdate.first())
        assertEquals(false, first.updateDownloadInBackground.first())
        first.setUpdateCheckEnabled(false)
        first.setLastUpdateCheckMs(123L)
        first.setSkippedUpdate("0.5.15")
        first.setUpdateDownloadInBackground(true)
        val second = DataStoreAppSettings(store)
        assertEquals(false, second.updateCheckEnabled.first())
        assertEquals(123L, second.lastUpdateCheckMs.first())
        assertEquals("0.5.15", second.skippedUpdate.first())
        assertEquals(true, second.updateDownloadInBackground.first())
    }

    @Test
    fun `a new install uses follow system, large covers and resume on car connect`() = runTest {
        val settings = DataStoreAppSettings(InMemoryPreferencesDataStore())

        assertEquals(ThemeMode.SYSTEM, settings.themeMode.first())
        assertEquals(LibraryLayout.LARGE_GRID, settings.libraryLayout.first())
        assertEquals(true, settings.resumeOnCarConnect.first())
    }

    @Test
    fun `changes are saved and read back`() = runTest {
        val settings = DataStoreAppSettings(InMemoryPreferencesDataStore())

        settings.setThemeMode(ThemeMode.LIGHT)
        settings.setLibraryLayout(LibraryLayout.LIST)
        settings.setResumeOnCarConnect(false)

        assertEquals(ThemeMode.LIGHT, settings.themeMode.first())
        assertEquals(LibraryLayout.LIST, settings.libraryLayout.first())
        assertEquals(false, settings.resumeOnCarConnect.first())
    }

    @Test
    fun `the font starts as Classic and a choice is kept between launches`() = runTest {
        val store = InMemoryPreferencesDataStore()
        assertEquals(AppFont.CLASSIC, DataStoreAppSettings(store).appFont.first())

        DataStoreAppSettings(store).setAppFont(AppFont.LEXEND)

        assertEquals(AppFont.LEXEND, DataStoreAppSettings(store).appFont.first())
    }

    @Test
    fun `an unknown stored font reads as Classic`() = runTest {
        val store = InMemoryPreferencesDataStore()
        store.edit { it[stringPreferencesKey("app_font")] = "COMIC_SANS" }

        assertEquals(AppFont.CLASSIC, DataStoreAppSettings(store).appFont.first())
    }

    @Test
    fun `the Library filters and view are kept between launches`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertNull(settings.browseFilters.first())
        assertNull(settings.libraryView.first())

        settings.setBrowseFilters("""{"v":1,"sort":"TITLE"}""")
        settings.setLibraryView("AUTHORS")

        assertEquals("""{"v":1,"sort":"TITLE"}""", DataStoreAppSettings(store).browseFilters.first())
        assertEquals("AUTHORS", DataStoreAppSettings(store).libraryView.first())
    }

    @Test
    fun `copies of a book keep their progress in step until switched off`() = runTest {
        val settings = DataStoreAppSettings(InMemoryPreferencesDataStore())
        assertEquals(true, settings.mirrorProgress.first())
        settings.setMirrorProgress(false)
        assertEquals(false, settings.mirrorProgress.first())
        settings.setMirrorProgress(true)
        assertEquals(true, settings.mirrorProgress.first())
    }

    @Test
    fun `downloads have no storage limit and use internal storage until changed`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(null, settings.downloadStorageLimitBytes.first())
        assertEquals(null, settings.downloadLocationId.first())

        settings.setDownloadStorageLimitBytes(5_000_000_000)
        settings.setDownloadLocationId("external:/sd/Android/data/x/files")
        assertEquals(5_000_000_000, DataStoreAppSettings(store).downloadStorageLimitBytes.first())
        assertEquals("external:/sd/Android/data/x/files", DataStoreAppSettings(store).downloadLocationId.first())

        settings.setDownloadStorageLimitBytes(null)
        settings.setDownloadLocationId(null)
        assertEquals(null, settings.downloadStorageLimitBytes.first())
        assertEquals(null, settings.downloadLocationId.first())
    }

    @Test
    fun `a storage limit of zero or less reads as no limit`() = runTest {
        val settings = DataStoreAppSettings(InMemoryPreferencesDataStore())
        settings.setDownloadStorageLimitBytes(0)
        assertEquals(null, settings.downloadStorageLimitBytes.first())
    }

    @Test
    fun `downloaded only is off by default, can be turned on and off, and leaves other settings alone`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(false, settings.downloadedOnly.first())

        settings.setDownloadedOnly(true)
        settings.setThemeMode(ThemeMode.DARK)
        assertEquals(true, settings.downloadedOnly.first())
        assertEquals(true, DataStoreAppSettings(store).downloadedOnly.first())
        assertEquals(ThemeMode.DARK, settings.themeMode.first())
        assertEquals(true, settings.resumeOnCarConnect.first())

        settings.setDownloadedOnly(false)
        assertEquals(false, settings.downloadedOnly.first())
        assertEquals(ThemeMode.DARK, settings.themeMode.first())
    }

    @Test
    fun `downloads are wi-fi only by default, can be switched, and leave other settings alone`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(true, settings.downloadWifiOnly.first())

        settings.setDownloadWifiOnly(false)
        settings.setThemeMode(ThemeMode.DARK)
        assertEquals(false, DataStoreAppSettings(store).downloadWifiOnly.first())
        assertEquals(ThemeMode.DARK, settings.themeMode.first())
        assertEquals(false, settings.downloadedOnly.first())

        settings.setDownloadWifiOnly(true)
        assertEquals(true, settings.downloadWifiOnly.first())
    }

    @Test
    fun `an unknown stored value falls back to the default`() = runTest {
        val store = InMemoryPreferencesDataStore()
        store.edit { it[stringPreferencesKey("theme_mode")] = "PURPLE" }

        assertEquals(ThemeMode.SYSTEM, DataStoreAppSettings(store).themeMode.first())
    }

    @Test
    fun `a corrupted settings file falls back to the defaults`() = runTest {
        val file = tempFile().also { it.writeBytes(byteArrayOf(0x7F, 0x00, 0x13, 0x37, 0x42)) }

        val settings = DataStoreAppSettings(newStore(file))

        assertEquals(ThemeMode.SYSTEM, settings.themeMode.first())
        assertEquals(true, settings.resumeOnCarConnect.first())
    }

    @Test
    fun `playback speed defaults to normal, is saved and read back, and leaves other settings alone`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(1.0f, settings.playbackSpeed.first())

        settings.setThemeMode(ThemeMode.DARK)
        settings.setPlaybackSpeed(1.25f)

        assertEquals(1.25f, settings.playbackSpeed.first())
        assertEquals(1.25f, DataStoreAppSettings(store).playbackSpeed.first())
        assertEquals(ThemeMode.DARK, settings.themeMode.first())
    }

    @Test
    fun `a speed outside the supported range is clamped, and one between presets is kept`() = runTest {
        val settings = DataStoreAppSettings(InMemoryPreferencesDataStore())

        settings.setPlaybackSpeed(0.1f)
        assertEquals(0.5f, settings.playbackSpeed.first())
        settings.setPlaybackSpeed(9f)
        assertEquals(3.0f, settings.playbackSpeed.first())
        settings.setPlaybackSpeed(1.1f)
        assertEquals(1.1f, settings.playbackSpeed.first())
        settings.setPlaybackSpeed(Float.NaN)
        assertEquals(1.1f, settings.playbackSpeed.first())
    }

    @Test
    fun `a book speed is saved per book, clamped, and leaves the last used speed alone`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(null, settings.bookSpeed("b1"))

        settings.setBookSpeed("b1", 1.5f)
        settings.setBookSpeed("b2", 9f)
        settings.setBookSpeed("b3", Float.NaN)

        assertEquals(1.5f, DataStoreAppSettings(store).bookSpeed("b1"))
        assertEquals(3.0f, settings.bookSpeed("b2"))
        assertEquals(null, settings.bookSpeed("b3"))
        assertEquals(null, settings.bookSpeed("b4"))
        assertEquals(1.0f, settings.playbackSpeed.first())
    }

    @Test
    fun `skip silence is off and the volume boost is off until chosen, and both are saved`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(false, settings.skipSilence.first())
        assertEquals(VolumeBoost.OFF, settings.volumeBoost.first())

        settings.setSkipSilence(true)
        settings.setVolumeBoost(VolumeBoost.HIGH)

        assertEquals(true, DataStoreAppSettings(store).skipSilence.first())
        assertEquals(VolumeBoost.HIGH, DataStoreAppSettings(store).volumeBoost.first())
    }

    @Test
    fun `level volume and the equaliser are off until chosen and both are saved`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(LevelVolume.OFF, settings.levelVolume.first())
        assertEquals(Equaliser.OFF, settings.equaliser.first())

        settings.setLevelVolume(LevelVolume.STRONG)
        settings.setEqualiser(Equaliser.CLEARER_VOICE)

        assertEquals(LevelVolume.STRONG, DataStoreAppSettings(store).levelVolume.first())
        assertEquals(Equaliser.CLEARER_VOICE, DataStoreAppSettings(store).equaliser.first())
    }

    @Test
    fun `the sleep timer extras are on by default, saved on a change, and read together`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(SleepOptions(true, true), settings.sleepOptions.first())

        settings.setSleepShakeToExtend(false)
        assertEquals(SleepOptions(false, true), DataStoreAppSettings(store).sleepOptions.first())
        settings.setSleepFadeOut(false)
        assertEquals(SleepOptions(false, false), DataStoreAppSettings(store).sleepOptions.first())
    }

    @Test
    fun `the rewind on resume defaults to normal and a saved level comes back`() = runTest {
        val store = InMemoryPreferencesDataStore()
        assertEquals(RewindOnResume.NORMAL, DataStoreAppSettings(store).rewindOnResume.first())

        DataStoreAppSettings(store).setRewindOnResume(RewindOnResume.LONG)

        assertEquals(RewindOnResume.LONG, DataStoreAppSettings(store).rewindOnResume.first())
    }

    @Test
    fun `the automatic downloads are off until chosen, saved, and a book is handled once`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(com.chapterplayer.domain.downloads.AutoDownloadNext.OFF, settings.autoDownloadNext.first())
        assertEquals(com.chapterplayer.domain.downloads.AutoRemoveFinished.OFF, settings.autoRemoveFinished.first())
        assertEquals(false, settings.autoDownloadHandled("a"))

        settings.setAutoDownloadNext(com.chapterplayer.domain.downloads.AutoDownloadNext.NEXT_2)
        settings.setAutoRemoveFinished(com.chapterplayer.domain.downloads.AutoRemoveFinished.AFTER_7_DAYS)
        settings.markAutoDownloadHandled("a")

        val again = DataStoreAppSettings(store)
        assertEquals(com.chapterplayer.domain.downloads.AutoDownloadNext.NEXT_2, again.autoDownloadNext.first())
        assertEquals(com.chapterplayer.domain.downloads.AutoRemoveFinished.AFTER_7_DAYS, again.autoRemoveFinished.first())
        assertEquals(true, again.autoDownloadHandled("a"))
        assertEquals(false, again.autoDownloadHandled("b"))
    }

    @Test
    fun `skip lengths default to 15 and 30 are saved and a value that is not a choice is ignored`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(15, settings.skipBackSeconds.first())
        assertEquals(30, settings.skipForwardSeconds.first())

        settings.setSkipBackSeconds(10)
        settings.setSkipForwardSeconds(90)
        settings.setSkipBackSeconds(7)
        settings.setSkipForwardSeconds(5)

        assertEquals(10, DataStoreAppSettings(store).skipBackSeconds.first())
        assertEquals(90, DataStoreAppSettings(store).skipForwardSeconds.first())
    }

    @Test
    fun `both source choices default to asking and are saved separately`() = runTest {
        val store = InMemoryPreferencesDataStore()
        val settings = DataStoreAppSettings(store)
        assertEquals(SourceChoice.Ask, settings.downloadSourceChoice.first())
        assertEquals(SourceChoice.Ask, settings.playSourceChoice.first())
        settings.setDownloadSourceChoice(SourceChoice.OfServer("abs-2"))
        assertEquals(SourceChoice.OfServer("abs-2"), DataStoreAppSettings(store).downloadSourceChoice.first())
        assertEquals(SourceChoice.Ask, DataStoreAppSettings(store).playSourceChoice.first())
        settings.setPlaySourceChoice(SourceChoice.OfType(ServerSource.PLEX))
        assertEquals(SourceChoice.OfType(ServerSource.PLEX), settings.playSourceChoice.first())
        assertEquals(SourceChoice.OfServer("abs-2"), settings.downloadSourceChoice.first())
        store.edit { it[stringPreferencesKey("play_source_choice")] = "SOMETHING_ELSE" }
        assertEquals(SourceChoice.Ask, settings.playSourceChoice.first())
    }

    @Test
    fun `the old single setting migrates to both choices`() = runTest {
        val expected = mapOf(
            "ASK" to SourceChoice.Ask,
            "PREFER_ABS" to SourceChoice.OfType(ServerSource.ABS),
            "PREFER_PLEX" to SourceChoice.OfType(ServerSource.PLEX),
            "PREFER_DOWNLOADED" to SourceChoice.Ask,
        )
        for ((old, choice) in expected) {
            val store = InMemoryPreferencesDataStore()
            store.edit { it[stringPreferencesKey("source_preference")] = old }
            val settings = DataStoreAppSettings(store)
            assertEquals(choice, settings.downloadSourceChoice.first(), old)
            assertEquals(choice, settings.playSourceChoice.first(), old)
        }
    }

    @Test
    fun `saving one choice keeps the other's migrated value and drops the old key`() = runTest {
        val store = InMemoryPreferencesDataStore()
        store.edit { it[stringPreferencesKey("source_preference")] = "PREFER_PLEX" }
        val settings = DataStoreAppSettings(store)
        settings.setDownloadSourceChoice(SourceChoice.Ask)
        assertEquals(SourceChoice.Ask, settings.downloadSourceChoice.first())
        assertEquals(SourceChoice.OfType(ServerSource.PLEX), settings.playSourceChoice.first())
        assertNull(store.data.first()[stringPreferencesKey("source_preference")])
        // The migration happens once: an old value written again later is ignored.
        store.edit { it[stringPreferencesKey("source_preference")] = "PREFER_ABS" }
        assertEquals(SourceChoice.OfType(ServerSource.PLEX), settings.playSourceChoice.first())
    }
}
