package com.foreverjukebox.app.ui

import androidx.compose.ui.res.stringResource
import com.foreverjukebox.app.R
import androidx.compose.runtime.key
import com.foreverjukebox.app.ui.loading.LiveLoading
import com.foreverjukebox.app.ui.loading.LoadingProgress
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.ui.onboarding.OnboardingTarget
import com.foreverjukebox.app.ui.onboarding.onboardingTarget
import com.foreverjukebox.app.visualization.AutocanonizerVisualization
import com.foreverjukebox.app.visualization.EdgeRouting
import com.foreverjukebox.app.visualization.JukeboxVisualization
import com.foreverjukebox.app.visualization.JumpLine
import com.foreverjukebox.app.visualization.WubMachineVisualization
import com.foreverjukebox.app.visualization.beatTilesForVisualization
import com.foreverjukebox.app.visualization.edgeRoutingForVisualization
import com.foreverjukebox.app.visualization.positioners
import com.foreverjukebox.app.visualization.prefersWideAspectForVisualization

// Material pads small buttons to a 48dp touch area; tour highlights hug what the button draws.
private val SmallSquareVisualSize = DpSize(SmallButtonHeight, SmallButtonHeight)
private val SmallPillVisualSize = DpSize(Dp.Unspecified, SmallButtonHeight)

