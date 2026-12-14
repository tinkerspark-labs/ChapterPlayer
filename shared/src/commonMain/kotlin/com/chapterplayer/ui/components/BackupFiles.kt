package com.chapterplayer.ui.components

import androidx.compose.runtime.Composable

/** A file the person picked for a backup. */
interface BackupDocument {
    /** The whole file as text; null when it cannot be read or is far too big to be a backup. */
    suspend fun read(): String?
    suspend fun write(text: String): Boolean
}

/** The system's "save as" and "open" file pickers. */
interface BackupFilePicker {
    fun create(suggestedName: String)
    fun open()
}

/** Null where the platform has no file backup (iOS for now). The callbacks get null when the person backs out. */
@Composable
expect fun rememberBackupFilePicker(
    onCreated: (BackupDocument?) -> Unit,
    onOpened: (BackupDocument?) -> Unit,
): BackupFilePicker?
