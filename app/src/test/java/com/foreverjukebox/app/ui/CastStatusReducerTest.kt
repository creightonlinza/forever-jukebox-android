package com.foreverjukebox.app.ui

import com.foreverjukebox.app.R
import com.foreverjukebox.app.engine.AnchorParam
import com.foreverjukebox.app.engine.CustomAnchor
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastStatusReducerTest {

    @Test
    fun parseCastStatusMessageRejectsInvalidPayloads() {
        assertNull(parseCastStatusMessage("not-json"))
        assertNull(parseCastStatusMessage("""{"type":"ping"}"""))
    }

    @Test
    fun parseCastStatusMessageReadsTheFullAnchorBeforeTheLegacyBranchId() {
        fun anchorOf(tuningJson: String) = parseCastStatusMessage(
            """{"type":"status","jobId":"0123456789abcdef0123456789abcdef","tuning":{"branchProbability":{},$tuningJson}}"""
        )?.tuning?.anchor
        assertEquals(
            AnchorParam.Custom(CustomAnchor(289, 23)),
            anchorOf(""""anchorBranchId":null,"anchor":"289-23"""")
        )
        assertEquals(AnchorParam.EdgeId(12), anchorOf(""""anchorBranchId":12,"anchor":"12""""))
        assertEquals(AnchorParam.EdgeId(7), anchorOf(""""anchorBranchId":7"""))
        assertNull(anchorOf(""""anchorBranchId":null,"anchor":null"""))
    }

    @Test
    fun parseCastStatusMessageParsesKnownFields() {
        val createdAt = "2026-04-17T00:57:46.945271+00:00"
        val parsed = parseCastStatusMessage(
            """
            {
              "type":"status",
              "jobId":"0123456789abcdef0123456789abcdef",
              "createdAt":"$createdAt",
              "title":"Track",
              "artist":"Artist",
              "trackDurationSeconds":212.4,
              "totalBeats":512,
              "totalBranches":73,
              "isPlaying":true,
              "isLoading":false,
              "playbackState":"playing",
              "error":"",
              "errorCode":"cast_track_too_long",
              "activeVizIndex":4,
              "supportedAudioModes":[
                {"wireValue":" off ","label":" Off "},
                {"wireValue":"daycore","label":"Daycore"},
                {"wireValue":"daycore","label":"Duplicate Daycore"},
                {"wireValue":"","label":"Ignored"},
                {"wireValue":"future_mode","label":"Future Mode"},
                {"wireValue":"blank_label","label":" "}
              ],
              "tuning":{
                "justBackwards":true,
                "justLongBranches":true,
                "minLongBranchPercent":30,
                "removeSequentialBranches":true,
                "threshold":28,
                "computedThreshold":31,
                "branchProbability":{
                  "minPercent":12,
                  "maxPercent":45,
                  "deltaPercent":20
                },
                "deletedEdgeIds":[2,5],
                "anchorBranchId":128,
                "audioMode":"daycore"
              }
            }
            """.trimIndent()
        )
        assertNotNull(parsed)
        assertEquals("0123456789abcdef0123456789abcdef", parsed?.jobId)
        assertEquals(createdAt, parsed?.createdAt)
        assertEquals("Track", parsed?.title)
        assertEquals("Artist", parsed?.artist)
        assertEquals(212.4, parsed?.trackDurationSeconds ?: 0.0, 0.0001)
        assertEquals(512, parsed?.totalBeats)
        assertEquals(73, parsed?.totalBranches)
        assertTrue(parsed?.isPlaying == true)
        assertFalse(parsed?.isLoading == true)
        assertEquals("playing", parsed?.playbackState)
        assertEquals("", parsed?.error)
        assertEquals("cast_track_too_long", parsed?.errorCode)
        assertEquals(4, parsed?.activeVizIndex)
        assertEquals(
            listOf(
                AudioModeOption("off", UiText.Res(R.string.common_off)),
                AudioModeOption("daycore", UiText.Res(R.string.audio_modes_daycore)),
                AudioModeOption("future_mode", UiText.Raw("Future Mode"))
            ),
            parsed?.supportedAudioModes
        )
        assertEquals("daycore", parsed?.tuning?.audioModeWireValue)
        assertEquals(28, parsed?.tuning?.threshold)
        assertEquals(31, parsed?.tuning?.computedThreshold)
        assertEquals(12, parsed?.tuning?.branchProbability?.minPercent)
        assertEquals(45, parsed?.tuning?.branchProbability?.maxPercent)
        assertEquals(20, parsed?.tuning?.branchProbability?.deltaPercent)
        assertEquals(listOf(2, 5), parsed?.tuning?.deletedEdgeIds)
        assertEquals(AnchorParam.EdgeId(128), parsed?.tuning?.anchor)
        assertTrue(parsed?.tuning?.justBackwards == true)
        assertEquals(30, parsed?.tuning?.minLongBranchPercent)
    }

    @Test
    fun receiverThresholdIsMirroredAsIntentRatherThanResolved() {
        fun statusWithTuning(tuningFields: String): CastStatusMessage? {
            return parseCastStatusMessage(
                """
                {
                  "type":"status",
                  "tuning":{
                    "branchProbability":{},
                    $tuningFields
                  }
                }
                """.trimIndent()
            )
        }

        // The receiver reports no threshold when it is choosing one per track. That is the whole
        // signal, so it is kept as-is rather than filled in from the value it resolved to.
        val auto = statusWithTuning(""""threshold":null,"computedThreshold":45""")
        val chosen = statusWithTuning(""""threshold":45,"computedThreshold":45""")
        val absent = statusWithTuning(""""computedThreshold":45""")
        val belowRange = statusWithTuning(""""threshold":1,"computedThreshold":45""")
        val aboveRange = statusWithTuning(""""threshold":500,"computedThreshold":45""")

        assertNull(auto?.tuning?.threshold)
        assertEquals(45, auto?.tuning?.computedThreshold)
        assertEquals(45, chosen?.tuning?.threshold)
        assertNull(absent?.tuning?.threshold)
        assertNull(belowRange?.tuning?.threshold)
        assertEquals(80, aboveRange?.tuning?.threshold)
    }

    @Test
    fun parseCastStatusMessageParsesAudioModeIntensity() {
        fun statusWithTuning(tuningFields: String): CastStatusMessage? {
            return parseCastStatusMessage(
                """
                {
                  "type":"status",
                  "tuning":{
                    "branchProbability":{},
                    $tuningFields
                  }
                }
                """.trimIndent()
            )
        }

        val present = statusWithTuning(""""audioMode":"nightcore","audioModeIntensity":150""")
        val absent = statusWithTuning(""""audioMode":"nightcore"""")
        val nonIntensityMode = statusWithTuning(""""audioMode":"lofi","audioModeIntensity":150""")
        val clamped = statusWithTuning(""""audioMode":"nightcore","audioModeIntensity":400""")

        assertEquals(150, present?.tuning?.audioModeIntensity)
        assertEquals(100, absent?.tuning?.audioModeIntensity)
        assertEquals(100, nonIntensityMode?.tuning?.audioModeIntensity)
        assertEquals(150, clamped?.tuning?.audioModeIntensity)
    }

    @Test
    fun parseCastStatusMessageFallsBackForOlderReceiverBranchStatus() {
        val enabled = parseCastStatusMessage(
            """
            {
              "type":"status",
              "tuning":{
                "justLongBranches":true,
                "branchProbability":{}
              }
            }
            """.trimIndent()
        )
        val disabled = parseCastStatusMessage(
            """
            {
              "type":"status",
              "tuning":{
                "justLongBranches":false,
                "branchProbability":{}
              }
            }
            """.trimIndent()
        )

        assertEquals(20, enabled?.tuning?.minLongBranchPercent)
        assertEquals(0, disabled?.tuning?.minLongBranchPercent)
    }

    @Test
    fun parseCastStatusMessageIgnoresBranchPercentWhileLongBranchesAreOff() {
        val parsed = parseCastStatusMessage(
            """
            {
              "type":"status",
              "tuning":{
                "justLongBranches":false,
                "minLongBranchPercent":5,
                "branchProbability":{}
              }
            }
            """.trimIndent()
        )

        assertEquals(0, parsed?.tuning?.minLongBranchPercent)
    }

    @Test
    fun parseCastStatusMessageRejectsInvalidBranchPercentBeforeLegacyFallback() {
        val parsed = parseCastStatusMessage(
            """
            {
              "type":"status",
              "tuning":{
                "justLongBranches":true,
                "minLongBranchPercent":15,
                "branchProbability":{}
              }
            }
            """.trimIndent()
        )

        assertEquals(20, parsed?.tuning?.minLongBranchPercent)
    }

    @Test
    fun parseCastStatusMessageParsesLoadingSupportedAudioModesWithoutTuning() {
        val parsed = parseCastStatusMessage(
            """
            {
              "type":"status",
              "isLoading":true,
              "playbackState":"loading",
              "supportedAudioModes":[
                {"wireValue":"off","label":"Off"},
                {"wireValue":"cowbell","label":"More Cowbell"}
              ],
              "tuning":null
            }
            """.trimIndent()
        )

        assertNotNull(parsed)
        assertTrue(parsed?.isLoading == true)
        assertNull(parsed?.tuning)
        assertEquals(
            listOf(
                AudioModeOption("off", UiText.Res(R.string.common_off)),
                AudioModeOption("cowbell", UiText.Res(R.string.audio_modes_cowbell))
            ),
            parsed?.supportedAudioModes
        )
    }

    @Test
    fun parseCastStatusMessageDropsMalformedSupportedAudioModes() {
        val parsed = parseCastStatusMessage(
            """
            {
              "type":"status",
              "supportedAudioModes":[
                {"wireValue":"","label":"Blank Wire"},
                {"wireValue":"lofi","label":""},
                "not-an-object"
              ]
            }
            """.trimIndent()
        )

        assertNotNull(parsed)
        assertEquals(emptyList<AudioModeOption>(), parsed?.supportedAudioModes)
    }

    @Test
    fun parseCastStatusMessageKeepsNullTuning() {
        val parsed = parseCastStatusMessage(
            """
            {
              "type":"status",
              "tuning":null
            }
            """.trimIndent()
        )
        assertNotNull(parsed)
        assertNull(parsed?.tuning)
    }

    @Test
    fun parseCastStatusMessageParsesSnakeCaseErrorCode() {
        val parsed = parseCastStatusMessage(
            """
            {
              "type":"status",
              "error_code":"cast_track_too_long"
            }
            """.trimIndent()
        )
        assertNotNull(parsed)
        assertEquals("cast_track_too_long", parsed?.errorCode)
    }

    @Test
    fun parseCastStatusMessageParsesCamelCaseJobAndCreatedAtFields() {
        val parsed = parseCastStatusMessage(
            """
            {
              "type":"status",
              "jobId":"0123456789abcdef0123456789abcdef",
              "createdAt":"2026-04-17T00:57:46.945271+00:00"
            }
            """.trimIndent()
        )

        assertNotNull(parsed)
        assertEquals("0123456789abcdef0123456789abcdef", parsed?.jobId)
        assertEquals("2026-04-17T00:57:46.945271+00:00", parsed?.createdAt)
    }

    @Test
    fun reduceCastStatusKeepsRunningDuringLoadingState() {
        val current = UiState(
            playback = PlaybackState(
                isRunning = true,
                hasDisplayTitle = true,
                trackTitle = "Old Track",
                trackArtist = "Old Artist",
                lastYouTubeId = "old_song",
                activeVizIndex = 2,
                analysisErrorMessage = UiText.Raw("Previous error")
            ),
            tuning = TuningState(threshold = 22)
        )
        val status = CastStatusMessage(
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = false,
            isLoading = false,
            playbackState = "loading",
            error = "",
            activeVizIndex = 4,
        )

        val next = reduceCastStatus(current, status)

        assertTrue(next.playback.isRunning)
        assertTrue(next.playback.isCastLoading)
        // analysisInFlight is owned by the local analysis pipeline; receiver loading must not set it.
        assertFalse(next.playback.analysisInFlight)
        assertEquals("old_song", next.playback.lastYouTubeId)
        assertNull(next.playback.lastJobId)
        assertEquals(4, next.playback.activeVizIndex)
        assertEquals("Old Track", next.playback.trackTitle)
        assertEquals("Old Artist", next.playback.trackArtist)
        assertEquals(UiText.Raw("Previous error"), next.playback.analysisErrorMessage)
        assertEquals(22, next.tuning.threshold)
    }

    @Test
    fun reduceCastStatusAppliesPlayingStateMetadataAndThreshold() {
        val current = UiState(
            playback = PlaybackState(
                isRunning = false,
                activeVizIndex = 1
            ),
            tuning = TuningState(threshold = 8)
        )
        val status = CastStatusMessage(
            createdAt = serverTimestampMinutesAgo(minutesAgo = 3),
            title = "New Song",
            artist = "New Artist",
            trackDurationSeconds = 189.5,
            totalBeats = 640,
            totalBranches = 82,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 3,
            tuning = castTuning(threshold = 31)
        )

        val next = reduceCastStatus(current, status)

        assertTrue(next.playback.isRunning)
        assertFalse(next.playback.analysisInFlight)
        assertEquals("New Song", next.playback.trackTitle)
        assertEquals("New Artist", next.playback.trackArtist)
        assertFalse(next.playback.isPaused)
        assertEquals(189.5, next.playback.trackDurationSeconds ?: 0.0, 0.0001)
        assertEquals(640, next.playback.castTotalBeats)
        assertEquals(82, next.playback.castTotalBranches)
        assertNull(next.playback.lastYouTubeId)
        assertNull(next.playback.lastJobId)
        assertEquals(3, next.playback.activeVizIndex)
        assertEquals(31, next.tuning.threshold)
    }

    @Test
    fun reduceCastStatusAppliesReceiverTuningAndAudioMode() {
        val current = UiState(
            playback = PlaybackState(
                isRunning = true,
                hasDisplayTitle = true,
                trackTitle = "Old Song",
                jukeboxAudioMode = JukeboxAudioMode.Off
            ),
            tuning = TuningState(threshold = 8)
        )
        val status = CastStatusMessage(
            createdAt = serverTimestampMinutesAgo(minutesAgo = 3),
            title = "New Song",
            artist = "New Artist",
            trackDurationSeconds = 189.5,
            totalBeats = 640,
            totalBranches = 82,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 3,
            supportedAudioModes = supportedAudioModes(),
            tuning = castTuning(
                justBackwards = true,
                minLongBranchPercent = 30,
                removeSequentialBranches = true,
                threshold = 31,
                computedThreshold = 29,
                minPercent = 12,
                maxPercent = 45,
                deltaPercent = 20,
                deletedEdgeIds = listOf(4, 9),
                anchor = AnchorParam.EdgeId(128),
                audioMode = JukeboxAudioMode.Daycore
            )
        )

        val next = reduceCastStatus(current, status)

        assertEquals(JukeboxAudioMode.Daycore, next.playback.jukeboxAudioMode)
        assertEquals("daycore", next.playback.castAudioModeWireValue)
        assertEquals(supportedAudioModes(), next.playback.castSupportedAudioModes)
        assertEquals(31, next.tuning.threshold)
        assertEquals(29, next.tuning.computedThreshold)
        assertEquals(12, next.tuning.minProb)
        assertEquals(45, next.tuning.maxProb)
        assertEquals(20, next.tuning.ramp)
        assertTrue(next.tuning.justBackwards)
        assertEquals(30, next.tuning.minJumpDistancePercent)
        assertTrue(next.tuning.removeSequential)
        assertEquals(listOf(4, 9), next.tuning.deletedEdgeIds)
        assertEquals(AnchorParam.EdgeId(128), next.tuning.anchor)
    }

    @Test
    fun reduceCastStatusKeepsReceiverOnlyAudioMode() {
        val current = UiState(
            playback = PlaybackState(
                isRunning = true,
                trackTitle = "Old Song",
                jukeboxAudioMode = JukeboxAudioMode.Off
            )
        )
        val status = CastStatusMessage(
            createdAt = serverTimestampMinutesAgo(minutesAgo = 3),
            title = "New Song",
            artist = "New Artist",
            trackDurationSeconds = 189.5,
            totalBeats = 640,
            totalBranches = 82,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 3,
            supportedAudioModes = listOf(
                AudioModeOption("off", UiText.Raw("Off")),
                AudioModeOption("future_mode", UiText.Raw("Future Mode"))
            ),
            tuning = castTuning(audioModeWireValue = "future_mode")
        )

        val next = reduceCastStatus(current, status)

        assertEquals(JukeboxAudioMode.Off, next.playback.jukeboxAudioMode)
        assertEquals("future_mode", next.playback.castAudioModeWireValue)
    }

    @Test
    fun reduceCastStatusTracksAudioModeIntensity() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                isRunning = true,
                castAudioModeWireValue = "nightcore",
                castAudioModeIntensity = 100
            )
        )
        val status = CastStatusMessage(
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = null,
            tuning = castTuning(
                audioMode = JukeboxAudioMode.Nightcore,
                audioModeIntensity = 150
            )
        )

        val next = reduceCastStatus(current, status)

        assertEquals(150, next.playback.castAudioModeIntensity)
        assertEquals(150, next.playback.jukeboxAudioModeIntensity)
    }

    @Test
    fun reduceCastStatusCarriesIntensityForwardWhenTuningMissing() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                castAudioModeWireValue = "nightcore",
                castAudioModeIntensity = 150
            )
        )
        val status = CastStatusMessage(
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = null,
            tuning = null
        )

        val next = reduceCastStatus(current, status)

        assertEquals(150, next.playback.castAudioModeIntensity)
    }

    @Test
    fun reduceCastStatusClearsSupportedAudioModesWhenStatusOmitsValidOptions() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                castSupportedAudioModes = supportedAudioModes(),
                castAudioModeWireValue = "cowbell",
                hasDisplayTitle = true,
                trackTitle = "Song"
            )
        )
        val status = CastStatusMessage(
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = null,
            tuning = castTuning(audioMode = JukeboxAudioMode.Cowbell)
        )

        val next = reduceCastStatus(current, status)

        assertEquals(emptyList<AudioModeOption>(), next.playback.castSupportedAudioModes)
        assertEquals("cowbell", next.playback.castAudioModeWireValue)
    }

    @Test
    fun reduceCastStatusDoesNotHydrateTuningWhenReceiverTuningIsNull() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                isRunning = true,
                lastJobId = "job_1",
                jukeboxAudioMode = JukeboxAudioMode.Lofi,
                castAudioModeWireValue = JukeboxAudioMode.Lofi.wireValue
            ),
            tuning = TuningState(threshold = 42, justBackwards = true)
        )
        val status = CastStatusMessage(
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = null
        )

        val next = reduceCastStatus(current, status)

        assertEquals(JukeboxAudioMode.Lofi, next.playback.jukeboxAudioMode)
        assertEquals(42, next.tuning.threshold)
        assertTrue(next.tuning.justBackwards)
        assertTrue(next.playback.castReceiverDetailsReady())
    }

    @Test
    fun reduceCastStatusAppliesErrorAndRejectsInvalidVizIndex() {
        val current = UiState(
            playback = PlaybackState(
                isRunning = true,
                activeVizIndex = 5
            ),
            tuning = TuningState(threshold = 19)
        )
        val status = CastStatusMessage(
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = true,
            isLoading = false,
            playbackState = "error",
            error = "Receiver error",
            activeVizIndex = 99,
        )

        val next = reduceCastStatus(current, status)

        assertFalse(next.playback.isRunning)
        assertFalse(next.playback.isPaused)
        assertFalse(next.playback.analysisInFlight)
        assertEquals(UiText.Raw("Receiver error"), next.playback.analysisErrorMessage)
        assertEquals(5, next.playback.activeVizIndex)
        assertEquals(19, next.tuning.threshold)
    }

    @Test
    fun reduceCastStatusFallsBackToRawFlagsForUnknownPlaybackState() {
        val current = UiState(
            playback = PlaybackState(isRunning = true)
        )
        val loadingStatus = CastStatusMessage(
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = false,
            isLoading = true,
            playbackState = "mystery",
            error = "",
            activeVizIndex = null,
        )
        val loadedPausedStatus = loadingStatus.copy(
            isLoading = false,
            isPlaying = false
        )

        val loading = reduceCastStatus(current, loadingStatus)
        val loadedPaused = reduceCastStatus(current, loadedPausedStatus)

        assertTrue(loading.playback.isCastLoading)
        assertTrue(loading.playback.isRunning)
        assertFalse(loadedPaused.playback.isCastLoading)
        assertFalse(loadedPaused.playback.isRunning)
    }

    @Test
    fun reduceCastStatusTracksCastLoadingFromReceiverState() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                analysisInFlight = true,
                isRunning = true,
                hasDisplayTitle = true,
                lastYouTubeId = "new_song",
                activeVizIndex = 2
            ),
            tuning = TuningState(threshold = 24)
        )
        val loading = CastStatusMessage(
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = false,
            isLoading = true,
            playbackState = "loading",
            error = "",
            activeVizIndex = 4,
        )

        val next = reduceCastStatus(current, loading)

        assertTrue(next.playback.isCastLoading)
        // A running local analysis is preserved across receiver statuses.
        assertTrue(next.playback.analysisInFlight)
    }

    @Test
    fun reduceCastStatusClearsCastLoadingWhenReceiverIsReady() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                analysisInFlight = true,
                isRunning = true,
                lastYouTubeId = "new_song",
                isCastLoading = true,
                hasDisplayTitle = true
            )
        )
        val ready = CastStatusMessage(
            createdAt = serverTimestampMinutesAgo(minutesAgo = 2),
            title = "Loaded Song",
            artist = "Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, ready)

        assertFalse(next.playback.isCastLoading)
        // Receiver readiness never clears a running local analysis; that's the analysis pipeline's job.
        assertTrue(next.playback.analysisInFlight)
        assertTrue(next.playback.isRunning)
        assertFalse(next.playback.isPaused)
        assertEquals(201.0, next.playback.trackDurationSeconds ?: 0.0, 0.0001)
        assertEquals(480, next.playback.castTotalBeats)
        assertEquals(56, next.playback.castTotalBranches)
    }

    @Test
    fun reduceCastStatusMarksPausedWhenReceiverReportsPausedState() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                isRunning = true,
                isPaused = false,
                lastYouTubeId = "new_song"
            )
        )
        val paused = CastStatusMessage(
            title = "Loaded Song",
            artist = "Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = false,
            isLoading = false,
            playbackState = "paused",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, paused)

        assertFalse(next.playback.isRunning)
        assertTrue(next.playback.isPaused)
        assertFalse(next.playback.analysisInFlight)
    }

    @Test
    fun reduceCastStatusKeepsExistingAppMetadataWhenReceiverSendsDifferentValues() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                trackTitle = "App Track",
                trackArtist = "App Artist",
                hasDisplayTitle = true,
                lastYouTubeId = "abc123def45"
            )
        )
        val status = CastStatusMessage(
            createdAt = serverTimestampMinutesAgo(minutesAgo = 1),
            title = "Receiver Track",
            artist = "Receiver Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status)

        assertEquals("App Track", next.playback.trackTitle)
        assertEquals("App Artist", next.playback.trackArtist)
    }

    @Test
    fun reduceCastStatusAppliesReceiverMetadataForMatchingJobWithoutCreatedAt() {
        // Relay upload mode: receiver statuses carry no server createdAt, but a matching jobId is
        // enough to accept per-track metadata. Delete stays disabled without createdAt.
        val jobId = "0123456789abcdef0123456789abcdef"
        val previousCreatedAtEpochMs = OffsetDateTime.now(ZoneOffset.UTC)
            .minusDays(10)
            .toInstant()
            .toEpochMilli()
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                isCastLoading = true,
                lastJobId = jobId,
                lastTrackCreatedAtEpochMs = previousCreatedAtEpochMs,
                deleteEligible = true,
                trackTitle = "Stealth",
                trackArtist = "Bad Religion",
                hasDisplayTitle = true,
                trackDurationSeconds = null,
                castTotalBeats = null,
                castTotalBranches = null
            )
        )
        val status = CastStatusMessage(
            jobId = jobId,
            createdAt = null,
            title = "Gangnam Style (강남스타일)",
            artist = "PSY",
            trackDurationSeconds = 219.50566893424036,
            totalBeats = 475,
            totalBranches = 173,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status)

        assertEquals("Stealth", next.playback.trackTitle)
        assertEquals("Bad Religion", next.playback.trackArtist)
        assertEquals(219.50566893424036, next.playback.trackDurationSeconds ?: 0.0, 0.0001)
        assertEquals(475, next.playback.castTotalBeats)
        assertEquals(173, next.playback.castTotalBranches)
        assertNull(next.playback.lastTrackCreatedAtEpochMs)
        assertFalse(next.playback.deleteEligible)
    }

    @Test
    fun reduceCastStatusIgnoresReceiverMetadataForMismatchedJobId() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = "aaaa111122223333",
                trackTitle = null,
                trackArtist = null,
                trackDurationSeconds = 180.0,
                castTotalBeats = 400,
                castTotalBranches = 40
            )
        )
        val status = CastStatusMessage(
            jobId = "cccc777788889999",
            createdAt = serverTimestampMinutesAgo(minutesAgo = 1),
            title = "Other Track",
            artist = "Other Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status)

        assertNull(next.playback.trackTitle)
        assertNull(next.playback.trackArtist)
        assertEquals(180.0, next.playback.trackDurationSeconds ?: 0.0, 0.0001)
        assertEquals(400, next.playback.castTotalBeats)
        assertEquals(40, next.playback.castTotalBranches)
    }

    @Test
    fun reduceCastStatusBackfillsTitleForMatchingJobWithoutCreatedAt() {
        val jobId = "0123456789abcdef0123456789abcdef"
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                isCastLoading = false,
                lastJobId = jobId,
                lastTrackCreatedAtEpochMs = OffsetDateTime.now(ZoneOffset.UTC)
                    .minusMinutes(5)
                    .toInstant()
                    .toEpochMilli(),
                trackTitle = null,
                trackArtist = null,
            )
        )
        val status = CastStatusMessage(
            jobId = jobId,
            createdAt = null,
            title = "Receiver Track",
            artist = "Receiver Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status)

        assertEquals("Receiver Track", next.playback.trackTitle)
        assertEquals("Receiver Artist", next.playback.trackArtist)
        assertEquals(201.0, next.playback.trackDurationSeconds ?: 0.0, 0.0001)
        assertEquals(480, next.playback.castTotalBeats)
        assertEquals(56, next.playback.castTotalBranches)
    }

    @Test
    fun reduceCastStatusBackfillsMissingMetadataFromReceiver() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                trackTitle = null,
                trackArtist = null,
                lastYouTubeId = null
            )
        )
        val status = CastStatusMessage(
            createdAt = serverTimestampMinutesAgo(minutesAgo = 1),
            title = "Receiver Track",
            artist = "Receiver Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status)

        assertEquals("Receiver Track", next.playback.trackTitle)
        assertEquals("Receiver Artist", next.playback.trackArtist)
        assertTrue(next.playback.hasDisplayTitle)
        assertNull(next.playback.lastYouTubeId)
    }

    @Test
    fun reduceCastStatusEnablesDeleteForRecentCreatedAtWithJobId() {
        val jobId = "0123456789abcdef0123456789abcdef"
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                deleteEligible = false
            )
        )
        val status = CastStatusMessage(
            jobId = jobId,
            createdAt = serverTimestampMinutesAgo(minutesAgo = 5),
            title = "Track",
            artist = "Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status, hasDeleteToken = { it == jobId })

        assertTrue(next.playback.deleteEligible)
        assertEquals(jobId, next.playback.lastJobId)
    }

    @Test
    fun reduceCastStatusDisablesDeleteForRecentJobWithoutToken() {
        val jobId = "0123456789abcdef0123456789abcdef"
        val current = UiState(playback = PlaybackState(isCasting = true))
        val status = CastStatusMessage(
            jobId = jobId,
            createdAt = serverTimestampMinutesAgo(minutesAgo = 5),
            title = "Track",
            artist = "Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status, hasDeleteToken = { false })

        assertFalse(next.playback.deleteEligible)
    }

    @Test
    fun reduceCastStatusDisablesDeleteWhenCreatedAtMissing() {
        val jobId = "0123456789abcdef0123456789abcdef"
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = jobId,
                deleteEligible = true
            )
        )
        val status = CastStatusMessage(
            jobId = jobId,
            createdAt = null,
            title = "Track",
            artist = "Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status)

        assertFalse(next.playback.deleteEligible)
    }

    @Test
    fun reduceCastStatusRetainsCreatedAtAcrossStatusUpdatesForSameJob() {
        val jobId = "0123456789abcdef0123456789abcdef"
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = jobId,
                lastTrackCreatedAtEpochMs = OffsetDateTime.now(ZoneOffset.UTC)
                    .minusMinutes(2)
                    .toInstant()
                    .toEpochMilli(),
                deleteEligible = true
            )
        )
        val status = CastStatusMessage(
            jobId = jobId,
            createdAt = null,
            title = "Track",
            artist = "Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status, hasDeleteToken = { it == jobId })

        assertTrue(next.playback.deleteEligible)
        assertEquals(jobId, next.playback.lastJobId)
        assertEquals(
            current.playback.lastTrackCreatedAtEpochMs,
            next.playback.lastTrackCreatedAtEpochMs
        )
    }

    @Test
    fun reduceCastStatusKeepsExistingJobIdWhenStatusJobIdMissing() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = "0123456789abcdef0123456789abcdef"
            )
        )
        val status = CastStatusMessage(
            jobId = null,
            createdAt = null,
            title = "Track",
            artist = "Artist",
            trackDurationSeconds = 201.0,
            totalBeats = 480,
            totalBranches = 56,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 1,
        )

        val next = reduceCastStatus(current, status)

        assertEquals("0123456789abcdef0123456789abcdef", next.playback.lastJobId)
    }

    @Test
    fun reduceCastStatusPreservesTransferWhileOldTrackStillReportsStatus() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = "aaaa111122223333",
                castTransfer = CastTransfer.Uploading("bbbb444455556666", percent = 40)
            )
        )
        val oldTrackStatus = CastStatusMessage(
            jobId = "aaaa111122223333",
            title = "Old Song",
            artist = "Old Artist",
            trackDurationSeconds = 180.0,
            totalBeats = 400,
            totalBranches = 40,
            isPlaying = true,
            isLoading = false,
            playbackState = "playing",
            error = "",
            activeVizIndex = 0,
        )

        val next = reduceCastStatus(current, oldTrackStatus)

        assertEquals(
            CastTransfer.Uploading("bbbb444455556666", percent = 40),
            next.playback.castTransfer
        )
        assertNull(next.playback.trackTitle)
        assertNull(next.playback.trackDurationSeconds)
        assertNull(next.playback.castTotalBeats)
        assertNull(next.playback.castTotalBranches)
    }

    @Test
    fun reduceCastStatusClearsTransferWhenReceiverAcksTransferredTrack() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                castTransfer = CastTransfer.WaitingForReceiver("bbbb444455556666")
            )
        )
        val ackStatus = CastStatusMessage(
            jobId = "bbbb444455556666",
            title = "New Song",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = false,
            isLoading = true,
            playbackState = "loading",
            error = "",
            activeVizIndex = null,
        )

        val next = reduceCastStatus(current, ackStatus)

        assertNull(next.playback.castTransfer)
    }

    @Test
    fun reduceCastStatusClearsPreviousTrackMetadataWhenTransferredTrackAcks() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = "aaaa111122223333",
                trackDurationSeconds = 180.0,
                castTotalBeats = 400,
                castTotalBranches = 40,
                castTransfer = CastTransfer.WaitingForReceiver("bbbb444455556666")
            )
        )
        val ackStatus = CastStatusMessage(
            jobId = "bbbb444455556666",
            title = "New Song",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = false,
            isLoading = true,
            playbackState = "loading",
            error = "",
            activeVizIndex = null,
        )

        val next = reduceCastStatus(current, ackStatus)

        assertNull(next.playback.castTransfer)
        assertNull(next.playback.trackDurationSeconds)
        assertNull(next.playback.castTotalBeats)
        assertNull(next.playback.castTotalBranches)
        assertEquals("bbbb444455556666", next.playback.lastJobId)
    }

    @Test
    fun reduceCastStatusClearsTransferOnReceiverError() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                castTransfer = CastTransfer.WaitingForReceiver("bbbb444455556666")
            )
        )
        val errorStatus = CastStatusMessage(
            jobId = null,
            title = "",
            artist = "",
            trackDurationSeconds = null,
            totalBeats = null,
            totalBranches = null,
            isPlaying = false,
            isLoading = false,
            playbackState = "error",
            error = "Receiver exploded",
            activeVizIndex = null,
        )

        val next = reduceCastStatus(current, errorStatus)

        assertNull(next.playback.castTransfer)
        assertEquals(UiText.Raw("Receiver exploded"), next.playback.analysisErrorMessage)
    }

    @Test
    fun parseCastStatusMessageReadsVizOptionsOnlyAsBooleans() {
        fun parse(fields: String) = parseCastStatusMessage("""{"type":"status"$fields}""")
        val present = parse(""","spectrumEnabled":true,"upcomingJumpEnabled":false,"anchorHighlightEnabled":true""")
        assertEquals(true, present?.spectrumEnabled)
        assertEquals(false, present?.upcomingJumpEnabled)
        assertEquals(true, present?.anchorHighlightEnabled)
        val absent = parse("")
        assertNotNull(absent)
        assertNull(absent?.spectrumEnabled)
        assertNull(absent?.upcomingJumpEnabled)
        assertNull(absent?.anchorHighlightEnabled)
        listOf("\"true\"", "1", "null", "{}", "[true]").forEach { value ->
            val parsed = parse(
                ""","spectrumEnabled":$value,"upcomingJumpEnabled":$value,"anchorHighlightEnabled":$value"""
            )
            assertNotNull(value, parsed)
            assertNull(value, parsed?.spectrumEnabled)
            assertNull(value, parsed?.upcomingJumpEnabled)
            assertNull(value, parsed?.anchorHighlightEnabled)
        }
    }

    @Test
    fun reduceCastStatusAppliesReportedVizOptions() {
        val current = UiState(
            playback = PlaybackState(spectrumEnabled = false),
            tuning = TuningState(highlightUpcomingJump = true, highlightAnchorBranch = false)
        )
        val status = vizOptionsStatus(spectrumEnabled = true, upcomingJumpEnabled = false, anchorHighlightEnabled = true)

        val next = reduceCastStatus(current, status)

        assertTrue(next.playback.spectrumEnabled)
        assertFalse(next.tuning.highlightUpcomingJump)
        assertTrue(next.tuning.highlightAnchorBranch)
    }

    @Test
    fun reduceCastStatusKeepsVizOptionsTheReceiverDoesNotReport() {
        val current = UiState(
            playback = PlaybackState(spectrumEnabled = true),
            tuning = TuningState(highlightUpcomingJump = false, highlightAnchorBranch = true)
        )

        val next = reduceCastStatus(current, vizOptionsStatus(tuning = castTuning(threshold = 30)))

        assertTrue(next.playback.spectrumEnabled)
        assertFalse(next.tuning.highlightUpcomingJump)
        assertTrue(next.tuning.highlightAnchorBranch)
        assertEquals(30, next.tuning.threshold)
    }

    @Test
    fun reduceCastStatusAdoptsAnotherTrackIdAndItsTuningTogetherOutsideATransfer() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = "bbbb444455556666",
                castAudioModeWireValue = "off"
            ),
            tuning = TuningState(threshold = 40)
        )
        val otherTrack = vizOptionsStatus(
            jobId = "aaaa111122223333",
            tuning = castTuning(threshold = 30, deletedEdgeIds = listOf(3), audioMode = JukeboxAudioMode.Daycore)
        )

        val next = reduceCastStatus(current, otherTrack)

        assertEquals("aaaa111122223333", next.playback.lastJobId)
        assertEquals(30, next.tuning.threshold)
        assertEquals(listOf(3), next.tuning.deletedEdgeIds)
        assertEquals(JukeboxAudioMode.Daycore.wireValue, next.playback.castAudioModeWireValue)
    }

    @Test
    fun reduceCastStatusStartsAnotherTrackWithoutReportedTuningFromTheDefaults() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = "bbbb444455556666",
                jukeboxAudioMode = JukeboxAudioMode.Nightcore,
                castAudioModeWireValue = "nightcore",
                castAudioModeIntensity = 150
            ),
            tuning = TuningState(threshold = 40, deletedEdgeIds = listOf(3))
        )

        val next = reduceCastStatus(current, vizOptionsStatus(jobId = "aaaa111122223333"))

        assertNull(tuningParamsForCurrentTrack(next) { null })
        assertEquals(JukeboxAudioMode.Off, next.playback.jukeboxAudioMode)
        assertEquals(AudioModeIntensity.DEFAULT, next.playback.castAudioModeIntensity)
    }

    @Test
    fun reduceCastStatusIgnoresThePreviousTrackTuningDuringATransfer() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = "bbbb444455556666",
                castTransfer = CastTransfer.WaitingForReceiver("bbbb444455556666")
            ),
            tuning = TuningState(justBackwards = true)
        )
        val previousTrack = vizOptionsStatus(
            jobId = "aaaa111122223333",
            tuning = castTuning(threshold = 30, anchor = AnchorParam.EdgeId(7), audioMode = JukeboxAudioMode.Lofi)
        )

        val next = reduceCastStatus(current, previousTrack)

        assertEquals("bbbb444455556666", next.playback.lastJobId)
        assertEquals(TuningState(justBackwards = true), next.tuning)
        assertEquals(JukeboxAudioMode.Off.wireValue, next.playback.castAudioModeWireValue)
    }

    @Test
    fun reduceCastStatusMirrorsTuningOnRejoinWithoutAKnownTrack() {
        val current = UiState(playback = PlaybackState(isCasting = true, lastJobId = null))
        val status = vizOptionsStatus(
            jobId = "aaaa111122223333",
            tuning = castTuning(threshold = 30, audioMode = JukeboxAudioMode.Lofi)
        )

        val next = reduceCastStatus(current, status)

        assertEquals("aaaa111122223333", next.playback.lastJobId)
        assertEquals(30, next.tuning.threshold)
        assertEquals("lofi", next.playback.castAudioModeWireValue)
    }

    @Test
    fun reduceCastStatusClearsAReceiverErrorOnceTheSameTrackPlays() {
        val errored = reduceCastStatus(
            UiState(playback = PlaybackState(isCasting = true, lastJobId = "aaaa111122223333")),
            vizOptionsStatus(jobId = "aaaa111122223333").copy(playbackState = "error", error = "Tuning failed")
        )
        assertEquals(UiText.Raw("Tuning failed"), errored.playback.analysisErrorMessage)

        val otherTrack = reduceCastStatus(errored, vizOptionsStatus(jobId = "cccc777788889999"))
        assertEquals(UiText.Raw("Tuning failed"), otherTrack.playback.analysisErrorMessage)

        val recovered = reduceCastStatus(errored, vizOptionsStatus(jobId = "aaaa111122223333"))
        assertNull(recovered.playback.analysisErrorMessage)
        assertEquals("playing", recovered.playback.castPlaybackState)
    }

    @Test
    fun reduceCastStatusKeepsAnErrorTheReceiverDidNotReport() {
        val current = UiState(
            playback = PlaybackState(
                isCasting = true,
                lastJobId = "aaaa111122223333",
                castPlaybackState = "playing",
                analysisErrorMessage = UiText.Raw("Analysis failed")
            )
        )

        val next = reduceCastStatus(current, vizOptionsStatus(jobId = "aaaa111122223333"))

        assertEquals(UiText.Raw("Analysis failed"), next.playback.analysisErrorMessage)
    }

    private fun vizOptionsStatus(
        spectrumEnabled: Boolean? = null,
        upcomingJumpEnabled: Boolean? = null,
        anchorHighlightEnabled: Boolean? = null,
        tuning: CastTuningStatus? = null,
        jobId: String? = null
    ) = CastStatusMessage(
        jobId = jobId,
        title = "",
        artist = "",
        trackDurationSeconds = null,
        totalBeats = null,
        totalBranches = null,
        isPlaying = true,
        isLoading = false,
        playbackState = "playing",
        error = "",
        activeVizIndex = null,
        spectrumEnabled = spectrumEnabled,
        upcomingJumpEnabled = upcomingJumpEnabled,
        anchorHighlightEnabled = anchorHighlightEnabled,
        tuning = tuning
    )

    private fun serverTimestampMinutesAgo(minutesAgo: Long): String {
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSxxx")
        return OffsetDateTime.now(ZoneOffset.UTC)
            .minusMinutes(minutesAgo)
            .withNano(945_271_000)
            .format(formatter)
    }

    private fun castTuning(
        justBackwards: Boolean = false,
        justLongBranches: Boolean = false,
        minLongBranchPercent: Int = if (justLongBranches) 20 else 0,
        removeSequentialBranches: Boolean = false,
        threshold: Int? = null,
        computedThreshold: Int? = null,
        minPercent: Int = 18,
        maxPercent: Int = 50,
        deltaPercent: Int = 10,
        deletedEdgeIds: List<Int> = emptyList(),
        anchor: AnchorParam? = null,
        audioMode: JukeboxAudioMode = JukeboxAudioMode.Off,
        audioModeWireValue: String = audioMode.wireValue,
        audioModeIntensity: Int = AudioModeIntensity.DEFAULT
    ): CastTuningStatus {
        return CastTuningStatus(
            justBackwards = justBackwards,
            justLongBranches = justLongBranches,
            minLongBranchPercent = minLongBranchPercent,
            removeSequentialBranches = removeSequentialBranches,
            threshold = threshold,
            computedThreshold = computedThreshold,
            branchProbability = CastBranchProbabilityStatus(
                minPercent = minPercent,
                maxPercent = maxPercent,
                deltaPercent = deltaPercent
            ),
            deletedEdgeIds = deletedEdgeIds,
            anchor = anchor,
            audioModeWireValue = audioModeWireValue,
            audioModeIntensity = audioModeIntensity
        )
    }

    private fun supportedAudioModes(): List<AudioModeOption> {
        return listOf(
            AudioModeOption("off", UiText.Raw("Off")),
            AudioModeOption("daycore", UiText.Raw("Daycore")),
            AudioModeOption("cowbell", UiText.Raw("More Cowbell"))
        )
    }
}
