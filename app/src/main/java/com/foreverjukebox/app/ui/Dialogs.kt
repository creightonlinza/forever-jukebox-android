package com.foreverjukebox.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.AppMode

@Composable
fun FeedbackDialog(
    serverMode: Boolean,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit
) {
    // Saveable so typing survives activity recreation. Sending runs in the ViewModel, so
    // closing the dialog immediately never abandons an in-flight send.
    var feedback by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = {
                        onSubmit(feedback.trim())
                        onDismiss()
                    },
                    enabled = feedback.isNotBlank(),
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.feedback_send), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        dismissButton = {
            CompactTouchTarget {
                OutlinedButton(
                    onClick = onDismiss,
                    colors = pillOutlinedButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_cancel), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.feedback_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(
                        if (serverMode) R.string.feedback_description_server else R.string.feedback_description
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                OutlinedTextField(
                    value = feedback,
                    onValueChange = { feedback = it },
                    label = { Text(stringResource(R.string.feedback_placeholder)) },
                    textStyle = MaterialTheme.typography.bodySmall,
                    minLines = 4,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        keyboardType = KeyboardType.Text
                    ),
                    shape = SurfaceShape,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    )
}

internal data class SleepTimerDialogSelectionState(
    val appliedOption: SleepTimerOption,
    val pendingOption: SleepTimerOption
)

internal sealed interface SleepTimerDialogAction {
    data class SelectOption(val option: SleepTimerOption) : SleepTimerDialogAction
    data object Set : SleepTimerDialogAction
}

internal fun reduceSleepTimerDialogSelection(
    state: SleepTimerDialogSelectionState,
    action: SleepTimerDialogAction
): SleepTimerDialogSelectionState {
    return when (action) {
        is SleepTimerDialogAction.SelectOption -> state.copy(pendingOption = action.option)
        SleepTimerDialogAction.Set -> state.copy(appliedOption = state.pendingOption)
    }
}

@Composable
fun SleepTimerDialog(
    selectedOption: SleepTimerOption,
    remainingMs: Long,
    onDismiss: () -> Unit,
    onSelectOption: (SleepTimerOption) -> Unit
) {
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var selectionState by remember(selectedOption) {
        mutableStateOf(
            SleepTimerDialogSelectionState(
                appliedOption = selectedOption,
                pendingOption = selectedOption
            )
        )
    }
    val countdownText = if (remainingMs > 0L) {
        formatDuration(remainingMs.toDouble() / 1000.0)
    } else {
        stringResource(R.string.sleep_timer_off)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = {
                        val next = reduceSleepTimerDialogSelection(
                            state = selectionState,
                            action = SleepTimerDialogAction.Set
                        )
                        selectionState = next
                        onSelectOption(next.appliedOption)
                        onDismiss()
                    },
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_set), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        dismissButton = {
            CompactTouchTarget {
                OutlinedButton(
                    onClick = onDismiss,
                    colors = pillOutlinedButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_close), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.settings_sleep_timer)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.sleep_timer_current_countdown, countdownText))
                Text(stringResource(R.string.sleep_timer_select_length))
                Box {
                    OutlinedButton(
                        onClick = { showOptions = true },
                        colors = pillOutlinedButtonColors(),
                        border = pillButtonBorder(),
                        shape = PillShape,
                        contentPadding = SmallButtonPadding,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(selectionState.pendingOption.label.resolve(), modifier = Modifier.weight(1f))
                            Icon(
                                imageVector = Icons.Filled.ArrowDropDown,
                                contentDescription = null
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = showOptions,
                        onDismissRequest = { showOptions = false }
                    ) {
                        SleepTimerOption.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label.resolve()) },
                                onClick = {
                                    showOptions = false
                                    selectionState = reduceSleepTimerDialogSelection(
                                        state = selectionState,
                                        action = SleepTimerDialogAction.SelectOption(option)
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    )
}

@Composable
fun VersionUpdateDialog(
    latestVersion: String,
    onDownload: () -> Unit,
    onClose: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = onDownload,
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.update_download_github), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        dismissButton = {
            CompactTouchTarget {
                OutlinedButton(
                    onClick = onClose,
                    colors = pillOutlinedButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_close), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.update_available)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.update_new_version, latestVersion))
            }
        }
    )
}

@Composable
fun WhatsNewDialog(
    prompt: WhatsNewPrompt,
    onClose: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = onClose,
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_ok), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(prompt.title.resolve()) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                prompt.bullets.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("-", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            item,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    )
}

