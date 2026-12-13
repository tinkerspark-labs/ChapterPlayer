package com.chapterplayer.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.chapterplayer.data.AppInfo
import com.chapterplayer.data.update.UpdateController
import com.chapterplayer.di.DebuggableQualifier
import com.chapterplayer.domain.whatsnew.parseChangelog
import com.chapterplayer.ui.components.LocalPlatformFeatures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * Checks for a newer release when the app opens (at most once a day, see [UpdateController]) and shows the "update
 * available" dialog, also when Settings, About asks. Download opens the APK link in the browser; Later remembers the version.
 */
@Composable
fun UpdatePrompt(
    controller: UpdateController = koinInject(),
    appInfo: AppInfo = koinInject(),
    debuggable: Boolean = koinInject(DebuggableQualifier),
) {
    // A debug build is installed by the developer from the source, never from the releases: no check there.
    if (debuggable || !LocalPlatformFeatures.current.appUpdates) return
    LaunchedEffect(Unit) {
        try {
            controller.checkIfDue()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // No update prompt is better than a failed start.
        }
    }
    val update by controller.available.collectAsState()
    val shown = update ?: return
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val notes = remember(shown) { parseChangelog("## ${shown.version}\n${shown.notes}").firstOrNull()?.lines.orEmpty() }
    AlertDialog(
        onDismissRequest = { scope.launch { controller.dismiss() } },
        title = { Text("Version ${shown.version} is available") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "You have ${appInfo.versionName}. Download opens the file in your browser; tap it there to install over this one.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                NoteLines(notes)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                try { uri.openUri(shown.downloadUrl) } catch (e: Exception) { if (e is CancellationException) throw e }
                scope.launch { controller.dismiss() }
            }) { Text("Download") }
        },
        dismissButton = { TextButton(onClick = { scope.launch { controller.dismiss() } }) { Text("Later") } },
    )
}
