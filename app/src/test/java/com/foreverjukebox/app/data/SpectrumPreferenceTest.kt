package com.foreverjukebox.app.data

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.foreverjukebox.app.ui.PlaybackState
import com.foreverjukebox.app.ui.UiState
import com.foreverjukebox.app.ui.stateAfterModeChangeReset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpectrumPreferenceTest {

    @Test
    fun spectrumIsOffWhenUnsetLikeTheWebDefault() {
        assertFalse(readSpectrumEnabled(emptyPreferences()))
        assertFalse(PlaybackState().spectrumEnabled)
    }

    @Test
    fun storedValueRoundTrips() {
        val prefs = mutablePreferencesOf()

        writeSpectrumEnabled(prefs, true)
        assertTrue(readSpectrumEnabled(prefs))

        writeSpectrumEnabled(prefs, false)
        assertFalse(readSpectrumEnabled(prefs))
    }

    @Test
    fun modeChangeResetKeepsTheSpectrumToggle() {
        val current = UiState(playback = PlaybackState(spectrumEnabled = true))

        val reset = stateAfterModeChangeReset(current, AppMode.Local, castEnabled = false)

        assertTrue(reset.playback.spectrumEnabled)
    }
}
