package com.foreverjukebox.app.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.foreverjukebox.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val ICON_MARK = "\uFFFC"

/** Says that favorites are not backed up, with the sync button's icon drawn in the sentence. */
@Composable
internal fun FavoritesDeviceOnlyHint() {
    val sentence = stringResource(R.string.favorites_device_only_hint, ICON_MARK)
    val iconName = stringResource(R.string.favorites_sync)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = buildAnnotatedString {
            append(sentence.substringBefore(ICON_MARK))
            appendInlineContent(ICON_MARK, iconName)
            append(sentence.substringAfter(ICON_MARK))
        },
        inlineContent = mapOf(
            ICON_MARK to InlineTextContent(Placeholder(1.3.em, 1.3.em, PlaceholderVerticalAlign.TextCenter)) {
                Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = color)
            }
        ),
        style = MaterialTheme.typography.bodySmall,
        color = color
    )
}

/** Creates a sync code, or shows the active one with a way to stop syncing. */
@Composable
internal fun SyncCodeDialog(
    syncCode: String?,
    onCreate: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit
) {
    var createRequested by remember { mutableStateOf(false) }
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.favorites_sync_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (syncCode == null) {
                    Text(stringResource(R.string.favorites_create_hint))
                } else {
                    Text(stringResource(R.string.favorites_share_hint))
                    OutlinedTextField(value = syncCode, onValueChange = {}, readOnly = true, singleLine = true)
                }
            }
        },
        confirmButton = {
            if (syncCode != null) {
                SmallPillButton(
                    label = stringResource(R.string.favorites_stop_sync),
                    onClick = { confirmStop = true },
                    accent = LocalThemeTokens.current.danger
                )
            } else if (!createRequested) {
                SmallPillButton(
                    label = stringResource(R.string.favorites_create_code),
                    onClick = {
                        createRequested = true
                        onCreate()
                    }
                )
            }
        },
        dismissButton = { SmallPillButton(stringResource(R.string.common_close), onClose) }
    )
    if (confirmStop) {
        DestructiveConfirmDialog(
            title = stringResource(R.string.favorites_stop_sync_question),
            message = stringResource(R.string.favorites_stop_sync_hint),
            confirmLabel = stringResource(R.string.favorites_stop_sync_action),
            onDismiss = { confirmStop = false },
            onConfirm = {
                onStop()
                onClose()
            }
        )
    }
}

/** Takes a sync code; asks what to do with favorites the cloud list lacks before anything changes. */
@Composable
internal fun EnterSyncCodeDialog(
    connected: Boolean,
    combining: Boolean,
    onLookUp: suspend (String) -> SyncCodePreview?,
    onConnect: (SyncCodePreview) -> Unit,
    onCombine: suspend (SyncCodePreview) -> SyncCodePreview?,
    onClose: () -> Unit
) {
    // Leaving the dialog cancels this scope, so a lookup that outlives it changes nothing.
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext
    var input by rememberSaveable { mutableStateOf("") }
    var preview by remember { mutableStateOf<SyncCodePreview?>(null) }
    var lookingUp by remember { mutableStateOf(false) }
    val busy = lookingUp || combining
    val enterCodeFirst = stringResource(R.string.favorites_enter_code_first)
    val syncFailed = stringResource(R.string.favorites_sync_failed)
    val updated = stringResource(R.string.favorites_updated)
    val toast = { text: String -> Toast.makeText(appContext, text, Toast.LENGTH_SHORT).show() }
    // A combine can complete after a rotation, so the active code closes the dialog, not the combine result.
    LaunchedEffect(connected) {
        if (connected) {
            toast(updated)
            onClose()
        }
    }
    val lookUp = {
        lookingUp = true
        scope.launch {
            val found = onLookUp(input)
            when {
                found == null -> toast(syncFailed)
                found.localOnly.isEmpty() -> onConnect(found)
                else -> preview = found
            }
            lookingUp = false
        }
    }
    val shown = preview
    AlertDialog(
        onDismissRequest = { if (!combining) onClose() },
        title = { Text(stringResource(R.string.favorites_sync_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (shown != null) {
                    Text(syncChoiceText(shown))
                } else {
                    Text(stringResource(R.string.favorites_enter_hint))
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text(stringResource(R.string.favorites_code_example)) },
                        enabled = !busy,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Done
                        )
                    )
                }
                if (busy) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        },
        confirmButton = {
            if (shown != null) {
                SyncChoiceButtons(
                    preview = shown,
                    enabled = !busy,
                    onUseCloud = { onConnect(shown) },
                    onCombine = { scope.launch { onCombine(shown)?.let { preview = it } } }
                )
            } else {
                SmallPillButton(
                    label = stringResource(R.string.favorites_sync_action),
                    enabled = !busy,
                    onClick = { if (input.isBlank()) toast(enterCodeFirst) else lookUp() }
                )
            }
        },
        dismissButton = { SmallPillButton(stringResource(R.string.common_cancel), onClose, enabled = !combining) }
    )
}

@Composable
private fun syncChoiceText(preview: SyncCodePreview): String {
    val count = preview.localOnly.size
    val summary = pluralStringResource(R.plurals.favorites_local_only, count, count)
    val limit = when {
        preview.droppedByCombine == 0 -> return summary
        preview.room > 0 -> stringResource(R.string.favorites_combine_room, preview.room)
        else -> stringResource(R.string.favorites_cloud_full)
    }
    return "$summary\n\n$limit"
}

@Composable
private fun SyncChoiceButtons(
    preview: SyncCodePreview,
    enabled: Boolean,
    onUseCloud: () -> Unit,
    onCombine: () -> Unit
) {
    // The second tap of a double tap on the button shown before lands here, so early taps do nothing.
    var armed by remember(preview) { mutableStateOf(false) }
    val doubleTapMillis = LocalViewConfiguration.current.doubleTapTimeoutMillis
    LaunchedEffect(preview) {
        delay(doubleTapMillis)
        armed = true
    }
    SmallPillButton(
        label = stringResource(R.string.favorites_use_cloud_only),
        enabled = enabled,
        accent = LocalThemeTokens.current.danger,
        onClick = { if (armed) onUseCloud() }
    )
    if (preview.room > 0) {
        SmallPillButton(
            label = stringResource(R.string.favorites_combine_both),
            enabled = enabled,
            onClick = { if (armed) onCombine() }
        )
    }
}
