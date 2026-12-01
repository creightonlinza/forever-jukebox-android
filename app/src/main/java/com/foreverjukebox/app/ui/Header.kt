package com.foreverjukebox.app.ui

import android.annotation.SuppressLint
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import com.foreverjukebox.app.BuildConfig
import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.data.ThemeMode
import com.foreverjukebox.app.ui.onboarding.OnboardingDebugSettingsSection
import kotlin.math.max

@Composable
@Suppress("AssignedValueIsNeverRead")
fun HeaderBar(
    state: UiState,
    onEditBaseUrl: (String) -> Unit,
    onEditAdminKey: (String) -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onLoadingAudioFeedbackChange: (Boolean) -> Unit,
    onCastDebugOverlayChange: (Boolean) -> Unit,
    onAppModeChange: (AppMode) -> Unit,
    onRefreshCacheSize: () -> Unit,
    onClearCache: () -> Unit,
    onCastSessionStarted: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenWhatsNew: () -> Unit,
    onOpenFeedback: () -> Unit
) {
    val context = LocalContext.current
    val castUnavailableText = stringResource(R.string.common_casting_unavailable)
    // Saveable so the settings dialog survives activity recreation.
    var showSettings by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.weight(1f, fill = true),
                contentAlignment = Alignment.CenterStart
            ) {
                HeroTitle()
            }
            // Both modes cast through the same relay receiver, so castEnabled is the only gate.
            if (state.castEnabled) {
                CastRouteButton(
                    modifier = Modifier.size(SmallButtonHeight),
                    enabled = true,
                    onSessionStarted = onCastSessionStarted,
                    onDisabledClick = {
                        Toast.makeText(context, castUnavailableText, Toast.LENGTH_SHORT).show()
                    }
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            SquareIconButton(
                onClick = {
                    onRefreshCacheSize()
                    showSettings = true
                },
                modifier = Modifier.size(SmallButtonHeight)
            ) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = stringResource(R.string.common_settings),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            state = state,
            onDismiss = { showSettings = false },
            onOpenSleepTimer = {
                showSettings = false
                onOpenSleepTimer()
            },
            onOpenWhatsNew = {
                showSettings = false
                onOpenWhatsNew()
            },
            onOpenFeedback = {
                showSettings = false
                onOpenFeedback()
            },
            onThemeChange = onThemeChange,
            onLoadingAudioFeedbackChange = onLoadingAudioFeedbackChange,
            onCastDebugOverlayChange = onCastDebugOverlayChange,
            onAppModeChange = onAppModeChange,
            onEditBaseUrl = onEditBaseUrl,
            onEditAdminKey = onEditAdminKey,
            onClearCache = onClearCache
        )
    }
}

@Composable
fun TitleOnlyHeaderBar() {
    Column(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(12.dp)
    ) {
        HeroTitle()
    }
}

@Composable
@SuppressLint("UnusedBoxWithConstraintsScope")
private fun HeroTitle() {
    val tokens = LocalThemeTokens.current
    val frameTransition = rememberInfiniteTransition(label = "heroTitleFrameFlicker")
    val frameFlicker = frameTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 14000
                1f at 0
                0.95f at 280
                0.75f at 420
                1f at 560
                0.85f at 840
                1f at 980
                0.92f at 1680
                1f at 1820
                0.88f at 3920
                1f at 4060
                0.7f at 6160
                1f at 6440
                0.9f at 8120
                1f at 8260
                0.8f at 10640
                1f at 10780
                0.86f at 12460
                1f at 12600
                1f at 14000
            },
            repeatMode = RepeatMode.Restart
        ),
        label = "frameFlicker"
    ).value
    val jukeboxTransition = rememberInfiniteTransition(label = "heroTitleWordFlicker")
    val jukeboxVisible = jukeboxTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 18000
                1f at 0
                1f at 15911 // 88.3%
                0f at 15912 // 88.4%
                0f at 15983
                1f at 15984 // 88.8%
                1f at 16055
                0f at 16056 // 89.2%
                0f at 16127
                1f at 16128 // 89.6%
                1f at 18000
            },
            repeatMode = RepeatMode.Restart
        ),
        label = "jukeboxVisible"
    ).value
    val borderColor = lerp(tokens.titleAccent, Color.Black, (1f - frameFlicker) * 0.26f)
    val glowColor = tokens.titleGlow.copy(alpha = tokens.titleGlow.alpha * (0.5f + (0.5f * frameFlicker)))
    val activeTitleColor = tokens.titleAccent.copy(alpha = 0.72f + (0.28f * frameFlicker))
    val titleShadow = Shadow(
        color = glowColor.copy(alpha = glowColor.alpha * (0.7f + (0.3f * frameFlicker))),
        offset = Offset(0f, 0f),
        blurRadius = 18f * (0.75f + (0.25f * frameFlicker))
    )
    val titleText = buildAnnotatedString {
        withStyle(
            style = SpanStyle(
                color = activeTitleColor,
                shadow = titleShadow
            )
        ) {
            append("FOREVER\u00A0")
        }
        withStyle(
            style = SpanStyle(
                color = if (jukeboxVisible < 0.5f) tokens.background else activeTitleColor,
                shadow = if (jukeboxVisible < 0.5f) null else titleShadow
            )
        ) {
            append("JUKEBOX")
        }
    }
    val textMeasurer = rememberTextMeasurer()
    val baseStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = neonFontFamily)
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val horizontalPaddingPx = with(density) { 24.dp.roundToPx() }
        val availableTextWidthPx = max(0, constraints.maxWidth - horizontalPaddingPx)
        val fittedStyle = remember(titleText, baseStyle, availableTextWidthPx) {
            fitHeroTitleStyle(
                text = titleText,
                baseStyle = baseStyle,
                textMeasurer = textMeasurer,
                maxWidthPx = availableTextWidthPx
            )
        }
        Box(
            modifier = Modifier
                .shadow(
                    elevation = 8.dp,
                    shape = SurfaceShape,
                    clip = false,
                    ambientColor = glowColor,
                    spotColor = glowColor
                )
                .clip(SurfaceShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(width = 2.dp, color = borderColor, shape = SurfaceShape)
                .alpha(0.64f + (0.36f * frameFlicker))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = titleText,
                style = fittedStyle,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
        }
    }
}

