package com.chapterplayer.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chapterplayer.data.PlatformFeatures
import com.chapterplayer.data.downloads.DOWNLOADS_NOT_ON_IOS_TEXT
import com.chapterplayer.domain.browse.SourceChoice
import com.chapterplayer.domain.downloads.AutoDownloadNext
import com.chapterplayer.domain.downloads.AutoRemoveFinished
import com.chapterplayer.domain.downloads.formatBytes
import com.chapterplayer.ui.components.LocalPlatformFeatures
import com.chapterplayer.ui.downloads.RemoveFinishedDownloadsCard
import com.chapterplayer.ui.theme.TextSecondary
import org.koin.compose.viewmodel.koinViewModel

/** What Settings, Downloads and offline shows: the view model's values, read once so the page can be drawn without it. */
internal data class DownloadsSettingsState(
    val downloadedOnly: Boolean = false,
    val wifiOnly: Boolean = true,
    val locations: DownloadLocationsUi = DownloadLocationsUi(),
    val storageLimit: Long? = null,
    val storageUsed: Long = 0L,
    val sourceChoices: SourceChoiceCards = SourceChoiceCards(),
    val mirrorProgress: Boolean = true,
    val crossSyncOnAdd: Boolean = false,
    val autoNext: AutoDownloadNext = AutoDownloadNext.OFF,
    val autoRemove: AutoRemoveFinished = AutoRemoveFinished.OFF,
)

/** What the page can change. */
internal class DownloadsSettingsActions(
    val onWifiOnly: (Boolean) -> Unit,
    val onDownloadedOnly: (Boolean) -> Unit,
    val onLocation: (String) -> Unit,
    val onStorageLimit: (Long?) -> Unit,
    val onAutoNext: (AutoDownloadNext) -> Unit,
    val onAutoRemove: (AutoRemoveFinished) -> Unit,
    val onDownloadFrom: (SourceChoice) -> Unit,
    val onPlayFrom: (SourceChoice) -> Unit,
    val onMirrorProgress: (Boolean) -> Unit,
    val onCrossSyncOnAdd: (Boolean) -> Unit,
)

/** Settings, Downloads and offline: the switches, where files go and how much, the automatic downloads and the several-servers choices. */
@Composable
fun DownloadsSettingsScreen(onBack: () -> Unit, onReviewFinished: () -> Unit, viewModel: SettingsViewModel = koinViewModel()) {
    val downloadedOnly by viewModel.downloadedOnly.collectAsStateWithLifecycle()
    val downloadWifiOnly by viewModel.downloadWifiOnly.collectAsStateWithLifecycle()
    val downloadLocations by viewModel.downloadLocations.collectAsStateWithLifecycle()
    val downloadStorageLimit by viewModel.downloadStorageLimit.collectAsStateWithLifecycle()
    val storageUsed by viewModel.downloadStorageUsed.collectAsStateWithLifecycle()
    val sourceChoices by viewModel.sourceChoiceCards.collectAsStateWithLifecycle()
    val mirrorProgress by viewModel.mirrorProgress.collectAsStateWithLifecycle()
    val crossSyncOnAdd by viewModel.crossSyncOnAdd.collectAsStateWithLifecycle()
    val autoNext by viewModel.autoDownloadNext.collectAsStateWithLifecycle()
    val autoRemove by viewModel.autoRemoveFinished.collectAsStateWithLifecycle()
    // A card may have been put in or taken out since the screen was last open.
    LaunchedEffect(Unit) { viewModel.refreshDownloadLocations() }

    DownloadsSettingsContent(
        state = DownloadsSettingsState(
            downloadedOnly = downloadedOnly,
            wifiOnly = downloadWifiOnly,
            locations = downloadLocations,
            storageLimit = downloadStorageLimit,
            storageUsed = storageUsed,
            sourceChoices = sourceChoices,
            mirrorProgress = mirrorProgress,
            crossSyncOnAdd = crossSyncOnAdd,
            autoNext = autoNext,
            autoRemove = autoRemove,
        ),
        actions = DownloadsSettingsActions(
            onWifiOnly = viewModel::setDownloadWifiOnly,
            onDownloadedOnly = viewModel::setDownloadedOnly,
            onLocation = viewModel::setDownloadLocation,
            onStorageLimit = viewModel::setDownloadStorageLimit,
            onAutoNext = viewModel::setAutoDownloadNext,
            onAutoRemove = viewModel::setAutoRemoveFinished,
            onDownloadFrom = viewModel::setDownloadSourceChoice,
            onPlayFrom = viewModel::setPlaySourceChoice,
            onMirrorProgress = viewModel::setMirrorProgress,
            onCrossSyncOnAdd = viewModel::setCrossSyncOnAdd,
        ),
        features = LocalPlatformFeatures.current,
        onBack = onBack,
        // Hidden unless a finished book has a download.
        removeFinished = { RemoveFinishedDownloadsCard(onReviewFinished, Modifier.padding(bottom = 16.dp)) },
    )
}

