package com.foreverjukebox.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import com.foreverjukebox.app.R
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/**
 * Configures and tracks an audio export. Mirrors the web app's export dialog:
 * output duration in seconds (5 s to 2 h) defaulting to the track's length,
 * with the current tuning, deleted branches, and audio mode baked in. A Wub
 * Machine remix and an autocanonizer canon export whole, so their dialogs have
 * no duration to set.
 */
@Composable
fun ExportDialog(
    export: ExportUiState,
    trackDurationSeconds: Double?,
    audioMode: JukeboxAudioMode,
    audioModeIntensity: Int,
    onStart: (Int) -> Unit,
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit,
    playMode: PlaybackMode = PlaybackMode.Jukebox
) {
    val exportsWhole = playMode != PlaybackMode.Jukebox
    var durationText by rememberSaveable {
        mutableStateOf(defaultExportDurationSeconds(trackDurationSeconds).toString())
    }
    val parsedSeconds = durationText.trim().toIntOrNull()
    val isDurationValid = exportsWhole || (
        parsedSeconds != null &&
            parsedSeconds in EXPORT_MIN_DURATION_SECONDS..EXPORT_MAX_DURATION_SECONDS
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(exportDialogTitle(playMode))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (export.isExporting) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            stringResource(R.string.export_progress, export.progressPercent),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        stringResource(R.string.export_keeps_running),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (exportsWhole) {
                    Text(
                        if (playMode == PlaybackMode.WubMachine) {
                            stringResource(R.string.export_whole_remix_note)
                        } else {
                            stringResource(
                                R.string.export_canon_note,
                                stringResource(R.string.playback_finish_track)
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        stringResource(R.string.export_saves_m4a),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    OutlinedTextField(
                        value = durationText,
                        onValueChange = { durationText = it },
                        label = { Text(stringResource(R.string.export_duration_seconds)) },
                        supportingText = {
                            Text(
                                if (isDurationValid && parsedSeconds != null) {
                                    formatDuration(parsedSeconds.toDouble())
                                } else {
                                    stringResource(
                                        R.string.export_duration_range,
                                        EXPORT_MIN_DURATION_SECONDS,
                                        EXPORT_MAX_DURATION_SECONDS
                                    )
                                }
                            )
                        },
                        isError = !isDurationValid,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        exportContentsSummary(audioMode, audioModeIntensity).resolve(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        stringResource(R.string.export_saves_m4a),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            if (export.isExporting) {
                SmallPillButton(stringResource(R.string.export_cancel), onCancelExport)
            } else {
                SmallPillButton(
                    label = stringResource(R.string.export_action),
                    enabled = isDurationValid,
                    onClick = {
                        if (exportsWhole) {
                            onStart(defaultExportDurationSeconds(trackDurationSeconds))
                        } else {
                            parsedSeconds?.let(onStart)
                        }
                    }
                )
            }
        },
        dismissButton = {
            SmallPillButton(stringResource(R.string.common_close), onDismiss)
        }
    )
}

@StringRes
private fun exportDialogTitle(playMode: PlaybackMode): Int = when (playMode) {
    PlaybackMode.Jukebox -> R.string.export_title
    PlaybackMode.Autocanonizer -> R.string.export_title_autocanonizer
    PlaybackMode.WubMachine -> R.string.export_title_wub_machine
}

internal fun exportContentsSummary(audioMode: JukeboxAudioMode, intensity: Int): UiText {
    val mode = UiText.Res(audioMode.label)
    return when {
        audioMode == JukeboxAudioMode.Off -> UiText.Res(R.string.export_note)
        audioMode.supportsIntensity && intensity != AudioModeIntensity.DEFAULT ->
            UiText.Res(R.string.export_note_mode_intensity, mode, intensity)
        else -> UiText.Res(R.string.export_note_mode, mode)
    }
}