private fun fitHeroTitleStyle(
    text: AnnotatedString,
    baseStyle: TextStyle,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    maxWidthPx: Int
): TextStyle {
    val fallbackFontSizeSp = 22f
    val minFontSizeSp = 11f
    val maxFontSizeSp = if (baseStyle.fontSize == TextUnit.Unspecified) {
        fallbackFontSizeSp
    } else {
        baseStyle.fontSize.value
    }
    if (maxWidthPx <= 0) {
        return baseStyle.copy(
            fontSize = minFontSizeSp.sp,
            letterSpacing = (minFontSizeSp * 0.09f).sp
        )
    }
    var candidateSp = maxFontSizeSp
    while (candidateSp > minFontSizeSp) {
        val candidateStyle = baseStyle.copy(
            fontSize = candidateSp.sp,
            letterSpacing = (candidateSp * 0.09f).sp
        )
        val layout = textMeasurer.measure(
            text = text,
            style = candidateStyle,
            maxLines = 1,
            softWrap = false,
            constraints = Constraints(maxWidth = maxWidthPx)
        )
        if (!layout.didOverflowWidth) {
            return candidateStyle
        }
        candidateSp -= 1f
    }
    return baseStyle.copy(
        fontSize = minFontSizeSp.sp,
        letterSpacing = (minFontSizeSp * 0.09f).sp
    )
}

