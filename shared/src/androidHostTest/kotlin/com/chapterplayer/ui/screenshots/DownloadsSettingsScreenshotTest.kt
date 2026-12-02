package com.chapterplayer.ui.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.chapterplayer.data.PlatformFeatures
import com.chapterplayer.data.model.ServerConfig
import com.chapterplayer.data.model.ServerSource
import com.chapterplayer.data.settings.ThemeMode
import com.chapterplayer.domain.browse.SourceChoice
import com.chapterplayer.domain.downloads.AutoDownloadNext
import com.chapterplayer.domain.settings.SourcePurpose
import com.chapterplayer.domain.settings.sourceChoiceCard
import com.chapterplayer.ui.settings.DownloadLocationsUi
import com.chapterplayer.ui.settings.DownloadsSettingsActions
import com.chapterplayer.ui.settings.DownloadsSettingsContent
import com.chapterplayer.ui.settings.DownloadsSettingsState
import com.chapterplayer.ui.settings.LocationOption
import com.chapterplayer.ui.settings.SourceChoiceCards
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshot test of Settings, Downloads and offline with every section shown (an SD card, three servers, the progress sync on):
 * each choice is one row, so the page stays about one screen. Dark and light, and at font scale 2.0. Synthetic text only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1100dp-mdpi")
class DownloadsSettingsScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test fun dark() = shot("settings_downloads_dark", ThemeMode.DARK, 1.0f)
    @Test fun light() = shot("settings_downloads_light", ThemeMode.LIGHT, 1.0f)
    @Test @Config(qualifiers = "w360dp-h2400dp-mdpi") fun scale200() = shot("settings_downloads_200", ThemeMode.DARK, 2.0f)

    private val servers = listOf(
        ServerConfig("abs1", ServerSource.ABS, "Server one", "http://abs1.test", "t"),
        ServerConfig("plex1", ServerSource.PLEX, "Server two", "http://plex1.test", "t"),
        ServerConfig("jf1", ServerSource.JELLYFIN, "Server three", "http://jf1.test", "t"),
    )

    private val state = DownloadsSettingsState(
        downloadedOnly = false,
        wifiOnly = true,
        locations = DownloadLocationsUi(
            options = listOf(LocationOption("internal", "Internal storage", "21 GB free"), LocationOption("sd", "SD card", "58 GB free")),
            selectedId = "internal",
        ),
        storageLimit = null,
        storageUsed = 1_200_000_000L,
        sourceChoices = SourceChoiceCards(
            download = sourceChoiceCard(SourceChoice.Ask, servers, SourcePurpose.DOWNLOAD),
            play = sourceChoiceCard(SourceChoice.Ask, servers, SourcePurpose.PLAY),
            apply = true,
        ),
        mirrorProgress = true,
        crossSyncOnAdd = true,
        autoNext = AutoDownloadNext.OFF,
    )

    private val actions = DownloadsSettingsActions(
        onWifiOnly = {}, onDownloadedOnly = {}, onLocation = {}, onStorageLimit = {}, onAutoNext = {}, onAutoRemove = {},
        onDownloadFrom = {}, onPlayFrom = {}, onMirrorProgress = {}, onCrossSyncOnAdd = {},
    )

    private fun shot(name: String, theme: ThemeMode, fontScale: Float) {
        compose.setContent {
            ScreenshotFrame(theme, fontScale, padded = false) {
                DownloadsSettingsContent(
                    state = state,
                    actions = actions,
                    features = PlatformFeatures.Full,
                    onBack = {},
                    removeFinished = {},
                )
            }
        }
        compose.onRoot().captureRoboImage(screenshotPath(name), roborazziOptions = SCREENSHOT_OPTIONS)
    }
}
