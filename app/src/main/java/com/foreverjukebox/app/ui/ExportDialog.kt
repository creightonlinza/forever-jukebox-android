package com.foreverjukebox.app.ui

import androidx.compose.foundation.layout.Arrangement
import com.foreverjukebox.app.R
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
 * Machine remix exports whole, so its dialog has no duration to set.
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
    val isRemix = playMode == PlaybackMode.WubMachine
    var durationText by rememberSaveable {
        mutableStateOf(defaultExportDurationSeconds(trackDurationSeconds).toString())
    }
    val parsedSeconds = durationText.trim().toIntOrNull()
    val isDurationValid = isRemix || (
        parsedSeconds != null &&
            parsedSeconds in EXPORT_MIN_DURATION_SECONDS..EXPORT_MAX_DURATION_SECONDS
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isRemix) R.string.export_title_wub_machine else R.string.export_title)) },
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
                } else if (isRemix) {
                    Text(
                        stringResource(R.string.export_whole_remix_note),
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
            CompactTouchTarget {
                if (export.isExporting) {
                    Button(
                        onClick = onCancelExport,
                        colors = pillButtonColors(),
                        border = pillButtonBorder(),
                        shape = PillShape,
                        contentPadding = SmallButtonPadding,
                        modifier = Modifier.heightIn(min = SmallButtonHeight)
                    ) {
                        Text(stringResource(R.string.export_cancel), style = MaterialTheme.typography.labelSmall)
                    }
                } else {
                    Button(
                        onClick = {
                            if (isRemix) {
                                onStart(defaultExportDurationSeconds(trackDurationSeconds))
                            } else {
                                parsedSeconds?.let(onStart)
                            }
                        },
                        enabled = isDurationValid,
                        colors = pillButtonColors(),
                        border = pillButtonBorder(),
                        shape = PillShape,
                        contentPadding = SmallButtonPadding,
                        modifier = Modifier.heightIn(min = SmallButtonHeight)
                    ) {
                        Text(stringResource(R.string.export_action), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        dismissButton = {
            CompactTouchTarget {
                Button(
                    onClick = onDismiss,
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_close), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    )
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
