package com.chapterplayer.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.semantics
import com.chapterplayer.domain.browse.BrowseSort
import com.chapterplayer.domain.browse.offeredSorts
import com.chapterplayer.ui.components.LocalPlatformFeatures
import com.chapterplayer.ui.theme.AmberGold
import com.chapterplayer.ui.theme.SurfaceElevated
import com.chapterplayer.ui.theme.TextSecondary

/** The words for each sort in the Sort menu. */
internal fun BrowseSort.label(): String = when (this) {
    BrowseSort.RECENTLY_ADDED -> "Recently added"
    BrowseSort.RECENTLY_PLAYED -> "Recently played"
    BrowseSort.TITLE -> "Title"
    BrowseSort.AUTHOR -> "Author"
    BrowseSort.LENGTH -> "Length"
    BrowseSort.RELEASE_DATE -> "Release year"
    BrowseSort.DOWNLOADED -> "Date downloaded"
}

/** Which way a sort runs, for a screen reader: "newest first" for the dates, "A to Z" for names, "longest first" for length. */
internal fun BrowseSort.order(reversed: Boolean): String = when (this) {
    BrowseSort.TITLE, BrowseSort.AUTHOR -> if (reversed) "Z to A" else "A to Z"
    BrowseSort.LENGTH -> if (reversed) "shortest first" else "longest first"
    BrowseSort.RECENTLY_ADDED, BrowseSort.RECENTLY_PLAYED, BrowseSort.RELEASE_DATE, BrowseSort.DOWNLOADED ->
        if (reversed) "oldest first" else "newest first"
}

/**
 * The Library's Sort button, next to Filter: a menu of the sorts (a tick on the one in use) and "Reverse order". The icon is
 * amber while the order is not the default (recently added, newest first).
 */
@Composable
fun SortAction(
    sort: BrowseSort,
    reversed: Boolean,
    onSortSelected: (BrowseSort) -> Unit,
    onReverse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    // Date downloaded only where books can be downloaded (iOS for now has no downloads).
    val sorts = offeredSorts(LocalPlatformFeatures.current.downloads)
    val changed = sort != BrowseSort.RECENTLY_ADDED || reversed
    Box(modifier) {
        IconButton(onClick = { open = true }) {
            Icon(
                Icons.AutoMirrored.Filled.Sort,
                contentDescription = "Sort, ${sort.label()}, ${sort.order(reversed)}",
                tint = if (changed) AmberGold else TextSecondary,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = SurfaceElevated) {
            sorts.forEach { option ->
                val inUse = option == sort
                DropdownMenuItem(
                    text = { Text(option.label(), color = if (inUse) AmberGold else MaterialTheme.colorScheme.onSurface) },
                    trailingIcon = { if (inUse) Icon(Icons.Default.Check, contentDescription = null, tint = AmberGold) },
                    modifier = Modifier.semantics {
                        role = Role.RadioButton
                        selected = inUse
                    },
                    onClick = {
                        open = false
                        onSortSelected(option)
                    },
                )
            }
            HorizontalDivider(color = TextSecondary)
            DropdownMenuItem(
                text = { Text("Reverse order", color = if (reversed) AmberGold else MaterialTheme.colorScheme.onSurface) },
                trailingIcon = { if (reversed) Icon(Icons.Default.Check, contentDescription = null, tint = AmberGold) },
                modifier = Modifier.semantics {
                    role = Role.Checkbox
                    toggleableState = if (reversed) ToggleableState.On else ToggleableState.Off
                },
                onClick = {
                    open = false
                    onReverse()
                },
            )
        }
    }
}
