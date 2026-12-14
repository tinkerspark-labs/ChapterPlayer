package com.chapterplayer.ui.components

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_BACKUP_BYTES = 50 * 1024 * 1024

private class UriDocument(private val context: Context, private val uri: Uri) : BackupDocument {
    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (out.size() <= MAX_BACKUP_BYTES) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.takeIf { it.size() <= MAX_BACKUP_BYTES }?.toByteArray()?.decodeToString()
            }
        }.getOrNull()
    }

    override suspend fun write(text: String): Boolean = withContext(Dispatchers.IO) {
        // "wt" cuts off what was there when the person picked an existing file.
        runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.encodeToByteArray()) } != null
        }.getOrDefault(false)
    }
}

@Composable
actual fun rememberBackupFilePicker(
    onCreated: (BackupDocument?) -> Unit,
    onOpened: (BackupDocument?) -> Unit,
): BackupFilePicker? {
    val context = LocalContext.current.applicationContext
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        onCreated(uri?.let { UriDocument(context, it) })
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        onOpened(uri?.let { UriDocument(context, it) })
    }
    return object : BackupFilePicker {
        override fun create(suggestedName: String) = create.launch(suggestedName)
        override fun open() = open.launch(arrayOf("*/*"))
    }
}
