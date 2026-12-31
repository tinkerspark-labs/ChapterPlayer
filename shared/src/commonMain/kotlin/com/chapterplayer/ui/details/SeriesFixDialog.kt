package com.chapterplayer.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
// A wildcard: ExposedDropdownMenu is an extension on Android and a member on iOS, so it cannot be imported by name.
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.chapterplayer.domain.browse.SeriesShelf
import com.chapterplayer.domain.browse.matchingSeries
import com.chapterplayer.domain.browse.seriesNames
import com.chapterplayer.domain.browse.seriesNumberHolder
import com.chapterplayer.domain.browse.validSeriesNumber
import com.chapterplayer.ui.theme.SurfaceElevated

/** "Series and number": what the book shows now, filled in; "Use the server's" only when there is a correction. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeriesFixDialog(
    series: String,
    number: String,
    corrected: Boolean,
    shelf: SeriesShelf,
    onMerge: (name: String, number: String, otherIds: List<String>) -> Unit,
    onSave: (name: String, number: String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(series) }
    var position by rememberSaveable { mutableStateOf(number) }
    var choosing by remember { mutableStateOf(false) }
    val current = shelf.current
    val names = remember(shelf) { current?.let { seriesNames(shelf.all, it) }.orEmpty() }
    val holder = remember(shelf, name, position) { current?.let { seriesNumberHolder(shelf.all, it, name, position) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceElevated,
        title = { Text("Series and number") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val offered = matchingSeries(names, name)
                ExposedDropdownMenuBox(expanded = choosing && offered.isNotEmpty(), onExpandedChange = { choosing = it }) {
                    OutlinedTextField(
                        name,
                        {
                            name = it
                            choosing = true
                        },
                        label = { Text("Series") }, singleLine = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(choosing) },
                        modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
                    )
                    ExposedDropdownMenu(expanded = choosing && offered.isNotEmpty(), onDismissRequest = { choosing = false }) {
                        offered.forEach { series ->
                            DropdownMenuItem(
                                text = { Text(series) },
                                onClick = {
                                    name = series
                                    choosing = false
                                },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    position, { position = it }, label = { Text("Number") }, singleLine = true,
                    isError = !validSeriesNumber(position),
                    supportingText = { Text("Like 3, 3.5 or 1-3") },
                    // Text, so a box set's "-" can be typed.
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                )
                holder?.let { other ->
                    Text(
                        "${position.trim()} is already \"${other.book.title}\" by ${other.book.author}. Change the number, or:",
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(
                        onClick = { onMerge(name, position, other.allSources.map { it.book.id }) },
                        enabled = validSeriesNumber(position),
                    ) { Text("Same book: merge them") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, position) }, enabled = name.isNotBlank() && validSeriesNumber(position)) { Text(if (holder == null) "Save" else "Keep both") }
        },
        dismissButton = {
            Row {
                if (corrected) TextButton(onClick = onReset) { Text("Use the server's") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