// Track title/artist and listen-time data live in the persistent playback
// bar; this row is action icons only.
@Composable
private fun PlaybackHeaderRow(
    playback: PlaybackState,
    showServerActions: Boolean,
    showControls: Boolean,
    showTuningAndInfo: Boolean,
    showDeleteTrackAction: Boolean,
    showReportTrackAction: Boolean,
    showExportAction: Boolean,
    isFavorite: Boolean,
    hasTuningDrift: Boolean,
    favoriteToggleInFlight: Boolean,
    onOpenTuning: () -> Unit,
    onOpenInfo: () -> Unit,
    onDeleteCurrentTrack: () -> Unit,
    onReportCurrentTrack: () -> Unit,
    onShare: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenExport: () -> Unit
) {
    val themeTokens = LocalThemeTokens.current
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(modifier = Modifier.weight(1f, fill = true))
        if (showControls) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.onboardingTarget(
                    OnboardingTarget.ToolRow,
                    SmallPillVisualSize
                )
            ) {
                if (showDeleteTrackAction) {
                    SquareIconButton(
                        onClick = {
                            if (!playback.deleteInFlight) {
                                onDeleteCurrentTrack()
                            }
                        },
                        enabled = !playback.deleteInFlight,
                        modifier = Modifier.size(SmallButtonHeight)
                    ) {
                        if (playback.deleteInFlight) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = themeTokens.danger,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.play_delete_within_window),
                                tint = themeTokens.danger,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                } else if (showReportTrackAction) {
                    SquareIconButton(
                        onClick = onReportCurrentTrack,
                        modifier = Modifier.size(SmallButtonHeight)
                    ) {
                        Icon(
                            Icons.Outlined.Flag,
                            contentDescription = stringResource(R.string.play_report_title),
                            tint = themeTokens.danger,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                if (playback.playMode == PlaybackMode.Jukebox && showTuningAndInfo) {
                    SquareIconButton(
                        onClick = onOpenTuning,
                        modifier = Modifier
                            .size(SmallButtonHeight)
                            .onboardingTarget(OnboardingTarget.Tuning, SmallSquareVisualSize)
                    ) {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = stringResource(R.string.playback_tune),
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    SquareIconButton(
                        onClick = onOpenInfo,
                        modifier = Modifier
                            .size(SmallButtonHeight)
                            .onboardingTarget(OnboardingTarget.TrackInfo, SmallSquareVisualSize)
                    ) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = stringResource(R.string.common_info),
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                if (showExportAction) {
                    SquareIconButton(
                        onClick = onOpenExport,
                        modifier = Modifier
                            .size(SmallButtonHeight)
                            .onboardingTarget(OnboardingTarget.Export, SmallSquareVisualSize)
                    ) {
                        Icon(
                            Icons.Outlined.FileDownload,
                            contentDescription = stringResource(R.string.playback_export_audio),
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                if (showServerActions) {
                    SquareIconButton(
                        onClick = onShare,
                        modifier = Modifier.size(SmallButtonHeight)
                    ) {
                        Icon(
                            Icons.Outlined.Share,
                            contentDescription = stringResource(R.string.playback_share),
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Box {
                        SquareIconButton(
                            onClick = onToggleFavorite,
                            enabled = !favoriteToggleInFlight,
                            modifier = Modifier.size(SmallButtonHeight)
                        ) {
                            if (favoriteToggleInFlight) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = themeTokens.beatFill,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = if (isFavorite) {
                                        Icons.Filled.Star
                                    } else {
                                        Icons.Outlined.StarBorder
                                    },
                                    contentDescription = stringResource(
                                        favoriteActionContentDescription(
                                            isFavorite = isFavorite,
                                            hasTuningDrift = hasTuningDrift
                                        )
                                    ),
                                    tint = themeTokens.beatFill,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        // Marks tuning that no longer matches what the favorite saved. Purely an
                        // overlay: it takes no pointer input, so the star stays fully tappable.
                        if (hasTuningDrift && !favoriteToggleInFlight) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 3.dp, end = 3.dp)
                                    .size(7.dp)
                                    .background(color = themeTokens.accent, shape = CircleShape)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.CastListenScreen(
    playback: PlaybackState,
    appMode: AppMode?,
    adminKey: String,
    allowTrackReports: Boolean,
    vizLabels: List<String>,
    isFavorite: Boolean,
    hasTuningDrift: Boolean,
    onOpenTuning: () -> Unit,
    onOpenInfo: () -> Unit,
    onDeleteCurrentTrack: () -> Unit,
    onReportCurrentTrack: () -> Unit,
    onShare: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenExport: () -> Unit,
    isExporting: Boolean,
    favoriteToggleInFlight: Boolean,
    playlist: JukeboxPlaylistState,
    onOpenPlaylist: () -> Unit,
    showSavedPlaylist: Boolean,
    resumeTitle: String?,
    onContinueListening: () -> Unit,
    onSelectVisualization: (Int) -> Unit,
    onCancelAnalysis: () -> Unit,
    onRetryCastLoad: () -> Unit
) {
    val hasCastTrack = playback.hasCastTrack()
    val castStatus = resolveCastScreenStatus(appMode, playback)
    val canShowTransport = shouldShowPlaybackTransport(playback)
    val canSelectVisualization = playback.castControlsReady()
    val canShowReceiverDetails = playback.castReceiverDetailsReady()
    val showPlaylistControls = playback.playMode != PlaybackMode.Autocanonizer
    val showServerActions = shouldShowServerListenActions(appMode)
    val showDeleteTrackAction = shouldShowDeleteTrackAction(appMode, playback, adminKey)
    val showReportTrackAction =
        shouldShowReportTrackAction(appMode, playback, adminKey, allowTrackReports)
    val themeTokens = LocalThemeTokens.current
    var showVizMenu by remember(playback.activeVizIndex) { mutableStateOf(false) }
    val castDeviceName = playback.castDeviceName ?: stringResource(R.string.cast_device_fallback)
    val castLabel = stringResource(R.string.cast_connected_to, castDeviceName)

    Column(
        modifier = Modifier
            .weight(1f, fill = true)
            .fillMaxWidth()
            .clip(SurfaceShape)
            .background(MaterialTheme.colorScheme.surface)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (hasCastTrack) {
            PlaybackHeaderRow(
                playback = playback,
                showServerActions = showServerActions,
                showControls = canShowTransport,
                showTuningAndInfo = canShowReceiverDetails,
                showDeleteTrackAction = showDeleteTrackAction,
                showReportTrackAction = showReportTrackAction,
                // While casting a new export cannot start, but one begun
                // beforehand keeps its controls reachable here.
                showExportAction = isExporting,
                isFavorite = isFavorite,
                hasTuningDrift = hasTuningDrift,
                favoriteToggleInFlight = favoriteToggleInFlight,
                onOpenTuning = onOpenTuning,
                onOpenInfo = onOpenInfo,
                onDeleteCurrentTrack = onDeleteCurrentTrack,
                onReportCurrentTrack = onReportCurrentTrack,
                onShare = onShare,
                onToggleFavorite = onToggleFavorite,
                onOpenExport = onOpenExport
            )
        }
        Box(
            modifier = Modifier
                .weight(1f, fill = true)
                .fillMaxWidth()
                .clip(SurfaceShape)
                .background(themeTokens.vizBackground),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.Cast,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.16f),
                modifier = Modifier.size(170.dp)
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                Text(
                    text = castLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                when (castStatus) {
                    is CastScreenStatus.Failed -> LoadingFailedStatus(
                        message = castStatus.message.resolve(),
                        onRetry = if (castStatus.canRetry) onRetryCastLoad else null
                    )
                    is CastScreenStatus.Analyzing -> {
                        LoadingProgressIndicator(
                            progress = castStatus.progress,
                            label = castStatus.message.resolve(),
                            showCancel = castStatus.showCancel,
                            onCancel = onCancelAnalysis
                        )
                        CastStatusTrackLine(playback)
                    }
                    is CastScreenStatus.Uploading -> LoadingProgressIndicator(
                        progress = castStatus.percent,
                        label = stringResource(R.string.cast_sending_to, castDeviceName)
                    )
                    CastScreenStatus.WaitingForReceiver -> LoadingProgressIndicator(
                        progress = null,
                        label = stringResource(R.string.cast_loading_on, castDeviceName)
                    )
                    null -> CastIdleContent(
                        hasCastTrack = hasCastTrack,
                        canSelectVisualization = canSelectVisualization,
                        canShowTransport = canShowTransport,
                        showPlaylistControls = showPlaylistControls,
                        playback = playback,
                        vizLabels = vizLabels,
                        showVizMenu = showVizMenu,
                        onShowVizMenu = { showVizMenu = it },
                        playlist = playlist,
                        onOpenPlaylist = onOpenPlaylist,
                        showSavedPlaylist = showSavedPlaylist,
                        resumeTitle = resumeTitle,
                        onContinueListening = onContinueListening,
                        onSelectVisualization = onSelectVisualization
                    )
                }
            }
        }
    }
}

/**
 * Shortcuts back into the last session, offered while nothing is loaded: the saved playlist
 * picker and a direct resume of the last track. A null [resumeTitle] hides the resume pill.
 */
@Composable
internal fun ResumeShortcutsRow(
    showSavedPlaylist: Boolean,
    resumeTitle: String?,
    onOpenPlaylist: () -> Unit,
    onContinueListening: () -> Unit
) {
    if (!showSavedPlaylist && resumeTitle == null) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showSavedPlaylist) {
            Button(
                onClick = onOpenPlaylist,
                colors = pillButtonColors(),
                border = pillButtonBorder(),
                shape = PillShape,
                contentPadding = SmallButtonPadding,
                modifier = Modifier.height(SmallButtonHeight)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.QueueMusic,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    stringResource(R.string.playlist_saved),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (resumeTitle != null) {
            Button(
                onClick = onContinueListening,
                colors = pillButtonColors(),
                border = pillButtonBorder(),
                shape = PillShape,
                contentPadding = SmallButtonPadding,
                modifier = Modifier
                    .height(SmallButtonHeight)
                    .weight(1f, fill = false)
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    stringResource(R.string.playlist_continue_listening, resumeTitle),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CastStatusTrackLine(playback: PlaybackState) {
    val title = playback.trackTitle?.trim()?.takeIf { it.isNotBlank() } ?: return
    Text(
        text = titleWithArtist(title, playback.trackArtist?.trim()),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center
    )
}

@Composable
private fun CastIdleContent(
    hasCastTrack: Boolean,
    canSelectVisualization: Boolean,
    canShowTransport: Boolean,
    showPlaylistControls: Boolean,
    playback: PlaybackState,
    vizLabels: List<String>,
    showVizMenu: Boolean,
    onShowVizMenu: (Boolean) -> Unit,
    playlist: JukeboxPlaylistState,
    onOpenPlaylist: () -> Unit,
    showSavedPlaylist: Boolean,
    resumeTitle: String?,
    onContinueListening: () -> Unit,
    onSelectVisualization: (Int) -> Unit
) {
    if (!hasCastTrack) {
        Text(
            text = stringResource(R.string.cast_choose_track),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f)
        )
        ResumeShortcutsRow(
            showSavedPlaylist = showSavedPlaylist,
            resumeTitle = resumeTitle,
            onOpenPlaylist = onOpenPlaylist,
            onContinueListening = onContinueListening
        )
        return
    }
    if (canSelectVisualization) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.playback_visualization_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground,
                // Measured after the picker, so a long label wraps and the picker stays whole.
                modifier = Modifier.weight(1f, fill = false)
            )
            Box {
                OutlinedButton(
                    onClick = { onShowVizMenu(true) },
                    colors = pillOutlinedButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.height(SmallButtonHeight)
                ) {
                    Text(
                        text = vizLabels.getOrNull(playback.activeVizIndex)
                            ?: stringResource(R.string.playback_select_visualization),
                        style = MaterialTheme.typography.labelSmall
                    )
                    Icon(
                        imageVector = Icons.Filled.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = showVizMenu,
                    onDismissRequest = { onShowVizMenu(false) }
                ) {
                    vizLabels.forEachIndexed { index, label ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                onSelectVisualization(index)
                                onShowVizMenu(false)
                            }
                        )
                    }
                }
            }
        }
    }
    // Transport moved to the persistent playback bar; only the
    // playlist shortcut remains on the cast surface.
    if (canShowTransport && showPlaylistControls && shouldShowActivePlaylistControls(playlist)) {
        SquareIconButton(
            onClick = onOpenPlaylist,
            modifier = Modifier.size(SmallButtonHeight)
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.QueueMusic,
                contentDescription = stringResource(R.string.common_playlist),
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun ColumnScope.LocalListenScreen(
    playback: PlaybackState,
    appMode: AppMode?,
    adminKey: String,
    allowTrackReports: Boolean,
    tuning: TuningState,
    vizLabels: List<String>,
    jumpLine: JumpLine?,
    isFavorite: Boolean,
    hasTuningDrift: Boolean,
    onOpenTuning: () -> Unit,
    onOpenInfo: () -> Unit,
    onDeleteCurrentTrack: () -> Unit,
    onReportCurrentTrack: () -> Unit,
    onShare: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenExport: () -> Unit,
    isExporting: Boolean,
    favoriteToggleInFlight: Boolean,
    onSetPlaybackMode: (PlaybackMode) -> Unit,
    onSetVisualization: (Int) -> Unit,
    onSetCanonizerFinishOutSong: (Boolean) -> Unit,
    onSetWubMachineLoop: (Boolean) -> Unit,
    onSelectBeat: (Int) -> Unit,
    onSelectWubMachinePosition: (Double) -> Unit,
    playlist: JukeboxPlaylistState,
    onOpenPlaylist: () -> Unit,
    onOpenFullscreen: () -> Unit
) {
    val showServerActions = shouldShowServerListenActions(appMode)
    val showDeleteTrackAction = shouldShowDeleteTrackAction(appMode, playback, adminKey)
    val showReportTrackAction =
        shouldShowReportTrackAction(appMode, playback, adminKey, allowTrackReports)
    val showExportAction =
        shouldShowExportControls(appMode, playback, isExporting, Build.VERSION.SDK_INT)
    val showInlineTitleWithControls = shouldShowPlaybackTransport(playback)

    Column(
        modifier = Modifier
            .weight(1f, fill = true)
            .fillMaxWidth()
            .clip(SurfaceShape)
            .background(MaterialTheme.colorScheme.surface)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (showInlineTitleWithControls) {
            PlaybackHeaderRow(
                playback = playback,
                showServerActions = showServerActions,
                showControls = true,
                showTuningAndInfo = true,
                showDeleteTrackAction = showDeleteTrackAction,
                showReportTrackAction = showReportTrackAction,
                showExportAction = showExportAction,
                isFavorite = isFavorite,
                hasTuningDrift = hasTuningDrift,
                favoriteToggleInFlight = favoriteToggleInFlight,
                onOpenTuning = onOpenTuning,
                onOpenInfo = onOpenInfo,
                onDeleteCurrentTrack = onDeleteCurrentTrack,
                onReportCurrentTrack = onReportCurrentTrack,
                onShare = onShare,
                onToggleFavorite = onToggleFavorite,
                onOpenExport = onOpenExport
            )
        }
        LocalVisualizationPanel(
            playback = playback,
            tuning = tuning,
            jumpLine = jumpLine,
            vizLabels = vizLabels,
            onSetPlaybackMode = onSetPlaybackMode,
            onSetVisualization = onSetVisualization,
            onSetCanonizerFinishOutSong = onSetCanonizerFinishOutSong,
            onSetWubMachineLoop = onSetWubMachineLoop,
            onSelectBeat = onSelectBeat,
            onSelectWubMachinePosition = onSelectWubMachinePosition,
            playlist = playlist,
            onOpenPlaylist = onOpenPlaylist,
            onOpenFullscreen = onOpenFullscreen
        )
        if (shouldShowAutocanonizerCursorTimes(playback)) {
            AutocanonizerCursorTimeRow(state = playback.autocanonizer)
        }
        if (shouldShowWubMachineCursorTime(playback)) {
            WubMachineCursorTimeRow(state = playback.wubMachine)
        }
    }
}

@Composable
private fun ColumnScope.LocalVisualizationPanel(
    playback: PlaybackState,
    tuning: TuningState,
    jumpLine: JumpLine?,
    vizLabels: List<String>,
    onSetPlaybackMode: (PlaybackMode) -> Unit,
    onSetVisualization: (Int) -> Unit,
    onSetCanonizerFinishOutSong: (Boolean) -> Unit,
    onSetWubMachineLoop: (Boolean) -> Unit,
    onSelectBeat: (Int) -> Unit,
    onSelectWubMachinePosition: (Double) -> Unit,
    playlist: JukeboxPlaylistState,
    onOpenPlaylist: () -> Unit,
    onOpenFullscreen: () -> Unit
) {
    val density = LocalDensity.current
    var vizContainerSize by remember { mutableStateOf(IntSize.Zero) }
    var showVizMenu by remember { mutableStateOf(false) }
    var showModeMenu by remember { mutableStateOf(false) }
    val themeTokens = LocalThemeTokens.current
    val edgeRouting = edgeRoutingForVisualization(playback.activeVizIndex)
    val isLandscapeVizContainer = vizContainerSize.width > vizContainerSize.height
    val useWideLayout =
        playback.playMode == PlaybackMode.Jukebox &&
            isLandscapeVizContainer &&
            prefersWideAspectForVisualization(playback.activeVizIndex)

    Box(
        modifier = Modifier
            .weight(1f, fill = true)
            .fillMaxWidth()
            .onSizeChanged { vizContainerSize = it }
            .clip(SurfaceShape)
            .background(themeTokens.vizBackground)
    ) {
        val vizSidePx = kotlin.math.min(vizContainerSize.width, vizContainerSize.height)
        val vizSide: Dp = with(density) { vizSidePx.toDp() }
        val jukeboxModifier = if (useWideLayout) {
            if (edgeRouting == EdgeRouting.ArcDiagram) {
                Modifier
                    .fillMaxSize()
                    .padding(vertical = 2.dp)
            } else {
                Modifier.fillMaxSize()
            }
        } else {
            Modifier.size(vizSide)
        }

        LocalVisualizationContent(
            playback = playback,
            tuning = tuning,
            jumpLine = jumpLine,
            vizSide = vizSide,
            edgeRouting = edgeRouting,
            modifier = jukeboxModifier,
            onSelectBeat = onSelectBeat,
            onSelectWubMachinePosition = onSelectWubMachinePosition
        )

        LocalPlaybackModeMenu(
            playMode = playback.playMode,
            showModeMenu = showModeMenu,
            onShowModeMenu = { showModeMenu = it },
            onSetPlaybackMode = onSetPlaybackMode
        )
        LocalVisualizationTopEndControls(
            playback = playback,
            showVizMenu = showVizMenu,
            onShowVizMenu = { showVizMenu = it },
            vizLabels = vizLabels,
            onSetVisualization = onSetVisualization,
            onSetCanonizerFinishOutSong = onSetCanonizerFinishOutSong,
            onSetWubMachineLoop = onSetWubMachineLoop
        )
        LocalVisualizationBottomControls(
            playlist = playlist,
            onOpenPlaylist = onOpenPlaylist,
            onOpenFullscreen = onOpenFullscreen
        )
    }
}

@Composable
private fun LocalVisualizationContent(
    playback: PlaybackState,
    tuning: TuningState,
    jumpLine: JumpLine?,
    vizSide: Dp,
    edgeRouting: EdgeRouting,
    modifier: Modifier,
    onSelectBeat: (Int) -> Unit,
    onSelectWubMachinePosition: (Double) -> Unit
) {
    if (playback.playMode == PlaybackMode.Autocanonizer) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            AutocanonizerVisualization(
                data = playback.autocanonizerData,
                currentIndex = playback.currentBeatIndex,
                forcedOtherIndex = playback.canonizerOtherIndex,
                tileColorOverrides = playback.canonizerTileColorOverrides,
                onSelectBeat = onSelectBeat,
                modifier = Modifier.size(vizSide)
            )
        }
        return
    }
    if (playback.playMode == PlaybackMode.WubMachine) {
        WubMachineVisualization(
            state = playback.wubMachine,
            onSelectPosition = onSelectWubMachinePosition,
            modifier = Modifier.fillMaxSize()
        )
        return
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        JukeboxVisualization(
            data = playback.vizData,
            currentIndex = playback.currentBeatIndex,
            jumpLine = jumpLine,
            positioner = positioners.getOrNull(playback.activeVizIndex) ?: positioners.first(),
            edgeRouting = edgeRouting,
            beatTiles = beatTilesForVisualization(playback.activeVizIndex),
            beatVisits = playback.beatVisits,
            highlightAnchorBranch = tuning.highlightAnchorBranch,
            onSelectBeat = onSelectBeat,
            modifier = modifier
        )
    }
}

@Composable
private fun BoxScope.LocalPlaybackModeMenu(
    playMode: PlaybackMode,
    showModeMenu: Boolean,
    onShowModeMenu: (Boolean) -> Unit,
    onSetPlaybackMode: (PlaybackMode) -> Unit
) {
    Row(
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box {
            OutlinedButton(
                onClick = { onShowModeMenu(true) },
                colors = pillOutlinedButtonColors(),
                border = pillButtonBorder(),
                shape = PillShape,
                contentPadding = SmallButtonPadding,
                modifier = Modifier
                    .height(SmallButtonHeight)
                    .onboardingTarget(OnboardingTarget.PlaybackMode, SmallPillVisualSize)
            ) {
                Text(
                    text = stringResource(playMode.label),
                    style = MaterialTheme.typography.labelSmall
                )
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
            DropdownMenu(
                expanded = showModeMenu,
                onDismissRequest = { onShowModeMenu(false) }
            ) {
                playModeMenuOrder.forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(stringResource(mode.label)) },
                        onClick = {
                            onSetPlaybackMode(mode)
                            onShowModeMenu(false)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun BoxScope.LocalVisualizationTopEndControls(
    playback: PlaybackState,
    showVizMenu: Boolean,
    onShowVizMenu: (Boolean) -> Unit,
    vizLabels: List<String>,
    onSetVisualization: (Int) -> Unit,
    onSetCanonizerFinishOutSong: (Boolean) -> Unit,
    onSetWubMachineLoop: (Boolean) -> Unit
) {
    when (playback.playMode) {
        PlaybackMode.Autocanonizer -> {
            VisualizationCheckboxControl(
                checked = playback.canonizerFinishOutSong,
                label = stringResource(R.string.playback_finish_track),
                onToggle = { onSetCanonizerFinishOutSong(!playback.canonizerFinishOutSong) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            )
            return
        }
        PlaybackMode.WubMachine -> {
            VisualizationCheckboxControl(
                checked = playback.wubMachine.loop,
                label = stringResource(R.string.playback_loop_track),
                onToggle = { onSetWubMachineLoop(!playback.wubMachine.loop) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            )
            return
        }
        PlaybackMode.Jukebox -> Unit
    }
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(8.dp)
    ) {
        OutlinedButton(
            onClick = { onShowVizMenu(true) },
            colors = pillOutlinedButtonColors(),
            border = pillButtonBorder(),
            shape = PillShape,
            contentPadding = SmallButtonPadding,
            modifier = Modifier
                .height(SmallButtonHeight)
                .onboardingTarget(OnboardingTarget.VisualizationPicker, SmallPillVisualSize)
        ) {
            Text(
                vizLabels.getOrNull(playback.activeVizIndex) ?: stringResource(R.string.playback_select_visualization),
                style = MaterialTheme.typography.labelSmall
            )
            Icon(
                imageVector = Icons.Filled.ArrowDropDown,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
        }
        DropdownMenu(
            expanded = showVizMenu,
            onDismissRequest = { onShowVizMenu(false) }
        ) {
            vizLabels.forEachIndexed { index, label ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        onSetVisualization(index)
                        onShowVizMenu(false)
                    }
                )
            }
        }
    }
}

// Transport lives in the persistent playback bar; the viz overlay keeps only
// the playlist and fullscreen shortcuts.
@Composable
private fun BoxScope.LocalVisualizationBottomControls(
    playlist: JukeboxPlaylistState,
    onOpenPlaylist: () -> Unit,
    onOpenFullscreen: () -> Unit
) {
    val showPlaylistControls = shouldShowPlaylistControls(playlist)
    Row(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (showPlaylistControls && shouldShowActivePlaylistControls(playlist)) {
            SquareIconButton(
                onClick = onOpenPlaylist,
                modifier = Modifier.size(SmallButtonHeight)
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.QueueMusic,
                    contentDescription = stringResource(R.string.common_playlist),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        SquareIconButton(
            onClick = onOpenFullscreen,
            modifier = Modifier.size(SmallButtonHeight)
        ) {
            Icon(
                Icons.Default.Fullscreen,
                contentDescription = stringResource(R.string.playback_fullscreen),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

internal fun shouldShowAutocanonizerCursorTimes(playback: PlaybackState): Boolean {
    return playback.playMode == PlaybackMode.Autocanonizer && !playback.isCasting
}

internal fun shouldShowWubMachineCursorTime(playback: PlaybackState): Boolean {
    return playback.playMode == PlaybackMode.WubMachine && !playback.isCasting && playback.wubReady
}

@Composable
private fun WubMachineCursorTimeRow(state: WubMachineUiState) {
    val position = formatCursorTime(state.positionSeconds)
    val total = formatCursorTime(state.durationSeconds)
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val description = stringResource(R.string.a11y_remix_position, position, total)
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.semantics { contentDescription = description }
    ) {
        Text(position, color = MaterialTheme.colorScheme.onBackground)
        Text("/", color = mutedColor)
        Text(total, color = mutedColor)
    }
}

/** The checkbox-with-label control the non-jukebox modes put in the viz corner. */
@Composable
internal fun VisualizationCheckboxControl(
    checked: Boolean,
    label: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val themeTokens = LocalThemeTokens.current
    // At most half the overlay width, so a long label wraps before it reaches the mode picker on the left.
    Row(
        modifier = modifier.fillMaxWidth(0.5f),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        SquareIconButton(
            onClick = onToggle,
            modifier = Modifier.size(SmallButtonHeight)
        ) {
            Icon(
                imageVector = if (checked) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                contentDescription = stringResource(
                    if (checked) R.string.a11y_disable_option else R.string.a11y_enable_option,
                    label
                ),
                tint = themeTokens.accent,
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
private fun AutocanonizerCursorTimeRow(state: AutocanonizerUiState) {
    val tokens = LocalThemeTokens.current
    val mainTime = formatCursorTime(state.mainSeconds)
    val otherTime = formatCursorTime(state.otherSeconds)
    val totalTime = formatCursorTime(state.trackDurationSeconds)
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val description = stringResource(R.string.a11y_canon_positions, mainTime, otherTime, totalTime)

    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.semantics { contentDescription = description }
    ) {
        Text(mainTime, color = tokens.canonMain)
        Text("–", color = mutedColor)
        Text(otherTime, color = tokens.canonOther)
        Text("/", color = mutedColor)
        Text(totalTime, color = mutedColor)
    }
}

internal enum class ListenContentMode {
    Cast,
    LocalReady,
    Empty,
    None
}

internal fun resolveListenContentMode(playback: PlaybackState): ListenContentMode {
    return when {
        playback.isCasting -> ListenContentMode.Cast
        // A render's progress (swing copy or Wub Machine remix) takes over the screen until it finishes.
        playback.isPreparingRenderedAudio() -> ListenContentMode.None
        // The loading screen plays out its steps before playback appears.
        playback.loadingShown -> ListenContentMode.None
        playback.audioLoaded && playback.analysisLoaded -> ListenContentMode.LocalReady
        !playback.analysisInFlight &&
            !playback.analysisCalculating &&
            !playback.audioLoading &&
            playback.analysisErrorMessage == null -> ListenContentMode.Empty
        else -> ListenContentMode.None
    }
}

// The spinner + percentage + message block of the cast screen's status area.
@Composable
internal fun LoadingProgressIndicator(
    progress: Int?,
    label: String?,
    showCancel: Boolean = false,
    onCancel: () -> Unit = {}
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(72.dp),
            contentAlignment = Alignment.Center
        ) {
            val themeTokens = LocalThemeTokens.current
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                color = themeTokens.onBackground,
                trackColor = themeTokens.onBackground.copy(alpha = 0.2f),
                strokeWidth = 2.dp
            )
        }
        if (progress != null) {
            Text(
                text = "${progress}%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (showCancel) {
            CompactTouchTarget {
                OutlinedButton(
                    onClick = onCancel,
                    colors = pillOutlinedButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.loading_cancel_analysis), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
internal fun LoadingStatus(
    loading: LiveLoading,
    onFinished: () -> Unit,
    trackTitle: String? = null,
    trackArtist: String? = null,
    playAfterLoaded: Boolean = false,
    showPlayAfterLoaded: Boolean = false,
    // Null shows the option without letting it change.
    onPlayAfterLoadedChange: ((Boolean) -> Unit)? = {},
    showCancel: Boolean = false,
    onCancel: () -> Unit = {}
) {
    val trackLine = trackTitle?.trim()?.takeIf { it.isNotBlank() }?.let { titleWithArtist(it, trackArtist?.trim()) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // A new task or track starts its own pacing.
        key(loading.task, loading.key) {
            LoadingProgress(loading = loading, onFinished = onFinished, heading = trackLine)
        }
        if (showPlayAfterLoaded) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = playAfterLoaded,
                    onCheckedChange = onPlayAfterLoadedChange
                )
                Text(
                    text = stringResource(R.string.loading_play_when_ready),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (showCancel) {
            CompactTouchTarget {
                OutlinedButton(
                    onClick = onCancel,
                    colors = pillOutlinedButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_cancel), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
