package com.foreverjukebox.app.ui

import com.foreverjukebox.app.engine.AnchorParam
import com.foreverjukebox.app.engine.CustomAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TuningCapturePolicyTest {

    @Test
    fun capturesEngineTuningOnDeviceInEveryMode() {
        PlaybackMode.entries.forEach { mode ->
            val state = UiState(playback = PlaybackState(playMode = mode, isCasting = false))

            assertEquals(mode.name, "jb=1&thresh=45", tuningParamsForCurrentTrack(state) { "jb=1&thresh=45" })
        }
    }

    @Test
    fun capturesReceiverTuningInsteadOfEngineWhileCasting() {
        // While casting the local engine is reset and never sees cast tuning edits; the
        // favorite must be built from the receiver-reported tuning state.
        val state = UiState(
            playback = PlaybackState(
                playMode = PlaybackMode.Jukebox,
                isCasting = true,
                castAudioModeWireValue = "daycore"
            ),
            tuning = TuningState(
                threshold = 31,
                computedThreshold = 29,
                justBackwards = true,
                deletedEdgeIds = listOf(4, 9),
                anchor = AnchorParam.EdgeId(12)
            )
        )
        var engineCalls = 0

        val params = tuningParamsForCurrentTrack(state) {
            engineCalls++
            "stale-engine-params"
        }

        assertEquals("jb=1&thresh=31&d=4,9&ab=12&am=daycore", params)
        assertEquals(0, engineCalls)
    }

    @Test
    fun capturesCastIntensityWhileCasting() {
        val state = UiState(
            playback = PlaybackState(
                playMode = PlaybackMode.Jukebox,
                isCasting = true,
                castAudioModeWireValue = "daycore",
                castAudioModeIntensity = 150
            ),
            tuning = TuningState(justBackwards = true)
        )

        val params = tuningParamsForCurrentTrack(state) { "stale-engine-params" }

        assertEquals("jb=1&am=daycore&ai=150", params)
    }

    @Test
    fun omitsDefaultOrUnsupportedCastIntensityWhileCasting() {
        val defaultIntensity = UiState(
            playback = PlaybackState(
                playMode = PlaybackMode.Jukebox,
                isCasting = true,
                castAudioModeWireValue = "daycore",
                castAudioModeIntensity = 100
            ),
            tuning = TuningState(justBackwards = true)
        )
        val nonIntensityMode = UiState(
            playback = PlaybackState(
                playMode = PlaybackMode.Jukebox,
                isCasting = true,
                castAudioModeWireValue = "lofi",
                castAudioModeIntensity = 150
            ),
            tuning = TuningState(justBackwards = true)
        )

        assertEquals(
            "jb=1&am=daycore",
            tuningParamsForCurrentTrack(defaultIntensity) { "stale-engine-params" }
        )
        assertEquals(
            "jb=1&am=lofi",
            tuningParamsForCurrentTrack(nonIntensityMode) { "stale-engine-params" }
        )
    }

    @Test
    fun capturesNullWhileCastingWithDefaultTuning() {
        val state = UiState(
            playback = PlaybackState(
                playMode = PlaybackMode.Jukebox,
                isCasting = true,
                castAudioModeWireValue = JukeboxAudioMode.Off.wireValue
            ),
            tuning = TuningState()
        )

        val params = tuningParamsForCurrentTrack(state) { "stale-engine-params" }

        assertNull(params)
    }

    @Test
    fun castLoadTuningIsTheLoadParamsOverDefaultsWithTheDisplayFlagsKept() {
        val trackA = TuningState(
            threshold = 30,
            computedThreshold = 27,
            minProb = 5,
            justBackwards = true,
            deletedEdgeIds = listOf(4, 9),
            anchor = AnchorParam.Custom(CustomAnchor(120, 40)),
            highlightAnchorBranch = true,
            highlightUpcomingJump = false
        )

        assertEquals(
            TuningState(
                removeSequential = true,
                deletedEdgeIds = listOf(2),
                anchor = AnchorParam.EdgeId(5),
                highlightAnchorBranch = true,
                highlightUpcomingJump = false
            ),
            tuningForCastLoad(trackA, TuningParamsCodec.parse("sq=0&d=2&ab=5"))
        )
        assertEquals(
            TuningState(highlightAnchorBranch = true, highlightUpcomingJump = false),
            tuningForCastLoad(trackA, null)
        )
    }

    @Test
    fun captureDuringACastTrackChangeSavesTheNewTrackTuning() {
        val trackA = "aaaa111122223333"
        val trackB = "bbbb444455556666"
        val playingA = UiState(
            playback = PlaybackState(isCasting = true, lastJobId = trackA, castAudioModeWireValue = "lofi"),
            tuning = TuningState(
                threshold = 30,
                deletedEdgeIds = listOf(4, 9),
                anchor = AnchorParam.Custom(CustomAnchor(120, 40))
            )
        )
        val loadB = TuningParamsCodec.parse(TuningParamsCodec.buildCastLoadPayload("jb=1&am=nightcore"))
        // What a cast load of track B writes before the transfer starts.
        val loadingB = playingA.copy(
            playback = playingA.playback.copy(
                lastJobId = trackB,
                castTransfer = CastTransfer.WaitingForReceiver(trackB),
                castAudioModeWireValue = loadB?.audioMode?.wireValue ?: "off"
            ),
            tuning = tuningForCastLoad(playingA.tuning, loadB)
        )
        val statusA = CastStatusMessage(
            jobId = trackA,
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = 400,
            totalBranches = 30,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = null,
            tuning = CastTuningStatus(
                justBackwards = false,
                justLongBranches = false,
                minLongBranchPercent = 0,
                removeSequentialBranches = false,
                threshold = 30,
                computedThreshold = 30,
                branchProbability = CastBranchProbabilityStatus(18, 50, 10),
                deletedEdgeIds = listOf(4, 9),
                anchor = AnchorParam.Custom(CustomAnchor(120, 40)),
                audioModeWireValue = "lofi"
            )
        )

        val afterStatusA = reduceCastStatus(loadingB, statusA)

        assertEquals(trackB, afterStatusA.playback.lastJobId)
        assertEquals("jb=1&am=nightcore", tuningParamsForCurrentTrack(afterStatusA) { null })
    }

    @Test
    fun castCaptureKeepsASavedModeTheReceiverCannotPlay() {
        val state = UiState(
            playback = PlaybackState(
                isCasting = true,
                castSupportedAudioModes = listOf(AudioModeOption("off", UiText.Raw("Off"))),
                castAudioModeWireValue = "off"
            ),
            tuning = TuningState(justBackwards = false)
        )

        assertEquals("am=swing", tuningParamsForCurrentTrack(state, "jb=1&am=swing") { null })
        assertNull(tuningParamsForCurrentTrack(state) { null })
    }

    @Test
    fun captureKeepsASavedModeThisAppCannotPlayWhileTheTuningIsEquivalent() {
        val saved = "am=instrumental&jb=1&d=4"
        val onDevice = UiState(playback = PlaybackState(playMode = PlaybackMode.Autocanonizer))
        val casting = UiState(
            playback = PlaybackState(isCasting = true),
            tuning = TuningState(justBackwards = true, deletedEdgeIds = listOf(4))
        )

        assertEquals(saved, tuningParamsForCurrentTrack(onDevice, saved) { "jb=1&d=4" })
        assertEquals("jb=1&d=4,9", tuningParamsForCurrentTrack(onDevice, saved) { "jb=1&d=4,9" })
        assertNull(tuningParamsForCurrentTrack(onDevice, saved) { null })
        assertEquals(saved, tuningParamsForCurrentTrack(casting, saved) { null })
    }

    @Test
    fun captureDropsASavedStringWithNoKnownKey() {
        assertNull(tuningParamsForCurrentTrack(UiState(), "ah=1") { null })
    }

    @Test
    fun castCaptureSavesAReceiverModeThisAppDoesNotKnow() {
        val state = UiState(
            playback = PlaybackState(isCasting = true, castAudioModeWireValue = "instrumental"),
            tuning = TuningState(justBackwards = true)
        )

        assertEquals("jb=1&am=instrumental", tuningParamsForCurrentTrack(state, "jb=1") { null })
    }
}
