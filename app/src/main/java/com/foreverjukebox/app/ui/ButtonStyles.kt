package com.foreverjukebox.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal const val DISABLED_ALPHA = 0.4f

@Composable
fun pillButtonColors(active: Boolean = false): ButtonColors {
    val tokens = LocalThemeTokens.current
    val container = if (active) tokens.controlSurface else tokens.panelSurface
    val content = tokens.onBackground
    return ButtonDefaults.buttonColors(
        containerColor = container,
        contentColor = content,
        disabledContainerColor = container.withAlpha(DISABLED_ALPHA),
        disabledContentColor = content.withAlpha(DISABLED_ALPHA)
    )
}

@Composable
fun pillOutlinedButtonColors(active: Boolean = false): ButtonColors {
    val tokens = LocalThemeTokens.current
    val container = if (active) tokens.controlSurface else tokens.panelSurface
    val content = tokens.onBackground
    return ButtonDefaults.outlinedButtonColors(
        containerColor = container,
        contentColor = content,
        disabledContainerColor = container.withAlpha(DISABLED_ALPHA),
        disabledContentColor = content.withAlpha(DISABLED_ALPHA)
    )
}

@Composable
fun pillButtonBorder(): BorderStroke {
    val tokens = LocalThemeTokens.current
    return BorderStroke(1.dp, tokens.controlBorder)
}

// Material3 grows a Surface button's layout to 48dp; with it off, heightIn keeps a one-line pill at its own height.
@Composable
fun CompactTouchTarget(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp, content = content)
}

// [accent] colors the border and the label, for a destructive action.
@Composable
fun SmallPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outlined: Boolean = false,
    enabled: Boolean = true,
    accent: Color? = null
) {
    val border = accent?.let { BorderStroke(1.dp, it) } ?: pillButtonBorder()
    val content: @Composable RowScope.() -> Unit = {
        Text(label, color = accent ?: Color.Unspecified, style = MaterialTheme.typography.labelSmall)
    }
    val sized = modifier.heightIn(min = SmallButtonHeight)
    CompactTouchTarget {
        if (outlined) {
            OutlinedButton(
                onClick = onClick,
                modifier = sized,
                enabled = enabled,
                shape = PillShape,
                colors = pillOutlinedButtonColors(),
                border = border,
                contentPadding = SmallButtonPadding,
                content = content
            )
        } else {
            Button(
                onClick = onClick,
                modifier = sized,
                enabled = enabled,
                shape = PillShape,
                colors = pillButtonColors(),
                border = border,
                contentPadding = SmallButtonPadding,
                content = content
            )
        }
    }
}

// A full-width pill that opens a menu of [options]; the caller owns [expanded] so it can choose saveable state.
@Composable
fun <T> PillDropdown(
    selected: String,
    options: List<T>,
    expanded: MutableState<Boolean>,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    Box {
        OutlinedButton(
            onClick = { expanded.value = true },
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
                Text(selected, modifier = Modifier.weight(1f))
                Icon(imageVector = Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = expanded.value, onDismissRequest = { expanded.value = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    onClick = {
                        expanded.value = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

private fun Color.withAlpha(alpha: Float): Color = copy(alpha = alpha)
