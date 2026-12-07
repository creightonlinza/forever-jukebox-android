package com.foreverjukebox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.AppMode

@Composable
fun ServerModeSettingsSection(
    selectedMode: AppMode,
    onModeChange: (AppMode) -> Unit,
    onOpenServerSettings: () -> Unit,
    serverActions: @Composable () -> Unit
) {
    Text(stringResource(R.string.settings_app_mode))
    AppModeSliderToggle(
        selectedMode = selectedMode,
        onModeChange = onModeChange,
        modifier = Modifier.height(SmallButtonHeight)
    )
    if (selectedMode == AppMode.Server) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CompactTouchTarget {
                OutlinedButton(
                    onClick = onOpenServerSettings,
                    colors = pillOutlinedButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_server_settings), style = MaterialTheme.typography.labelSmall)
                }
            }
            serverActions()
        }
    }
}
