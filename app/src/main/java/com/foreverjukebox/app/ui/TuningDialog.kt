package com.foreverjukebox.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foreverjukebox.app.R
import com.foreverjukebox.app.engine.MIN_THRESHOLD
import com.foreverjukebox.app.ui.onboarding.OnboardingDialog
import com.foreverjukebox.app.ui.onboarding.OnboardingTarget
import com.foreverjukebox.app.ui.onboarding.OnboardingTourId
import com.foreverjukebox.app.ui.onboarding.onboardingTarget
import kotlin.math.roundToInt

internal val MIN_JUMP_DISTANCE_OPTIONS = listOf(0, 5, 10, 20, 30)

internal fun minJumpDistancePercentForIndex(index: Int): Int {
    return MIN_JUMP_DISTANCE_OPTIONS[index.coerceIn(MIN_JUMP_DISTANCE_OPTIONS.indices)]
}

/** Rounded, not truncated: a slider stop that lands a hair under its index still reads as it. */
internal fun minJumpDistancePercentForSliderValue(value: Float): Int {
    return minJumpDistancePercentForIndex(value.roundToInt())
}

internal fun minJumpDistanceIndexForPercent(percent: Int): Int {
    return MIN_JUMP_DISTANCE_OPTIONS.indexOf(percent).coerceAtLeast(0)
}

internal fun minimumJumpDistanceLabel(percent: Int): UiText {
    return if (percent == 0) {
        UiText.Res(R.string.tuning_any_distance)
    } else {
        UiText.Res(R.string.tuning_percent_of_track, percent)
    }
}

private enum class TuningDialogTab(@param:StringRes val title: Int) {
    Tuning(R.string.tuning_title),
    AudioMode(R.string.tuning_audio_mode)
}

private val TuningDialogContentHeight = 420.dp

/**
 * The threshold to apply, or null for auto.
 *
 * The slider cannot show "auto" — it always displays the number the track resolved to — so moving
 * it to that number is the same as never having moved it, and building the graph from either gives
 * the same result. Returning the control there is how the user gets back to auto.
 *
 * [thresholdMoved] is what separates that from a threshold already pinned to the same number when
 * the dialog opened: applying an unrelated change must leave such a pin exactly as it was found.
 */
internal fun chosenThresholdOrAuto(
    threshold: Int,
    thresholdChosen: Boolean,
    thresholdMoved: Boolean,
    computedThreshold: Int?
): Int? {
    return when {
        !thresholdChosen -> null
        thresholdMoved && threshold == computedThreshold -> null
        else -> threshold
    }
}

/**
 * The Tuning tab's controls in the units TuningState stores, with the threshold already resolved
 * through [chosenThresholdOrAuto]. Compared against the form as it opened to tell whether the user
 * has edited anything; highlightAnchorBranch is a sticky preference and is left out.
 */
internal data class BranchTuningForm(
    val threshold: Int?,
    val minProb: Int,
    val maxProb: Int,
    val ramp: Int,
    val justBackwards: Boolean,
    val minJumpDistancePercent: Int,
    val removeSequential: Boolean
)

/**
 * The form as the dialog opens, normalized the way the controls hold it: the probability range is
 * ordered, and a min jump distance off the slider's stops lands on the stop the slider shows.
 */
internal fun openedBranchTuningForm(
    initialThreshold: Int?,
    initialMinProb: Int,
    initialMaxProb: Int,
    initialRamp: Int,
    initialJustBackwards: Boolean,
    initialMinJumpDistancePercent: Int,
    initialRemoveSequential: Boolean
): BranchTuningForm {
    return BranchTuningForm(
        threshold = initialThreshold,
        minProb = minOf(initialMinProb, initialMaxProb),
        maxProb = maxOf(initialMinProb, initialMaxProb),
        ramp = initialRamp,
        justBackwards = initialJustBackwards,
        minJumpDistancePercent = minJumpDistancePercentForIndex(
            minJumpDistanceIndexForPercent(initialMinJumpDistancePercent)
        ),
        removeSequential = initialRemoveSequential
    )
}

/** The form as the controls currently stand, in the same units Apply would commit. */
internal fun editedBranchTuningForm(
    threshold: Float,
    thresholdChosen: Boolean,
    thresholdMoved: Boolean,
    computedThreshold: Int?,
    probRange: ClosedFloatingPointRange<Float>,
    ramp: Float,
    justBackwards: Boolean,
    minJumpIndex: Float,
    removeSequential: Boolean
): BranchTuningForm {
    return BranchTuningForm(
        threshold = chosenThresholdOrAuto(
            threshold = threshold.toInt(),
            thresholdChosen = thresholdChosen,
            thresholdMoved = thresholdMoved,
            computedThreshold = computedThreshold
        ),
        minProb = probRange.start.roundToInt(),
        maxProb = probRange.endInclusive.roundToInt(),
        ramp = ramp.roundToInt(),
        justBackwards = justBackwards,
        minJumpDistancePercent = minJumpDistancePercentForSliderValue(minJumpIndex),
        removeSequential = removeSequential
    )
}

