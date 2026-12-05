package com.foreverjukebox.app.ui.onboarding

import androidx.annotation.StringRes
import com.foreverjukebox.app.R
import com.foreverjukebox.app.ui.TabId

/** A control the onboarding tour can point at. */
enum class OnboardingTarget {
    CompletedAnalysis,
    AddAudio,
    PlaybackMode,
    VisualizationPicker,
    ToolRow,
    Tuning,
    TrackInfo,
    Export,
    TuningThreshold,
    TuningMinJumpDistance,
    TuningBranchProbability,
    TuningAudioModeTab
}

/**
 * The onboarding release this build ships. Raise it when a release adds a tour, and give that tour
 * the new number as its [OnboardingTourId.sinceVersion].
 */
const val ONBOARDING_VERSION = 1

/** Where a tour runs: an app tab, or a dialog that hosts its own tour. */
enum class OnboardingScreen { Home, Jukebox, Dialog }

/**
 * A tour runs on one [screen] and is shown at most once. [storageKey] identifies the tour on disk
 * and never changes, so a tour that gains, loses or rewords steps is not shown again to anyone who
 * has finished it. [sinceVersion] is the [ONBOARDING_VERSION] that introduced the tour.
 */
enum class OnboardingTourId(val storageKey: String, val sinceVersion: Int, val screen: OnboardingScreen) {
    Entry("entry", 1, OnboardingScreen.Home),
    Playback("playback", 1, OnboardingScreen.Jukebox),
    Tuning("tuning", 1, OnboardingScreen.Dialog);

    companion object {
        fun fromStorageKey(key: String?): OnboardingTourId? = entries.firstOrNull { it.storageKey == key }
    }
}

/**
 * What the user has done with onboarding. [baselineVersion] is the [ONBOARDING_VERSION] of the first
 * run that recorded onboarding, so a tour added in a later release is never pushed on someone who
 * already used the app. Skipping is final and covers tours added later too.
 */
data class OnboardingRecord(
    val completed: Set<OnboardingTourId>,
    val skipped: Boolean,
    val baselineVersion: Int
) {
    fun isDone(tour: OnboardingTourId): Boolean =
        skipped || tour in completed || tour.sinceVersion > baselineVersion
}

/** A control inside a step's target that the step names and explains. */
data class OnboardingCallout(
    val target: OnboardingTarget,
    @param:StringRes val label: Int,
    @param:StringRes val description: Int
)

/**
 * One stop on a tour. [touchThrough] leaves the highlighted control usable during the step; a
 * control where a stray tap changes a setting, such as a slider, turns it off.
 */
data class OnboardingStep(
    val target: OnboardingTarget,
    @param:StringRes val title: Int,
    @param:StringRes val body: Int,
    val callouts: List<OnboardingCallout> = emptyList(),
    val touchThrough: Boolean = true
)

data class OnboardingProgress(val tour: OnboardingTourId, val stepIndex: Int)

object OnboardingTours {
    private val entry = listOf(
        OnboardingStep(
            target = OnboardingTarget.CompletedAnalysis,
            title = R.string.onboarding_entry_tracks_title,
            body = R.string.onboarding_entry_tracks_body
        ),
        OnboardingStep(
            target = OnboardingTarget.AddAudio,
            title = R.string.onboarding_entry_add_audio_title,
            body = R.string.onboarding_entry_add_audio_body
        )
    )

    private val playback = listOf(
        OnboardingStep(
            target = OnboardingTarget.PlaybackMode,
            title = R.string.onboarding_playback_mode_title,
            body = R.string.onboarding_playback_mode_body
        ),
        OnboardingStep(
            target = OnboardingTarget.VisualizationPicker,
            title = R.string.onboarding_playback_viz_title,
            body = R.string.onboarding_playback_viz_body
        ),
        OnboardingStep(
            target = OnboardingTarget.ToolRow,
            title = R.string.onboarding_playback_tools_title,
            body = R.string.onboarding_playback_tools_body,
            callouts = listOf(
                OnboardingCallout(
                    target = OnboardingTarget.Tuning,
                    label = R.string.playback_tune,
                    description = R.string.onboarding_tools_tune_description
                ),
                OnboardingCallout(
                    target = OnboardingTarget.TrackInfo,
                    label = R.string.common_info,
                    description = R.string.onboarding_tools_info_description
                ),
                OnboardingCallout(
                    target = OnboardingTarget.Export,
                    label = R.string.onboarding_tools_export,
                    description = R.string.onboarding_tools_export_description
                )
            )
        )
    )

    private val tuning = listOf(
        OnboardingStep(
            target = OnboardingTarget.TuningThreshold,
            title = R.string.onboarding_tuning_threshold_title,
            body = R.string.onboarding_tuning_threshold_body,
            touchThrough = false
        ),
        OnboardingStep(
            target = OnboardingTarget.TuningMinJumpDistance,
            title = R.string.onboarding_tuning_min_jump_title,
            body = R.string.onboarding_tuning_min_jump_body,
            touchThrough = false
        ),
        OnboardingStep(
            target = OnboardingTarget.TuningBranchProbability,
            title = R.string.onboarding_tuning_branch_probability_title,
            body = R.string.onboarding_tuning_branch_probability_body,
            touchThrough = false
        ),
        OnboardingStep(
            target = OnboardingTarget.TuningAudioModeTab,
            title = R.string.onboarding_tuning_audio_modes_title,
            body = R.string.onboarding_tuning_audio_modes_body
        )
    )

    fun steps(tour: OnboardingTourId): List<OnboardingStep> = when (tour) {
        OnboardingTourId.Entry -> entry
        OnboardingTourId.Playback -> playback
        OnboardingTourId.Tuning -> tuning
    }
}

/** True when the screen a tour belongs to is on screen and interactive. Dialog tours are false. */
fun isTourScreenActive(
    tour: OnboardingTourId,
    activeTab: TabId,
    twoPane: Boolean,
    playbackReady: Boolean
): Boolean =
    when (tour.screen) {
        OnboardingScreen.Home -> activeTab == TabId.Input
        OnboardingScreen.Jukebox -> (twoPane || activeTab == TabId.Play) && playbackReady
        OnboardingScreen.Dialog -> false
    }

/** The first of [candidates] to start automatically; null when none applies or [running] is one of them. */
fun resolveTourToStart(
    candidates: Collection<OnboardingTourId>,
    record: OnboardingRecord,
    placed: Set<OnboardingTarget>,
    running: OnboardingTourId? = null
): OnboardingTourId? = if (running in candidates) {
    null
} else {
    candidates.firstOrNull { tour -> !record.isDone(tour) && firstPlacedStep(tour, 0, placed) != null }
}

/** The first step at or after [from] whose target is on screen. */
fun firstPlacedStep(tour: OnboardingTourId, from: Int, placed: Set<OnboardingTarget>): Int? {
    val steps = OnboardingTours.steps(tour)
    return (from until steps.size).firstOrNull { steps[it].target in placed }
}
