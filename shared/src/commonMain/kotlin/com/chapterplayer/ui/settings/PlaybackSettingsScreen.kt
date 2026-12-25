package com.chapterplayer.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chapterplayer.domain.playback.RewindOnResume
import com.chapterplayer.ui.components.LocalPlatformFeatures
import com.chapterplayer.domain.playback.SKIP_BACK_CHOICES_SEC
import com.chapterplayer.domain.playback.SKIP_FORWARD_CHOICES_SEC
import com.chapterplayer.domain.playback.Equaliser
import com.chapterplayer.domain.playback.LevelVolume
import com.chapterplayer.domain.playback.VolumeBoost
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
    val level by viewModel.levelVolume.collectAsStateWithLifecycle()
    val equaliser by viewModel.equaliser.collectAsStateWithLifecycle()
    PlaybackSettingsContent(
        back, forward, viewModel::setSkipBackSeconds, viewModel::setSkipForwardSeconds, onBack,
        rewind = rewind, onSelectRewind = viewModel::setRewindOnResume,
        shakeToExtend = shake, onShakeToExtend = viewModel::setSleepShakeToExtend,
        fadeOut = fade, onFadeOut = viewModel::setSleepFadeOut,
        skipSilence = silence, onSkipSilence = viewModel::setSkipSilence,
        volumeBoost = boost, onSelectVolumeBoost = viewModel::setVolumeBoost,
        showListeningOptions = LocalPlatformFeatures.current.listeningOptions,
        levelVolume = level, onSelectLevelVolume = viewModel::setLevelVolume,
        equaliser = equaliser, onSelectEqualiser = viewModel::setEqualiser,
        showSoundEffects = LocalPlatformFeatures.current.soundEffects,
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
    levelVolume: LevelVolume = LevelVolume.OFF,
    onSelectLevelVolume: (LevelVolume) -> Unit = {},
    equaliser: Equaliser = Equaliser.OFF,
    onSelectEqualiser: (Equaliser) -> Unit = {},
    showSoundEffects: Boolean = true,
) {
    SettingsPage(title = "Playback", onBack = onNavigateUp) {
        PlainChoiceRow("Skip back", SKIP_BACK_CHOICES_SEC, backSec, { "$it seconds" }, onSelectBack)
        Spacer(Modifier.height(8.dp))
        PlainChoiceRow("Skip forward", SKIP_FORWARD_CHOICES_SEC, forwardSec, { "$it seconds" }, onSelectForward)
        Text(
            "Used by the player, the notification, the widgets, the car and the headset buttons.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier.padding(top = 8.dp, start = 8.dp)
        )
        if (showListeningOptions) {
            Spacer(Modifier.height(16.dp))
            PlainChoiceRow(
                "Rewind when you resume", RewindOnResume.entries, rewind, ::rewindLabel, onSelectRewind,
                note = "Steps back a little when you press Play after a pause, so you hear the last words again. " +
                    "The longer the pause, the further it goes.",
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
            if (showSoundEffects) {
                Spacer(Modifier.height(8.dp))
                PlainChoiceRow(
                    "Level volume", LevelVolume.entries, levelVolume, { it.label }, onSelectLevelVolume,
                    note = "Brings quiet speech and loud passages closer together.",
                )
                Spacer(Modifier.height(8.dp))
                PlainChoiceRow("Equaliser", Equaliser.entries, equaliser, { it.label }, onSelectEqualiser)
            }
            Spacer(Modifier.height(8.dp))
            PlainChoiceRow(
                "Volume boost", VolumeBoost.entries, volumeBoost, { it.label }, onSelectVolumeBoost,
                note = "Plays louder than the file, which helps quiet recordings in a noisy car. Loud passages can distort.",
            )
        }
    }
}

private fun rewindLabel(level: RewindOnResume): String = when (level) {
    RewindOnResume.OFF -> "Off"
    RewindOnResume.NORMAL -> "Normal (5, 10 or 20 seconds)"
    RewindOnResume.LONG -> "Long (10, 20 or 40 seconds)"
}

/** A [ChoiceRowCard] over plain values, each named by [label]. */
@Composable
private fun <T> PlainChoiceRow(
    title: String,
    choices: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    note: String? = null,
) = ChoiceRowCard(title, choices.map { ChoiceLine(it, label(it)) }, selected, onSelect, note = note)
