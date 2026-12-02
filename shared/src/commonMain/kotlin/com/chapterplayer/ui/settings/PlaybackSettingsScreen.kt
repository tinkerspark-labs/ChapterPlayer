package com.chapterplayer.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chapterplayer.domain.playback.RewindOnResume
import com.chapterplayer.ui.components.LocalPlatformFeatures
import com.chapterplayer.domain.playback.SKIP_BACK_CHOICES_SEC
import com.chapterplayer.domain.playback.SKIP_FORWARD_CHOICES_SEC
import com.chapterplayer.domain.playback.VolumeBoost
import com.chapterplayer.ui.theme.AmberGold
import com.chapterplayer.ui.theme.SurfaceElevated
import com.chapterplayer.ui.theme.TextSecondary
import org.koin.compose.viewmodel.koinViewModel

/** Settings, Playback: how far the back and forward buttons jump, on every surface (player, notification, widgets, car, headset), and the rewind on resume. */
@Composable
fun PlaybackSettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = koinViewModel()) {
    val back by viewModel.skipBackSeconds.collectAsStateWithLifecycle()
    val forward by viewModel.skipForwardSeconds.collectAsStateWithLifecycle()
    val rewind by viewModel.rewindOnResume.collectAsStateWithLifecycle()
    val shake by viewModel.sleepShakeToExtend.collectAsStateWithLifecycle()
    val fade by viewModel.sleepFadeOut.collectAsStateWithLifecycle()
    val silence by viewModel.skipSilence.collectAsStateWithLifecycle()
    val boost by viewModel.volumeBoost.collectAsStateWithLifecycle()
    PlaybackSettingsContent(
        back, forward, viewModel::setSkipBackSeconds, viewModel::setSkipForwardSeconds, onBack,
        rewind = rewind, onSelectRewind = viewModel::setRewindOnResume,
        shakeToExtend = shake, onShakeToExtend = viewModel::setSleepShakeToExtend,
        fadeOut = fade, onFadeOut = viewModel::setSleepFadeOut,
        skipSilence = silence, onSkipSilence = viewModel::setSkipSilence,
        volumeBoost = boost, onSelectVolumeBoost = viewModel::setVolumeBoost,
        showListeningOptions = LocalPlatformFeatures.current.listeningOptions,
    )
}

/** The page's body, apart from the view model so a screenshot test can draw it. */
@Composable
internal fun PlaybackSettingsContent(
    backSec: Int,
    forwardSec: Int,
    onSelectBack: (Int) -> Unit,
    onSelectForward: (Int) -> Unit,
    onNavigateUp: () -> Unit,
    rewind: RewindOnResume = RewindOnResume.NORMAL,
    onSelectRewind: (RewindOnResume) -> Unit = {},
    shakeToExtend: Boolean = true,
    onShakeToExtend: (Boolean) -> Unit = {},
    fadeOut: Boolean = true,
    onFadeOut: (Boolean) -> Unit = {},
    skipSilence: Boolean = false,
    onSkipSilence: (Boolean) -> Unit = {},
    volumeBoost: VolumeBoost = VolumeBoost.OFF,
    onSelectVolumeBoost: (VolumeBoost) -> Unit = {},
    showListeningOptions: Boolean = true,
) {
    SettingsPage(title = "Playback", onBack = onNavigateUp) {
        SectionTitle("Skip back")
        SecondsChoiceCard(SKIP_BACK_CHOICES_SEC, backSec, onSelectBack)
        Spacer(Modifier.height(16.dp))
        SectionTitle("Skip forward")
        SecondsChoiceCard(SKIP_FORWARD_CHOICES_SEC, forwardSec, onSelectForward)
        Text(
            "Used by the player, the notification, the widgets, the car and the headset buttons.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier.padding(top = 8.dp, start = 8.dp)
        )
        if (showListeningOptions) {
            Spacer(Modifier.height(16.dp))
            SectionTitle("Rewind when you resume")
            ChoiceCard(RewindOnResume.entries, rewind, ::rewindLabel, onSelectRewind)
            Text(
                "Steps back a little when you press Play after a pause, so you hear the last words again. The longer the pause, the further it goes.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.padding(top = 8.dp, start = 8.dp)
            )
            Spacer(Modifier.height(16.dp))
            SectionTitle("Sleep timer")
            SwitchCard(
                title = "Shake to add 10 minutes",
                description = "In the timer's last minute, or the minute after it ends, shake the phone to keep listening.",
                checked = shakeToExtend,
                onChange = onShakeToExtend,
            )
            Spacer(Modifier.height(8.dp))
            SwitchCard(
                title = "Fade out",
                description = "Let the volume fall over the last 20 seconds before the timer ends.",
                checked = fadeOut,
                onChange = onFadeOut,
            )
            Spacer(Modifier.height(16.dp))
            SectionTitle("Sound")
            SwitchCard(
                title = "Skip silence",
                description = "Cut the long pauses in a recording, so a book plays a little shorter.",
                checked = skipSilence,
                onChange = onSkipSilence,
            )
            Spacer(Modifier.height(8.dp))
            SectionTitle("Volume boost")
            ChoiceCard(VolumeBoost.entries, volumeBoost, { it.label }, onSelectVolumeBoost)
            Text(
                "Plays louder than the file, which helps quiet recordings in a noisy car. Loud passages can distort.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.padding(top = 8.dp, start = 8.dp)
            )
        }
    }
}

private fun rewindLabel(level: RewindOnResume): String = when (level) {
    RewindOnResume.OFF -> "Off"
    RewindOnResume.NORMAL -> "Normal (5, 10 or 20 seconds)"
    RewindOnResume.LONG -> "Long (10, 20 or 40 seconds)"
}

/** One radio row per length, e.g. "15 seconds". */
@Composable
private fun SecondsChoiceCard(choices: List<Int>, selected: Int, onSelect: (Int) -> Unit) =
    ChoiceCard(choices, selected, { "$it seconds" }, onSelect)

/** A card with one radio row per choice; the whole row selects it. */
@Composable
private fun <T> ChoiceCard(choices: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceElevated), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.selectableGroup()) {
            choices.forEach { choice ->
                val isSelected = choice == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(choice) })
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = isSelected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = AmberGold))
                    Text(
                        text = label(choice),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else TextSecondary,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                }
            }
        }
    }
}