internal fun audioModeResetVisible(appliedWireValue: String, formWireValue: String): Boolean {
    return !isAudioModeOff(appliedWireValue) || !isAudioModeOff(formWireValue)
}

@Composable
@Suppress("AssignedValueIsNeverRead")
fun TuningDialog(
    initialThreshold: Int?,
    computedThreshold: Int?,
    initialMinProb: Int,
    initialMaxProb: Int,
    initialRamp: Int,
    initialHighlightAnchorBranch: Boolean,
    initialJustBackwards: Boolean,
    initialMinJumpDistancePercent: Int,
    initialRemoveSequential: Boolean,
    initialAudioModeWireValue: String,
    initialAudioModeIntensity: Int,
    audioModeOptions: List<AudioModeOption>,
    isAudioModePickerEnabled: Boolean,
    branchTuningNonDefault: Boolean,
    onDismiss: () -> Unit,
    onResetBranchTuning: () -> Unit,
    onResetAudioMode: () -> Unit,
    onApply: (
        threshold: Int?,
        minProb: Double,
        maxProb: Double,
        ramp: Double,
        highlightAnchorBranch: Boolean,
        justBackwards: Boolean,
        minJumpDistancePercent: Int,
        removeSequentialBranches: Boolean,
        audioModeWireValue: String,
        audioModeIntensity: Int
    ) -> Unit
) {
    var selectedTab by rememberSaveable { mutableStateOf(TuningDialogTab.Tuning) }
    // The slider always shows a number, so an unset threshold displays what the track resolved to.
    var threshold by rememberSaveable(initialThreshold, computedThreshold) {
        mutableFloatStateOf((initialThreshold ?: computedThreshold ?: MIN_THRESHOLD).toFloat())
    }
    // Moving the control is the choice; until then the threshold stays the track's own.
    var thresholdChosen by rememberSaveable(initialThreshold) { mutableStateOf(initialThreshold != null) }
    var thresholdMoved by rememberSaveable(initialThreshold, computedThreshold) { mutableStateOf(false) }
    var probRange by rememberSaveable(
        initialMinProb,
        initialMaxProb,
        stateSaver = listSaver({ listOf(it.start, it.endInclusive) }, { it[0]..it[1] })
    ) {
        mutableStateOf(
            initialMinProb.toFloat().coerceAtMost(initialMaxProb.toFloat())..
                initialMaxProb.toFloat().coerceAtLeast(initialMinProb.toFloat())
        )
    }
    var ramp by rememberSaveable(initialRamp) { mutableFloatStateOf(initialRamp.toFloat()) }
    var highlightAnchorBranch by rememberSaveable(initialHighlightAnchorBranch) {
        mutableStateOf(initialHighlightAnchorBranch)
    }
    var justBackwards by rememberSaveable(initialJustBackwards) { mutableStateOf(initialJustBackwards) }
    var minJumpIndex by rememberSaveable(initialMinJumpDistancePercent) {
        mutableFloatStateOf(
            minJumpDistanceIndexForPercent(initialMinJumpDistancePercent).toFloat()
        )
    }
    var removeSequential by rememberSaveable(initialRemoveSequential) { mutableStateOf(initialRemoveSequential) }
    var audioModeWireValue by rememberSaveable(initialAudioModeWireValue) {
        mutableStateOf(initialAudioModeWireValue)
    }
    var audioModeIntensity by rememberSaveable(initialAudioModeIntensity) {
        mutableFloatStateOf(AudioModeIntensity.clamp(initialAudioModeIntensity).toFloat())
    }
    val selectedMinJumpDistancePercent =
        minJumpDistancePercentForSliderValue(minJumpIndex)
    val openedForm = openedBranchTuningForm(
        initialThreshold = initialThreshold,
        initialMinProb = initialMinProb,
        initialMaxProb = initialMaxProb,
        initialRamp = initialRamp,
        initialJustBackwards = initialJustBackwards,
        initialMinJumpDistancePercent = initialMinJumpDistancePercent,
        initialRemoveSequential = initialRemoveSequential
    )
    val editedForm = editedBranchTuningForm(
        threshold = threshold,
        thresholdChosen = thresholdChosen,
        thresholdMoved = thresholdMoved,
        computedThreshold = computedThreshold,
        probRange = probRange,
        ramp = ramp,
        justBackwards = justBackwards,
        minJumpIndex = minJumpIndex,
        removeSequential = removeSequential
    )
    // Reset shows only when pressing it would change something: applied settings that differ
    // from the defaults, or edits made since the dialog opened.
    val showReset = when (selectedTab) {
        TuningDialogTab.Tuning ->
            branchTuningNonDefault || editedForm != openedForm
        TuningDialogTab.AudioMode ->
            audioModeResetVisible(initialAudioModeWireValue, audioModeWireValue)
    }

    OnboardingDialog(OnboardingTourId.Tuning, onDismissRequest = onDismiss) {
        Surface(
            shape = SurfaceShape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PrimaryTabRow(
                    selectedTabIndex = selectedTab.ordinal,
                    containerColor = Color.Transparent
                ) {
                    TuningDialogTab.entries.forEach { tab ->
                        Tab(
                            selected = tab == selectedTab,
                            onClick = { selectedTab = tab },
                            modifier = if (tab == TuningDialogTab.AudioMode) {
                                Modifier.onboardingTarget(OnboardingTarget.TuningAudioModeTab)
                            } else {
                                Modifier
                            },
                            text = { Text(stringResource(tab.title), style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(TuningDialogContentHeight)
                ) {
                    when (selectedTab) {
                        TuningDialogTab.Tuning -> TuningTabContent(
                            threshold = threshold,
                            onThresholdChange = {
                                threshold = it
                                thresholdChosen = true
                                thresholdMoved = true
                            },
                            minJumpIndex = minJumpIndex,
                            onMinJumpIndexChange = { minJumpIndex = it },
                            selectedMinJumpDistancePercent = selectedMinJumpDistancePercent,
                            probRange = probRange,
                            onProbRangeChange = { probRange = it },
                            ramp = ramp,
                            onRampChange = { ramp = it },
                            justBackwards = justBackwards,
                            onJustBackwardsChange = { justBackwards = it },
                            removeSequential = removeSequential,
                            onRemoveSequentialChange = { removeSequential = it },
                            highlightAnchorBranch = highlightAnchorBranch,
                            onHighlightAnchorBranchChange = { highlightAnchorBranch = it }
                        )
                        TuningDialogTab.AudioMode -> AudioModeTabContent(
                            audioModeOptions = audioModeOptions,
                            isPickerEnabled = isAudioModePickerEnabled,
                            selectedWireValue = audioModeWireValue,
                            onSelectWireValue = { wireValue ->
                                if (wireValue != audioModeWireValue) {
                                    audioModeWireValue = wireValue
                                    audioModeIntensity = if (wireValue == initialAudioModeWireValue) {
                                        AudioModeIntensity.clamp(initialAudioModeIntensity).toFloat()
                                    } else {
                                        AudioModeIntensity.DEFAULT.toFloat()
                                    }
                                }
                            },
                            intensity = audioModeIntensity,
                            onIntensityChange = { audioModeIntensity = it }
                        )
                    }
                }
                CompactTouchTarget {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.Start,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // The row stays when empty so Close and Apply keep their place on the right.
                            if (showReset) {
                                OutlinedButton(
                                    onClick = {
                                        when (selectedTab) {
                                            TuningDialogTab.Tuning -> onResetBranchTuning()
                                            TuningDialogTab.AudioMode -> onResetAudioMode()
                                        }
                                        onDismiss()
                                    },
                                    colors = pillOutlinedButtonColors(),
                                    border = pillButtonBorder(),
                                    shape = PillShape,
                                    contentPadding = SmallButtonPadding,
                                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                                ) {
                                    Text(
                                        stringResource(R.string.common_reset),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.weight(2f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                colors = pillOutlinedButtonColors(),
                                border = pillButtonBorder(),
                                shape = PillShape,
                                contentPadding = SmallButtonPadding,
                                modifier = Modifier.heightIn(min = SmallButtonHeight)
                            ) {
                                Text(
                                    stringResource(R.string.common_close),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            Button(
                                onClick = {
                                    onApply(
                                        chosenThresholdOrAuto(
                                            threshold = threshold.toInt(),
                                            thresholdChosen = thresholdChosen,
                                            thresholdMoved = thresholdMoved,
                                            computedThreshold = computedThreshold
                                        ),
                                        probRange.start / 100.0,
                                        probRange.endInclusive / 100.0,
                                        ramp / 500.0,
                                        highlightAnchorBranch,
                                        justBackwards,
                                        selectedMinJumpDistancePercent,
                                        removeSequential,
                                        audioModeWireValue,
                                        audioModeIntensity.toInt()
                                    )
                                    onDismiss()
                                },
                                colors = pillButtonColors(),
                                border = pillButtonBorder(),
                                shape = PillShape,
                                contentPadding = SmallButtonPadding,
                                modifier = Modifier.heightIn(min = SmallButtonHeight)
                            ) {
                                Text(
                                    stringResource(R.string.common_apply),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TuningTabContent(
    threshold: Float,
    onThresholdChange: (Float) -> Unit,
    minJumpIndex: Float,
    onMinJumpIndexChange: (Float) -> Unit,
    selectedMinJumpDistancePercent: Int,
    probRange: ClosedFloatingPointRange<Float>,
    onProbRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    ramp: Float,
    onRampChange: (Float) -> Unit,
    justBackwards: Boolean,
    onJustBackwardsChange: (Boolean) -> Unit,
    removeSequential: Boolean,
    onRemoveSequentialChange: (Boolean) -> Unit,
    highlightAnchorBranch: Boolean,
    onHighlightAnchorBranchChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TuningControlGroup(OnboardingTarget.TuningThreshold) {
            SliderLabelRow(stringResource(R.string.tuning_similarity_threshold), "${threshold.toInt()}")
            Slider(
                value = threshold,
                onValueChange = onThresholdChange,
                valueRange = 2f..80f,
                steps = 77
            )
        }
        TuningControlGroup(OnboardingTarget.TuningMinJumpDistance) {
            SliderLabelRow(
                stringResource(R.string.tuning_min_jump_distance),
                minimumJumpDistanceLabel(selectedMinJumpDistancePercent).resolve()
            )
            Slider(
                value = minJumpIndex,
                onValueChange = onMinJumpIndexChange,
                valueRange = 0f..4f,
                steps = 3
            )
        }
        TuningControlGroup(OnboardingTarget.TuningBranchProbability) {
            SliderLabelRow(
                stringResource(R.string.tuning_probability),
                "${probRange.start.toInt()}–${probRange.endInclusive.toInt()}%"
            )
            RangeSlider(
                value = probRange,
                onValueChange = onProbRangeChange,
                valueRange = 0f..100f,
                steps = 49
            )
        }
        SliderLabelRow(stringResource(R.string.tuning_ramp_speed), "${ramp.toInt()}%")
        Slider(
            value = ramp,
            onValueChange = onRampChange,
            valueRange = 0f..100f,
            steps = 49
        )
        LabeledSwitchRow(
            label = stringResource(R.string.tuning_only_reverse),
            checked = justBackwards,
            onCheckedChange = onJustBackwardsChange
        )
        LabeledSwitchRow(
            label = stringResource(R.string.tuning_remove_sequential),
            checked = removeSequential,
            onCheckedChange = onRemoveSequentialChange
        )
        LabeledSwitchRow(
            label = stringResource(R.string.tuning_highlight_anchor),
            checked = highlightAnchorBranch,
            onCheckedChange = onHighlightAnchorBranchChange
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioModeTabContent(
    audioModeOptions: List<AudioModeOption>,
    isPickerEnabled: Boolean,
    selectedWireValue: String,
    onSelectWireValue: (String) -> Unit,
    intensity: Float,
    onIntensityChange: (Float) -> Unit
) {
    // When casting to a receiver with no supported modes there is nothing to list,
    // so the local options render as the disabled picker.
    val chipOptions = audioModeOptions.ifEmpty { localAudioModeOptions }
    val selectedSupportsIntensity =
        JukeboxAudioMode.fromWireValue(selectedWireValue)?.supportsIntensity == true

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            chipOptions.forEach { option ->
                FilterChip(
                    selected = option.wireValue == selectedWireValue,
                    onClick = { onSelectWireValue(option.wireValue) },
                    enabled = isPickerEnabled,
                    label = { Text(option.label.resolve(), style = MaterialTheme.typography.labelSmall) },
                    shape = PillShape
                )
            }
        }
        if (!isPickerEnabled) {
            Text(
                stringResource(R.string.tuning_audio_mode_unsupported),
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (selectedSupportsIntensity) {
            SliderLabelRow(stringResource(R.string.tuning_audio_intensity), "${intensity.toInt()}%")
            Slider(
                value = intensity,
                onValueChange = onIntensityChange,
                valueRange = AudioModeIntensity.MIN.toFloat()..AudioModeIntensity.MAX.toFloat(),
                steps = AudioModeIntensity.MAX - AudioModeIntensity.MIN - 1
            )
        }
    }
}

/** A label and its slider, kept as one tour target with the tab's usual spacing between them. */
@Composable
private fun TuningControlGroup(target: OnboardingTarget, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.onboardingTarget(target),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        content()
    }
}

@Composable
private fun SliderLabelRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Weighting the label lets long values ("Any distance") keep a single line.
        Text(label, modifier = Modifier.weight(1f))
        Text(value, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun LabeledSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Weighting the label keeps the switch on screen; a long label wraps.
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
