package com.chapterplayer.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import com.chapterplayer.data.AppInfo
import com.chapterplayer.data.update.UpdateController
import com.chapterplayer.data.update.UpdateState
import com.chapterplayer.di.DebuggableQualifier
import com.chapterplayer.domain.update.AvailableUpdate
import com.chapterplayer.domain.whatsnew.parseChangelog
import com.chapterplayer.ui.components.LocalPlatformFeatures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * Checks for a newer release whenever the app comes to the front (see [UpdateController]) and shows the "update available"
 * pop-up: Update now downloads and installs (Android asks to confirm), Skip leaves that version alone, Later asks again
 * the next time the app opens. While a download or install runs, a progress box stays up.
 */
@Composable
fun UpdatePrompt(
    controller: UpdateController = koinInject(),
    appInfo: AppInfo = koinInject(),
    debuggable: Boolean = koinInject(DebuggableQualifier),
) {
    // A debug build is installed by the developer from the source, never from the releases: no check there.
    if (debuggable || !LocalPlatformFeatures.current.appUpdates) return
    val scope = rememberCoroutineScope()
    LifecycleStartEffect(Unit) {
        controller.appVisible = true
        scope.launch {
            try {
                controller.checkIfDue()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // No update prompt is better than a failed start.
            }
        }
        onStopOrDispose { controller.appVisible = false }
    }
    var allowed by remember { mutableStateOf(controller.canInstall()) }
    LifecycleResumeEffect(Unit) {
        allowed = controller.canInstall()
        onPauseOrDispose { }
    }
    val shown by controller.dialog.collectAsState(initial = UpdateState.Idle)
    when (val s = shown) {
        is UpdateState.Available -> OfferDialog(s.update, appInfo.versionName, needsPermission = false, allowed, controller)
        is UpdateState.Ready -> OfferDialog(s.update, appInfo.versionName, s.needsPermission, allowed, controller)
        is UpdateState.Downloading -> ProgressDialog("Downloading ${s.update.version}… ${s.percent}%", s.percent)
        is UpdateState.Installing -> ProgressDialog("Installing ${s.update.version}…", null, onClose = controller::cancelInstall)
        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = controller::clearFailure,
            title = { Text("The update did not install") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = controller::clearFailure) { Text("OK") } },
        )
        else -> Unit
    }
}

@Composable
private fun OfferDialog(update: AvailableUpdate, installed: String, needsPermission: Boolean, allowed: Boolean, controller: UpdateController) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val notes = remember(update) { parseChangelog("## ${update.version}\n${update.notes}").firstOrNull()?.lines.orEmpty() }
    val mustAllow = needsPermission && !allowed
    AlertDialog(
        onDismissRequest = { controller.postpone(update) },
        title = { Text("ChapterPlayer ${update.version} is available") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text("You have $installed.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 12.dp))
                if (mustAllow) {
                    Text(
                        "To install, switch on Allow from this source for ChapterPlayer, then come back and tap Update now.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                NoteLines(notes)
            }
        },
        confirmButton = {
            Row(Modifier.fillMaxWidth()) {
                TextButton(onClick = { scope.launch { controller.skip(update) } }) { Text("Skip") }
                TextButton(onClick = { controller.postpone(update) }) { Text("Later") }
                TextButton(onClick = {
                    when {
                        update.apk == null -> {
                            try { uri.openUri(update.downloadUrl) } catch (e: Exception) { if (e is CancellationException) throw e }
                            controller.postpone(update)
                        }
                        mustAllow -> controller.openInstallPermission()
                        else -> controller.install(update)
                    }
                }) { Text(if (update.apk == null) "Download" else if (mustAllow) "Allow" else "Update now") }
            }
        },
    )
}

@Composable
private fun ProgressDialog(text: String, percent: Int?, onClose: (() -> Unit)? = null) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = { onClose?.let { TextButton(onClick = it) { Text("Close") } } },
        title = { Text("Updating ChapterPlayer") },
        text = {
            Column {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (percent != null) LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        },
    )
}
