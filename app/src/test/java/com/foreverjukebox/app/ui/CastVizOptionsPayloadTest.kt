package com.foreverjukebox.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CastVizOptionsPayloadTest {

    @Test
    fun loadCustomDataCarriesBothVizOptions() {
        assertEquals(
            """{"fingerprint":"abc","tuningParams":"jb=1","vizIndex":2,"spectrum":true,"upcomingJump":false,"anchorHighlight":true}""",
            buildCastLoadCustomData(
                "abc",
                "jb=1",
                2,
                spectrum = true,
                upcomingJump = false,
                anchorHighlight = true,
                debug = false
            )
        )
        assertEquals(
            """{"fingerprint":"abc","spectrum":false,"upcomingJump":true,"anchorHighlight":false,"debug":true}""",
            buildCastLoadCustomData(
                "abc",
                null,
                null,
                spectrum = false,
                upcomingJump = true,
                anchorHighlight = false,
                debug = true
            )
        )
    }

    @Test
    fun setVizOptionsCarriesOnlyTheGivenOptions() {
        assertEquals(
            """{"type":"setVizOptions","spectrum":true}""",
            buildSetVizOptionsMessage(spectrum = true, upcomingJump = null)
        )
        assertEquals(
            """{"type":"setVizOptions","upcomingJump":false}""",
            buildSetVizOptionsMessage(spectrum = null, upcomingJump = false)
        )
        assertEquals(
            """{"type":"setVizOptions","spectrum":false,"upcomingJump":true}""",
            buildSetVizOptionsMessage(spectrum = false, upcomingJump = true)
        )
        assertEquals(
            """{"type":"setVizOptions","anchorHighlight":true}""",
            buildSetVizOptionsMessage(spectrum = null, upcomingJump = null, anchorHighlight = true)
        )
    }

    @Test
    fun loadVizOptionsComeFromTheStateGiven() {
        val state = UiState(
            playback = PlaybackState(activeVizIndex = 3, spectrumEnabled = true),
            tuning = TuningState(highlightUpcomingJump = false, highlightAnchorBranch = true)
        )

        assertEquals(
            CastLoadVizOptions(vizIndex = 3, spectrum = true, upcomingJump = false, anchorHighlight = true),
            castLoadVizOptions(state)
        )
    }

    @Test
    fun loadVizOptionsFollowAChangeMadeAfterTheCastRequest() {
        var state = UiState(playback = PlaybackState(spectrumEnabled = false))
        val getState = { state }
        val atRequest = castLoadVizOptions(getState())

        state = state.copy(playback = state.playback.copy(spectrumEnabled = true, activeVizIndex = 6))

        assertEquals(false, atRequest.spectrum)
        assertEquals(true, castLoadVizOptions(getState()).spectrum)
        assertEquals(6, castLoadVizOptions(getState()).vizIndex)
    }
}
