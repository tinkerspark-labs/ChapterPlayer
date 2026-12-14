package com.chapterplayer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import com.chapterplayer.ui.components.rememberBackupFilePicker
import com.chapterplayer.data.backup.MIN_BACKUP_PASSWORD
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chapterplayer.ui.components.LocalTextClipboard
import com.chapterplayer.ui.components.LocalTextSharer
import com.chapterplayer.ui.theme.AmberGold
import com.chapterplayer.ui.theme.TextSecondary
import org.koin.compose.viewmodel.koinViewModel

internal const val BACKUP_TITLE = "ChapterPlayer backup"

/** Settings, Back up and restore: share a backup text, and paste one to put it back. */
@Composable
fun BackupSettingsScreen(onBack: () -> Unit, viewModel: BackupViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sharer = LocalTextSharer.current
    val clipboard = LocalTextClipboard.current
    var copied by remember { mutableStateOf(false) }
    var choosingPassword by remember { mutableStateOf(false) }
    val picker = rememberBackupFilePicker(onCreated = viewModel::fileCreated, onOpened = viewModel::fileOpened)
    LaunchedEffect(state.createFile) {
        val name = state.createFile ?: return@LaunchedEffect
        viewModel.createFileAsked()
        picker?.create(name)
    }
    BackupSettingsContent(
        state = state,
        copiedNote = copied,
        onExport = {
            copied = false
            viewModel.export { text ->
                if (sharer != null) sharer.share(BACKUP_TITLE, text) else { clipboard.copy(text); copied = true }
            }
        },
        onRestore = viewModel::restore,
        onPasteOpened = viewModel::messageShown,
        onBack = onBack,
        onSaveFile = picker?.let { { viewModel.messageShown(); choosingPassword = true } },
        onOpenFile = picker?.let { p -> { viewModel.messageShown(); p.open() } },
    )
    if (choosingPassword) {
        PasswordDialog(
            title = "Lock the backup",
            confirm = true,
            action = "Save",
            onDismiss = { choosingPassword = false },
            onDone = { choosingPassword = false; viewModel.saveFile(it) },
        )
    }
    if (state.askRestorePassword) {
        PasswordDialog(
            title = "Backup password",
            confirm = false,
            action = "Restore",
            onDismiss = viewModel::restoreCancelled,
            onDone = viewModel::restoreFile,
        )
    }
}

/** The page's body, apart from the view model so a screenshot test can draw it. */
@Composable
internal fun BackupSettingsContent(
    state: BackupUiState,
    copiedNote: Boolean,
    onExport: () -> Unit,
    onRestore: (String) -> Unit,
    onPasteOpened: () -> Unit,
    onBack: () -> Unit,
    /** Null where there is no file backup. */
    onSaveFile: (() -> Unit)? = null,
    onOpenFile: (() -> Unit)? = null,
) {
    var pasting by remember { mutableStateOf(false) }
    SettingsPage(title = "Back up and restore", onBack = onBack) {
        if (onSaveFile != null && onOpenFile != null) {
            SectionTitle("Full backup")
            Text(
                "A file with your servers and sign-ins, listening history, bookmarks, favourites and settings, locked " +
                    "with a password you choose. Without that password it cannot be opened. Downloads are not in it. " +
                    "Restore it before you add any server.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onSaveFile,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AmberGold, contentColor = MaterialTheme.colorScheme.onPrimary),
            ) { Text("Save backup file") }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onOpenFile,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text("Restore from file") }
            if (state.aboutFile) Result(state.message)
            Spacer(Modifier.height(24.dp))
        }
        SectionTitle("Text backup")
        Text(
            "Makes a text with your favourites, Up next, corrections to merged books and these settings: theme, font, " +
                "layout, speed, skip lengths and a few more (not the Wi-Fi only and Android Auto choices, which belong to the phone). Books are named by server address and id. It holds no " +
                "passwords or tokens, but your server addresses and book titles are in it: keep it to yourself.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onExport,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AmberGold, contentColor = MaterialTheme.colorScheme.onPrimary),
        ) { Text("Share a backup") }
        if (copiedNote) {
            Text(
                "Backup copied. Paste it where you want to keep it.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        Spacer(Modifier.height(24.dp))
        SectionTitle("Restore")
        Text(
            "Paste a backup made by ChapterPlayer. New favourites and Up next entries are added to yours; corrections " +
                "and settings in the backup replace the same ones here. Add your servers and let them sync first, so " +
                "the books can be found.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = { onPasteOpened(); pasting = true },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) { Text("Paste a backup") }
        if (!state.aboutFile) Result(state.message)
    }
    if (pasting) PasteDialog(onDismiss = { pasting = false }, onRestore = { text -> pasting = false; onRestore(text) })
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onRestore: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste a backup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Backup text") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onRestore(text) }, enabled = text.isNotBlank()) { Text("Restore") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Result(message: String?) {
    message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 16.dp)) }
}

/** Asks for the backup password; [confirm] asks twice and holds it to the minimum length. */
@Composable
private fun PasswordDialog(
    title: String,
    confirm: Boolean,
    action: String,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val ready = if (confirm) first.length >= MIN_BACKUP_PASSWORD && first == second else first.isNotEmpty()

    @Composable
    fun field(value: String, onChange: (String) -> Unit, label: String) = OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                field(first, { first = it }, "Password")
                if (confirm) {
                    field(second, { second = it }, "Password again")
                    Text(
                        "At least $MIN_BACKUP_PASSWORD characters. It is not stored: if you forget it, the file is useless.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(first) }, enabled = ready) { Text(action) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
