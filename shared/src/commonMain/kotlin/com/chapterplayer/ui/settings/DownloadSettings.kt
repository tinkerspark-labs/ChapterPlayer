package com.chapterplayer.ui.settings

import androidx.compose.runtime.Composable
import com.chapterplayer.domain.browse.SourceChoice
import com.chapterplayer.domain.downloads.STORAGE_LIMIT_OPTIONS
import com.chapterplayer.domain.downloads.storageLimitLabel
import com.chapterplayer.domain.settings.SourceChoiceCard

/** Settings, Downloads: where new downloads go, chosen in a dialog; each volume with its free space. */
@Composable
internal fun DownloadLocationCard(locations: DownloadLocationsUi, onSelect: (String) -> Unit) {
    ChoiceRowCard(
        title = "Download location",
        choices = locations.options.map { ChoiceLine(it.id, it.label, it.detail) },
        selected = locations.selectedId,
        onSelect = onSelect,
        note = "Only new downloads go here. Books already downloaded stay where they are.",
        supporting = locations.options.firstOrNull { it.id == locations.selectedId }?.detail,
    )
}

/** Settings, Downloads: the storage limit, chosen in a dialog. */
@Composable
internal fun StorageLimitCard(limitBytes: Long?, onSelect: (Long?) -> Unit) {
    ChoiceRowCard(
        title = "Storage limit",
        choices = STORAGE_LIMIT_OPTIONS.map { ChoiceLine(it, storageLimitLabel(it)) },
        selected = limitBytes,
        onSelect = onSelect,
        note = "A download that would go over the limit does not start.",
        // A saved size the list no longer offers still reads as itself.
        selectedLabel = storageLimitLabel(limitBytes),
    )
}

/**
 * Settings, Downloads and offline: one of the "Books on several servers" choices ("Download from", "Play from (when
 * not downloaded)"), chosen in a dialog of radio lines; a line for one server is indented under its type.
 */
@Composable
internal fun SourceChoiceCardView(card: SourceChoiceCard, onSelect: (SourceChoice) -> Unit) {
    // One line is always in effect (Ask at the least); the fallback only keeps the type non-null.
    val chosen = card.lines.firstOrNull { it.selected }?.choice ?: SourceChoice.Ask
    ChoiceRowCard(
        title = card.title,
        choices = card.lines.map { ChoiceLine(it.choice, it.label, it.detail, it.indented) },
        selected = chosen,
        onSelect = onSelect,
        note = card.note,
        // What a named choice does when it cannot be used; "Ask every time" needs no explanation under its own name.
        supporting = card.detail.takeIf { chosen != SourceChoice.Ask },
        warning = card.removedNote,
    )
}