@Composable
fun ErrorMessageDialog(
    message: String,
    onClose: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = onClose,
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_ok), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.common_error)) },
        text = { Text(message) }
    )
}

@Composable
fun DeleteTrackDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val dangerColor = LocalThemeTokens.current.danger
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = onConfirm,
                    colors = pillButtonColors(),
                    border = BorderStroke(1.dp, dangerColor),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(
                        stringResource(R.string.common_delete),
                        color = dangerColor,
                        style = MaterialTheme.typography.labelSmall
                    )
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
                    Text(stringResource(R.string.common_cancel), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.delete_track_question)) }
    )
}

@Composable
fun ReportTrackDialog(
    sending: Boolean,
    onDismiss: () -> Unit,
    onReport: (TrackReportReason) -> Unit
) {
    val dangerColor = LocalThemeTokens.current.danger
    var selectedReason by rememberSaveable { mutableStateOf<TrackReportReason?>(null) }
    val canReport = selectedReason != null && !sending
    AlertDialog(
        onDismissRequest = {
            if (!sending) {
                onDismiss()
            }
        },
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = { selectedReason?.let(onReport) },
                    enabled = canReport,
                    colors = pillButtonColors(),
                    border = BorderStroke(1.dp, dangerColor.copy(alpha = if (canReport) 1f else 0.4f)),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(
                        stringResource(R.string.report_button),
                        color = dangerColor.copy(alpha = if (canReport) 1f else 0.4f),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        },
        dismissButton = {
            CompactTouchTarget {
                Button(
                    onClick = onDismiss,
                    enabled = !sending,
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_cancel), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.report_title)) },
        text = {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TrackReportReason.entries.forEach { reason ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selectedReason == reason,
                                enabled = !sending,
                                role = Role.RadioButton,
                                onClick = { selectedReason = reason }
                            )
                            .padding(vertical = 8.dp)
                    ) {
                        RadioButton(
                            selected = selectedReason == reason,
                            onClick = null,
                            enabled = !sending,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(stringResource(reason.label), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    )
}

@Composable
fun AppModeDialog(
    initialMode: AppMode = AppMode.Local,
    initialValue: String = "",
    onConfirm: (AppMode, String) -> Unit
) {
    var selectedMode by rememberSaveable(initialMode) { mutableStateOf(initialMode) }
    var urlInput by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    val trimmedUrl = urlInput.trim()
    val requiresServerUrl = com.foreverjukebox.app.BuildConfig.SERVER_MODE_AVAILABLE &&
        selectedMode == AppMode.Server
    val isValidServerUrl = isValidBaseUrl(trimmedUrl)
    val canConfirm = !requiresServerUrl || isValidServerUrl
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = { onConfirm(selectedMode, trimmedUrl) },
                    enabled = canConfirm,
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_ok), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.settings_app_mode)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.settings_app_mode_prompt))
                AppModeDialogModeToggle(
                    selectedMode = selectedMode,
                    onModeChange = { selectedMode = it },
                    modifier = Modifier.height(SmallButtonHeight)
                )
                if (requiresServerUrl) {
                    Text(stringResource(R.string.settings_api_base_url))
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text(stringResource(R.string.settings_api_base_url_example)) },
                        textStyle = MaterialTheme.typography.bodySmall,
                        singleLine = true,
                        isError = trimmedUrl.isNotEmpty() && !isValidServerUrl,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done
                        ),
                        shape = SurfaceShape,
                        modifier = Modifier.heightIn(min = SmallFieldMinHeight)
                    )
                    if (trimmedUrl.isNotEmpty() && !isValidServerUrl) {
                        Text(
                            stringResource(R.string.settings_invalid_url),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (isCleartextUrlToUnrecognizedHost(trimmedUrl)) {
                        Text(
                            stringResource(R.string.settings_http_private_only),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    )
}

@Composable
fun TrackInfoDialog(
    durationSeconds: Double?,
    totalBeats: Int,
    totalBranches: Int,
    onClose: () -> Unit
) {
    val durationText = durationSeconds?.let { formatDuration(it) } ?: "00:00:00"
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = onClose,
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_close), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.info_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.info_track_length, durationText))
                Text(stringResource(R.string.info_total_beats, totalBeats))
                Text(stringResource(R.string.info_total_branches, totalBranches))
            }
        }
    )
}
