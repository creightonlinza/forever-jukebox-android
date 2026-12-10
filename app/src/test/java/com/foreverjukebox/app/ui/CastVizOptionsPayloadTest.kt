package com.foreverjukebox.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CastVizOptionsPayloadTest {

    @Test
    fun loadCustomDataCarriesBothVizOptions() {
        assertEquals(
            """{"fingerprint":"abc","tuningParams":"jb=1","vizIndex":2,"spectrum":true,"upcomingJump":false}""",
            buildCastLoadCustomData("abc", "jb=1", 2, spectrum = true, upcomingJump = false, debug = false)
        )
        assertEquals(
            """{"fingerprint":"abc","spectrum":false,"upcomingJump":true,"debug":true}""",
            buildCastLoadCustomData("abc", null, null, spectrum = false, upcomingJump = true, debug = true)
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
    }
}
