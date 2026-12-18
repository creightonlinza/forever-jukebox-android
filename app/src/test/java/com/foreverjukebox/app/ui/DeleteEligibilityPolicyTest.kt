package com.foreverjukebox.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteEligibilityPolicyTest {

    private val nowMs = 1_800_000_000_000L

    @Test
    fun recentJobWithTokenIsEligible() {
        assertTrue(isDeleteEligible(nowMs - 5 * 60_000L, hasToken = true, nowMs = nowMs))
        assertTrue(isDeleteEligible(nowMs - DELETE_WINDOW_MS, hasToken = true, nowMs = nowMs))
    }

    @Test
    fun recentJobWithoutTokenIsNotEligible() {
        assertFalse(isDeleteEligible(nowMs - 5 * 60_000L, hasToken = false, nowMs = nowMs))
    }

    @Test
    fun jobOutsideTheWindowIsNotEligible() {
        assertFalse(isDeleteEligible(nowMs - DELETE_WINDOW_MS - 1, hasToken = true, nowMs = nowMs))
    }

    @Test
    fun missingOrUnparseableCreatedAtIsNotEligible() {
        assertFalse(isDeleteEligible(null, hasToken = true, nowMs = nowMs))
        assertNull(parseCreatedAtEpochMs("not a timestamp"))
        assertNull(parseCreatedAtEpochMs("  "))
    }

    @Test
    fun serverTimestampParsesToEpochMillis() {
        assertEquals(0L, parseCreatedAtEpochMs("1970-01-01T00:00:00+00:00"))
        assertEquals(1_500L, parseCreatedAtEpochMs(" 1970-01-01T00:00:01.5Z "))
    }
}