/** The page's body, apart from the view model so a screenshot test can draw it. [removeFinished] is the "Remove finished downloads" card. */
@Composable
internal fun DownloadsSettingsContent(
    state: DownloadsSettingsState,
    actions: DownloadsSettingsActions,
    features: PlatformFeatures,
    onBack: () -> Unit,
    removeFinished: @Composable () -> Unit,
) {
    SettingsPage(title = "Downloads and offline", onBack = onBack) {
        if (features.downloads) {
            DownloadOptions(state, actions, features.downloadLocation)
            AutomaticDownloads(state.autoNext, actions.onAutoNext, state.autoRemove, actions.onAutoRemove)
            removeFinished()
        } else {
            // A build without a downloader: only the several-servers choices below apply.
            SectionTitle("Downloads")
            Text(
                text = DOWNLOADS_NOT_ON_IOS_TEXT,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            Spacer(Modifier.height(16.dp))
        }

        SectionTitle("Books on several servers")
        // The choices only apply with two or more servers; "Download from" only where books can download.
        if (state.sourceChoices.apply) {
            if (features.downloads) {
                SourceChoiceCardView(state.sourceChoices.download, actions.onDownloadFrom)
                Spacer(Modifier.height(8.dp))
            }
            SourceChoiceCardView(state.sourceChoices.play, actions.onPlayFrom)
            Spacer(Modifier.height(8.dp))
        }
        SwitchCard(
            title = "Keep progress in sync between copies",
            description = "Listening to one copy moves the others to the same place, on this phone and on their servers.",
            checked = state.mirrorProgress,
            onChange = actions.onMirrorProgress
        )
        if (state.mirrorProgress) {
            Spacer(Modifier.height(8.dp))
            SwitchCard(
                title = "Sync listening when a server is added",
                description = "A new server's books take the newest place from any other copy, and the other copies take the new server's if it is newer. Changes the servers.",
                checked = state.crossSyncOnAdd,
                onChange = actions.onCrossSyncOnAdd
            )
        }
    }
}

/** "Automatic downloads": fetch the next books ahead, and remove finished books' downloads by themselves; both off until chosen. */
@Composable
internal fun AutomaticDownloads(
    next: AutoDownloadNext,
    onNext: (AutoDownloadNext) -> Unit,
    remove: AutoRemoveFinished,
    onRemove: (AutoRemoveFinished) -> Unit,
) {
    SectionTitle("Automatic downloads")
    ChoiceRowCard(
        title = "Download the next book",
        choices = AutoDownloadNext.entries.map { ChoiceLine(it, nextLabel(it)) },
        selected = next,
        onSelect = onNext,
        note = "While a book is nearly finished, the next one (from Up next, else the rest of its series) is downloaded. " +
            "It follows Wi-Fi only and the storage limit.",
    )
    Spacer(Modifier.height(8.dp))
    ChoiceRowCard(
        title = "Remove finished downloads",
        choices = AutoRemoveFinished.entries.map { ChoiceLine(it, removeLabel(it)) },
        selected = remove,
        onSelect = onRemove,
        note = "Removes the download of a finished book (the book stays in your library). " +
            "The book playing, the next one in Up next and your favourites are kept.",
    )
    Spacer(Modifier.height(16.dp))
}

private fun nextLabel(choice: AutoDownloadNext): String = when (choice) {
    AutoDownloadNext.OFF -> "Off"
    AutoDownloadNext.NEXT_1 -> "The next book"
    AutoDownloadNext.NEXT_2 -> "The next two books"
}

private fun removeLabel(choice: AutoRemoveFinished): String = when (choice) {
    AutoRemoveFinished.OFF -> "Off"
    AutoRemoveFinished.RIGHT_AWAY -> "As soon as it is finished"
    AutoRemoveFinished.AFTER_7_DAYS -> "A week after I last played it"
}

/** The switches, then where files go and how much: the parts that need a downloader. */
@Composable
private fun DownloadOptions(state: DownloadsSettingsState, actions: DownloadsSettingsActions, locationChoice: Boolean) {
    SectionTitle("Downloads")
    SwitchCard(
        title = "Download on Wi-Fi only",
        description = "Downloads wait for Wi-Fi. Turn off to use mobile data too.",
        checked = state.wifiOnly,
        onChange = actions.onWifiOnly
    )
    Spacer(Modifier.height(8.dp))
    SwitchCard(
        title = "Downloaded only",
        description = "Only downloaded books can play, even when online.",
        checked = state.downloadedOnly,
        onChange = actions.onDownloadedOnly
    )
    Spacer(Modifier.height(16.dp))

    SectionTitle("Storage")
    if (locationChoice) {
        DownloadLocationCard(state.locations, actions.onLocation)
        Spacer(Modifier.height(8.dp))
    }
    StorageLimitCard(state.storageLimit, actions.onStorageLimit)
    Text(
        text = storageLine(state.storageUsed, if (locationChoice) null else state.locations),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
    Spacer(Modifier.height(8.dp))
}

/**
 * "Used by downloads: 1.2 GB", followed by the free space of the one place downloads go when there is no location
 * choice to show it ([single], iOS): "Used by downloads: 1.2 GB · This iPhone: 20 GB free".
 */
internal fun storageLine(usedBytes: Long, single: DownloadLocationsUi?): String {
    val used = "Used by downloads: ${formatBytes(usedBytes)}"
    val place = single?.options?.firstOrNull() ?: return used
    return "$used · ${place.label}: ${place.detail}"
}
