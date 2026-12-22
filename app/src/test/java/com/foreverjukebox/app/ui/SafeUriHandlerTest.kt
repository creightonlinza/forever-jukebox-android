package com.foreverjukebox.app.ui

import android.content.ActivityNotFoundException
import org.junit.Assert.assertSame
import org.junit.Test

class SafeUriHandlerTest {

    @Test
    fun securityExceptionFromNonExportedActivityReportsFailure() {
        val error = SecurityException("Permission Denial: not exported")
        assertSame(error, reportedFailure(error))
    }

    @Test
    fun activityNotFoundReportsFailure() {
        val error = ActivityNotFoundException("No Activity found to handle Intent")
        assertSame(error, reportedFailure(error))
    }

    @Test(expected = IllegalStateException::class)
    fun otherExceptionsPropagate() {
        reportedFailure(IllegalStateException("bug"))
    }

    private fun reportedFailure(error: RuntimeException): Throwable {
        val failures = mutableListOf<Throwable>()
        SafeUriHandler(launch = { throw error }, onFailure = { failures += it }).openUri("https://example.com/")
        return failures.single()
    }
}