@Composable
@Suppress("AssignedValueIsNeverRead")
private fun SettingsDialog(
    state: UiState,
    onDismiss: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenWhatsNew: () -> Unit,
    onOpenFeedback: () -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onLoadingAudioFeedbackChange: (Boolean) -> Unit,
    onCastDebugOverlayChange: (Boolean) -> Unit,
    onAppModeChange: (AppMode) -> Unit,
    onEditBaseUrl: (String) -> Unit,
    onEditAdminKey: (String) -> Unit,
    onClearCache: () -> Unit
) {
    var urlInput by rememberSaveable(state.baseUrl) { mutableStateOf(state.baseUrl) }
    var adminKeyInput by rememberSaveable(state.adminKey) { mutableStateOf(state.adminKey) }
    var selectedMode by rememberSaveable(state.appMode) { mutableStateOf(state.appMode ?: defaultOnboardingMode) }
    var showServerSettings by rememberSaveable { mutableStateOf(false) }
    val trimmedUrl = urlInput.trim()
    val trimmedAdminKey = adminKeyInput.trim()
    val requiresServerUrl = BuildConfig.SERVER_MODE_AVAILABLE && selectedMode == AppMode.Server
    val canSave = !requiresServerUrl || isValidBaseUrl(trimmedUrl)
    val cacheLabel = formatCacheSize(state.cacheSizeBytes)
    val cacheEnabled = state.cacheSizeBytes > 0
    val normalizedVersionName = BuildConfig.VERSION_NAME.removePrefix("v").removePrefix("V")
    val versionLabel = "v$normalizedVersionName"
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Row(
                modifier = Modifier,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactTouchTarget {
                    Button(
                        onClick = {
                            if (BuildConfig.SERVER_MODE_AVAILABLE && selectedMode == AppMode.Server) {
                                onEditBaseUrl(trimmedUrl)
                                onEditAdminKey(trimmedAdminKey)
                            }
                            if (selectedMode != state.appMode) {
                                onAppModeChange(selectedMode)
                            }
                            onDismiss()
                        },
                        enabled = canSave,
                        colors = pillButtonColors(),
                        border = pillButtonBorder(),
                        shape = PillShape,
                        contentPadding = SmallButtonPadding,
                        modifier = Modifier.heightIn(min = SmallButtonHeight)
                    ) {
                        Text(stringResource(R.string.settings_save), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.common_settings))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            versionLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        CompactTouchTarget {
                            OutlinedButton(
                                onClick = onOpenWhatsNew,
                                colors = pillOutlinedButtonColors(),
                                border = pillButtonBorder(),
                                shape = PillShape,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 24.dp)
                            ) {
                                Text(
                                    stringResource(R.string.whats_new_label),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                SquareIconButton(onClick = onOpenSleepTimer) {
                    Icon(
                        imageVector = Icons.Outlined.Timer,
                        contentDescription = stringResource(R.string.settings_sleep_timer),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (state.feedbackForm != null) {
                    SquareIconButton(onClick = onOpenFeedback) {
                        Icon(
                            imageVector = Icons.Filled.BugReport,
                            contentDescription = stringResource(R.string.feedback_open),
                            tint = LocalThemeTokens.current.danger,
                            // The bug glyph is drawn shorter inside its 24dp box than the
                            // timer beside it, so it needs a nudge to look the same size.
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LanguageSetting()
                ServerModeSettingsSection(
                    selectedMode = selectedMode,
                    onModeChange = { mode -> selectedMode = mode },
                    onOpenServerSettings = { showServerSettings = true }
                )
                Text(stringResource(R.string.settings_theme))
                CompactTouchTarget {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onThemeChange(ThemeMode.System) },
                            colors = pillOutlinedButtonColors(),
                            border = pillButtonBorder(),
                            shape = PillShape,
                            contentPadding = SmallButtonPadding,
                            modifier = Modifier.heightIn(min = SmallButtonHeight)
                        ) {
                            Text(
                                stringResource(R.string.settings_theme_system),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        OutlinedButton(
                            onClick = { onThemeChange(ThemeMode.Light) },
                            colors = pillOutlinedButtonColors(),
                            border = pillButtonBorder(),
                            shape = PillShape,
                            contentPadding = SmallButtonPadding,
                            modifier = Modifier.heightIn(min = SmallButtonHeight)
                        ) {
                            Text(stringResource(R.string.common_light), style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { onThemeChange(ThemeMode.Dark) },
                            colors = pillOutlinedButtonColors(),
                            border = pillButtonBorder(),
                            shape = PillShape,
                            contentPadding = SmallButtonPadding,
                            modifier = Modifier.heightIn(min = SmallButtonHeight)
                        ) {
                            Text(stringResource(R.string.common_dark), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.settings_loading_sounds),
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    )
                    Switch(
                        checked = state.loadingAudioFeedbackEnabled,
                        onCheckedChange = onLoadingAudioFeedbackChange
                    )
                }
                if (BuildConfig.DEBUG) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Cast debug overlay (debug)", modifier = Modifier.weight(1f).padding(end = 12.dp))
                        Switch(
                            checked = state.castDebugOverlayEnabled,
                            onCheckedChange = onCastDebugOverlayChange
                        )
                    }
                }
                // Clearing the cache only applies to server-mode downloads. In local
                // mode, stored analyses are removed individually from the Input screen.
                if (BuildConfig.SERVER_MODE_AVAILABLE && selectedMode == AppMode.Server) {
                    Text(stringResource(R.string.settings_cache))
                    CompactTouchTarget {
                        OutlinedButton(
                            onClick = onClearCache,
                            enabled = cacheEnabled,
                            colors = pillOutlinedButtonColors(),
                            border = pillButtonBorder(),
                            shape = PillShape,
                            contentPadding = SmallButtonPadding,
                            modifier = Modifier.heightIn(min = SmallButtonHeight)
                        ) {
                            Text(
                                stringResource(R.string.settings_clear_size, cacheLabel),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
                OnboardingDebugSettingsSection()
            }
        }
    )
    if (showServerSettings) {
        ServerSettingsDialog(
            baseUrl = urlInput,
            adminKey = adminKeyInput,
            onBaseUrlChange = { urlInput = it },
            onAdminKeyChange = { adminKeyInput = it },
            onDone = { showServerSettings = false }
        )
    }
}

@Composable
private fun ServerSettingsDialog(
    baseUrl: String,
    adminKey: String,
    onBaseUrlChange: (String) -> Unit,
    onAdminKeyChange: (String) -> Unit,
    onDone: () -> Unit
) {
    val trimmedUrl = baseUrl.trim()
    val isValidServerUrl = isValidBaseUrl(trimmedUrl)
    AlertDialog(
        onDismissRequest = onDone,
        confirmButton = {
            CompactTouchTarget {
                Button(
                    onClick = onDone,
                    colors = pillButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.settings_done), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.settings_server_settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.settings_api_base_url))
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = onBaseUrlChange,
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
                if (isCleartextUrlToUnrecognizedHost(trimmedUrl)) {
                    Text(
                        stringResource(R.string.settings_http_private_only),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                OutlinedTextField(
                    value = adminKey,
                    onValueChange = onAdminKeyChange,
                    label = { Text(stringResource(R.string.settings_admin_key)) },
                    textStyle = MaterialTheme.typography.bodySmall,
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    shape = SurfaceShape,
                    modifier = Modifier.heightIn(min = SmallFieldMinHeight)
                )
            }
        }
    )
}

private fun formatCacheSize(bytes: Long): String = formatMegabytes(bytes, unitSeparator = "")
