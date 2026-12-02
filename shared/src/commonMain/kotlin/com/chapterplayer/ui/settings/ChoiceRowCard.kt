package com.chapterplayer.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chapterplayer.ui.components.isLargeText
import com.chapterplayer.ui.theme.AmberGold
import com.chapterplayer.ui.theme.SurfaceElevated
import com.chapterplayer.ui.theme.TextSecondary

/** One line of a [ChoiceRowCard]'s dialog: [label] with an optional [detail] under it; [indented] sets a server under its type. */
internal data class ChoiceLine<out T>(val value: T, val label: String, val detail: String? = null, val indented: Boolean = false)

/**
 * A choice of one value as a single row: the [title] on the left, the choice in effect (amber) and a chevron on the right.
 * A tap opens a dialog of radio lines, with [note] above them. A [supporting] line sits under the title, a [warning] under that
 * in the error colour. With fewer than two [choices] there is nothing to choose: the row only shows the value, with no chevron.
 * [selectedLabel] is the value shown when [selected] is none of the choices (a saved value the list no longer offers).
 * Pages with several choices use this so they stay short.
 */
@Composable
internal fun <T> ChoiceRowCard(
    title: String,
    choices: List<ChoiceLine<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
    supporting: String? = null,
    warning: String? = null,
    selectedLabel: String? = null,
) {
    var choosing by remember { mutableStateOf(false) }
    val current = choices.firstOrNull { it.value == selected }
    // With large text the value beside the title would leave the title a few letters wide and break words: it goes under it.
    val stacked = isLargeText()
    val value = current?.label ?: selectedLabel.orEmpty()
    val choosable = choices.size > 1
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceElevated), modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clickable(enabled = choosable, onClickLabel = "Change $title", role = Role.Button) { choosing = true }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                if (stacked && value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium, color = AmberGold)
                supporting?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = TextSecondary) }
                warning?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
            if (!stacked) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AmberGold,
                    textAlign = TextAlign.End,
                    modifier = Modifier.padding(start = 12.dp).widthIn(max = 150.dp)
                )
            }
            if (choosable) Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextSecondary)
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            containerColor = SurfaceElevated,
            title = { Text(title) },
            text = {
                Column(modifier = Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                    note?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                    choices.forEach { line ->
                        RadioLine(
                            label = line.label,
                            detail = line.detail,
                            selected = line.value == selected,
                            indent = if (line.indented) 24.dp else 0.dp,
                            onClick = {
                                onSelect(line.value)
                                choosing = false
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosing = false }) { Text("Close", color = TextSecondary) }
            }
        )
    }
}

/** A radio button with its [label] (and [detail] under it); the whole line selects. */
@Composable
internal fun RadioLine(label: String, detail: String?, selected: Boolean, onClick: () -> Unit, indent: Dp = 0.dp) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(start = 16.dp + indent, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = AmberGold))
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) MaterialTheme.colorScheme.onSurface else TextSecondary
            )
            if (detail != null) {
                Text(text = detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        }
    }
}
