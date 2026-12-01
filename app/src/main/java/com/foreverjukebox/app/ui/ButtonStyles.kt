package com.foreverjukebox.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun pillButtonColors(active: Boolean = false): ButtonColors {
    val tokens = LocalThemeTokens.current
    val container = if (active) tokens.controlSurface else tokens.panelSurface
    val content = tokens.onBackground
    return ButtonDefaults.buttonColors(
        containerColor = container,
        contentColor = content,
        disabledContainerColor = container.withAlpha(0.4f),
        disabledContentColor = content.withAlpha(0.4f)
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
        disabledContainerColor = container.withAlpha(0.4f),
        disabledContentColor = content.withAlpha(0.4f)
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

private fun Color.withAlpha(alpha: Float): Color = copy(alpha = alpha)
