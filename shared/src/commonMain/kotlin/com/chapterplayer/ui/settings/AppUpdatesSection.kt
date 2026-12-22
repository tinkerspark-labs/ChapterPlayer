package com.chapterplayer.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.chapterplayer.data.AppInfo
import com.chapterplayer.data.settings.AppSettings
import com.chapterplayer.data.update.UpdateController
import com.chapterplayer.data.update.UpdateState
import com.chapterplayer.domain.update.AvailableUpdate
import com.chapterplayer.domain.whatsnew.releaseVersion
import com.chapterplayer.ui.theme.SurfaceElevated
import com.chapterplayer.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** One line for the person about where the update stands; [installed] is the running version ("0.5.14"). */
internal fun updateStatusText(state: UpdateState, installed: String): String = when (state) {
    UpdateState.Idle -> ""
    UpdateState.Checking -> "Checking…"
    UpdateState.UpToDate -> "You're up to date (version $installed)."
    is UpdateState.Available -> "Version ${state.update.version} is available."
    is UpdateState.Downloading -> "Downloading ${state.update.version}… ${state.percent}%"
    is UpdateState.Ready ->
        if (state.needsPermission) "Version ${state.update.version} is downloaded. Allow installs from this app to continue."
        else "Version ${state.update.version} is downloaded and ready."
    is UpdateState.Installing -> "Installing ${state.update.version}…"
    is UpdateState.Failed -> state.message
}

/** The update the state is about, for the button; null while there is none to offer. */
internal fun updateOf(state: UpdateState): AvailableUpdate? = when (state) {
    is UpdateState.Available -> state.update
    is UpdateState.Ready -> state.update
    else -> null
}

/** Settings, About: the update status, one button, and the two switches. */
@Composable
internal fun AppUpdatesSection(
    controller: UpdateController = koinInject(),
    settings: AppSettings = koinInject(),
    appInfo: AppInfo = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val state by controller.state.collectAsState()
    val auto by settings.updateCheckEnabled.collectAsState(initial = true)
    val ahead by settings.updateDownloadInBackground.collectAsState(initial = false)
    var allowed by remember { mutableStateOf(controller.canInstall()) }
    LifecycleResumeEffect(Unit) {
        allowed = controller.canInstall()
        onPauseOrDispose { }
    }
    val installed = releaseVersion(appInfo.versionName)
    val update = updateOf(state)
    val working = state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Installing
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceElevated), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text("App updates", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "Asks the public ChapterPlayer releases page whether a newer version exists. Nothing about you or your phone is sent.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.padding(top = 4.dp),
            )
            val status = updateStatusText(state, installed)
            if (status.isNotEmpty()) {
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state is UpdateState.Failed) MaterialTheme.colorScheme.error else TextSecondary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            (state as? UpdateState.Downloading)?.let {
                LinearProgressIndicator(progress = { it.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            Button(
                enabled = !working,
                modifier = Modifier.padding(top = 12.dp),
                onClick = {
                    scope.launch {
                        when {
                            update == null -> controller.checkNow()
                            update.apk == null -> uri.openUri(update.downloadUrl)
                            (state as? UpdateState.Ready)?.needsPermission == true && !allowed -> controller.openInstallPermission()
                            else -> controller.install(update)
                        }
                    }
                },
            ) {
                Text(
                    when {
                        update == null -> "Check now"
                        update.apk == null -> "Open download page"
                        (state as? UpdateState.Ready)?.needsPermission == true && !allowed -> "Allow installs"
                        else -> "Install ${update.version}"
                    },
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    SwitchCard(
        title = "Check for updates automatically",
        description = "When the app opens and about twice a day in the background.",
        checked = auto,
        onChange = { scope.launch { settings.setUpdateCheckEnabled(it) } },
    )
    Spacer(Modifier.height(12.dp))
    SwitchCard(
        title = "Download app updates in the background",
        description = "So they're ready when you tap Update now. The app always asks before updating.",
        checked = ahead,
        onChange = { scope.launch { settings.setUpdateDownloadInBackground(it) } },
    )
}
