package com.chapterplayer.ui.components

import androidx.compose.runtime.Composable

@Composable
actual fun rememberBackupFilePicker(
    onCreated: (BackupDocument?) -> Unit,
    onOpened: (BackupDocument?) -> Unit,
): BackupFilePicker? = null
