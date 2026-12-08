package com.chapterplayer.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.chapterplayer.domain.whatsnew.ReleaseNotes
import com.chapterplayer.domain.whatsnew.parseChangelog
import com.chapterplayer.resources.Res
import com.chapterplayer.ui.theme.SurfaceElevated
import com.chapterplayer.ui.theme.TextSecondary
import kotlinx.coroutines.CancellationException

/** Settings, About, Version history: every release in the bundled `CHANGELOG.md`, newest first; tap one to open or close it. */
@Composable
fun VersionHistoryScreen(onBack: () -> Unit) {
    var releases by remember { mutableStateOf<List<ReleaseNotes>?>(null) }
    LaunchedEffect(Unit) {
        releases = try {
            parseChangelog(Res.readBytes("files/CHANGELOG.md").decodeToString())
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            emptyList()
        }
    }
    SettingsPage(title = "Version history", onBack = onBack) {
        val list = releases
        if (list != null && list.isEmpty()) {
            Text("The version history could not be loaded.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        list?.forEachIndexed { index, notes -> ReleaseCard(notes, startOpen = index == 0) }
    }
}

@Composable
private fun ReleaseCard(notes: ReleaseNotes, startOpen: Boolean) {
    var open by rememberSaveable(notes.version) { mutableStateOf(startOpen) }
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceElevated), modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Open" else "Closed" }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(notes.version, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            notes.date?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = TextSecondary) }
            if (open) NoteLines(notes.lines) else Text("Tap to read what changed", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
    }
}
