package com.chapterplayer.ui.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chapterplayer.domain.downloads.reviewSelectedText
import com.chapterplayer.ui.components.EmptyState
import com.chapterplayer.ui.components.isLargeText
import com.chapterplayer.ui.theme.AmberGold
import com.chapterplayer.ui.theme.BackgroundDeep
import com.chapterplayer.ui.theme.TextSecondary
import kotlinx.coroutines.flow.filterNotNull
import org.koin.compose.viewmodel.koinViewModel

/** Shown above the list of books whose downloads can go. */
internal const val FINISHED_DOWNLOADS_INFO =
    "Downloads of books you have finished, the one played longest ago first. The book in the player and the next book in Up next " +
        "are kept. The books stay on their servers and in your library; only the files on this phone are deleted."

/**
 * Remove finished downloads, one book at a time: the books whose downloads the rule recommends to remove, each ticked, so the
 * person can untick some and remove the rest. The result shows in a snackbar.
 */
@Composable
fun FinishedDownloadsScreen(onBack: () -> Unit, viewModel: FinishedDownloadsViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel, snackbar) {
        viewModel.message.filterNotNull().collect { text ->
            viewModel.onMessageShown()
            snackbar.showSnackbar(text)
        }
    }
    FinishedDownloadsContent(
        state = state,
        snackbar = snackbar,
        onBack = onBack,
        onToggle = viewModel::onToggle,
        onSelectAll = viewModel::onSelectAll,
        onSelectNone = viewModel::onSelectNone,
        // The books ticked on the screen now, so what is removed is what the button's label says.
        onRemove = { viewModel.onRemoveSelected(state.rows.filter { it.selected }.map { it.key }.toSet()) },
    )
}

/** The page, apart from the view model so a screenshot test can draw it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FinishedDownloadsContent(
    state: FinishedDownloadsUi,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onToggle: (String) -> Unit,
    onSelectAll: () -> Unit,
    onSelectNone: () -> Unit,
    onRemove: () -> Unit,
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Finished downloads", style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextSecondary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BackgroundDeep)
            )
        },
        bottomBar = {
            if (state.rows.isNotEmpty()) {
                Surface(color = BackgroundDeep) {
                    Button(
                        onClick = onRemove,
                        enabled = state.selectedCount > 0 && !state.removing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(if (state.removing) "Removing…" else state.removeLabel)
                    }
                }
            }
        }
    ) { innerPadding ->
        if (state.rows.isEmpty()) {
            EmptyState(
                icon = Icons.Default.DeleteSweep,
                message = "Nothing to remove. Downloads of books you have finished show up here.",
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            )
        } else {
            val all = state.selectedCount == state.rows.size
            // With large text the size goes under the title instead of beside it, so the title and details keep their width.
            val large = isLargeText()
            LazyColumn(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                item {
                    Text(
                        text = FINISHED_DOWNLOADS_INFO,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = reviewSelectedText(state.selectedCount, state.rows.size),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = if (all) onSelectNone else onSelectAll) {
                            Text(if (all) "Select none" else "Select all", color = AmberGold)
                        }
                    }
                }
                items(state.rows, key = { it.key }) { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 64.dp)
                            .toggleable(value = row.selected, role = Role.Checkbox, onValueChange = { onToggle(row.key) })
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = row.selected,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = AmberGold,
                                checkmarkColor = MaterialTheme.colorScheme.background,
                                uncheckedColor = TextSecondary,
                            )
                        )
                        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(
                                text = row.title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = if (large) 4 else 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (row.details.isNotEmpty()) {
                                Text(
                                    text = row.details,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = if (large) 4 else 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (large) Text(text = row.size, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                        }
                        if (!large) Text(text = row.size, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                }
            }
        }
    }
}
