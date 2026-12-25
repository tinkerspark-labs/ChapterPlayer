package com.chapterplayer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.chapterplayer.ui.theme.AmberGold
import com.chapterplayer.ui.theme.SurfaceElevated

/**
 * The Cloudflare Access token: asked for when a server needs it, and in edit mode added, replaced or removed
 * ([canManage]) without signing in again.
 */
@Composable
internal fun AccessTokenSection(
    prompt: AccessPrompt?,
    canManage: Boolean,
    saved: Boolean,
    onClientIdChanged: (String) -> Unit,
    onClientSecretChanged: (String) -> Unit,
    onSubmit: () -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
) {
    if (prompt == null && !canManage) return
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceElevated), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (canManage) "Cloudflare Access" else "This server is behind Cloudflare Access",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (prompt != null) {
                ChapterTextField(
                    value = prompt.clientId,
                    onValueChange = onClientIdChanged,
                    label = "Client ID",
                    placeholder = "",
                    imeAction = ImeAction.Next,
                )
                ChapterTextField(
                    value = prompt.clientSecret,
                    onValueChange = onClientSecretChanged,
                    label = "Client Secret",
                    placeholder = "",
                    isPassword = true,
                    imeAction = ImeAction.Done,
                    onImeAction = onSubmit,
                )
                prompt.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onSubmit) { Text("Connect", color = AmberGold) }
            } else {
                if (saved) {
                    Text(
                        "A token is saved",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                TextButton(onClick = onAdd) { Text(if (saved) "Replace token" else "Add token", color = AmberGold) }
                if (saved) TextButton(onClick = onRemove) { Text("Remove", color = AmberGold) }
            }
        }
    }
}
