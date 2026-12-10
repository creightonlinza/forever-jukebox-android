package com.foreverjukebox.app.ui

import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.HttpStatusException
import com.foreverjukebox.app.data.isJobNotFound
import com.foreverjukebox.app.data.isNotFound
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerLoadFailurePolicyTest {

    private val jobId = "7e6deb7a9efe4078a6a62ed74bd11818"

    @Test
    fun onlyHttp404CountsAsNotFound() {
        assertTrue(HttpStatusException(404).isNotFound())
        assertFalse(HttpStatusException(500).isNotFound())
        assertFalse(HttpStatusException(403).isNotFound())
        assertFalse(IOException("HTTP 404").isNotFound())
        assertFalse(UnknownHostException("Unable to resolve host").isNotFound())
    }

    @Test
    fun onlyTheApiMissingJobAnswerCountsAsJobNotFound() {
        assertTrue(HttpStatusException(404, """{"detail":"Job not found"}""").isJobNotFound())
        assertFalse(HttpStatusException(404, "<html>Not Found</html>").isJobNotFound())
        assertFalse(HttpStatusException(404, """{"detail":"Not Found"}""").isJobNotFound())
        assertFalse(HttpStatusException(404).isJobNotFound())
        assertFalse(HttpStatusException(500, """{"detail":"Job not found"}""").isJobNotFound())
    }

    // A restricted device fails the cached decode first and the fallback fetch second.
    // The decode failure is the root cause and must be what the user sees and what
    // Crashlytics records; the network error rides along as a suppressed exception.
    @Test
    fun blockedCachedDecodeWinsOverNetworkFallbackFailure() {
        val decodeFailure = IllegalStateException("codec unavailable")
        val networkFailure = UnknownHostException("Unable to resolve host")

        val surface = resolveServerLoadFailureSurface(
            error = networkFailure,
            cachedJobId = jobId,
            cachedDecodeFailure = decodeFailure,
            hasNetwork = true
        )

        assertEquals(ErrorDisplay.LOADING_FAILED, surface.message)
        assertEquals("IllegalStateException", surface.reason)
        assertSame(decodeFailure, surface.cause.cause)
        assertTrue(surface.cause.suppressed.contains(networkFailure))
        assertTrue(surface.cause.message.orEmpty().contains(jobId))
    }

    @Test
    fun networkFailureWithoutDecodeMemoSurfacesAsNetworkError() {
        val networkFailure = UnknownHostException("Unable to resolve host")

        val surface = resolveServerLoadFailureSurface(
            error = networkFailure,
            cachedJobId = jobId,
            cachedDecodeFailure = null,
            hasNetwork = true
        )

        assertEquals(UiText.Res(R.string.error_network), surface.message)
        assertSame(networkFailure, surface.cause)
        assertEquals("UnknownHostException", surface.reason)
    }

    @Test
    fun nonNetworkFailureSurfacesAsLoadingFailedWithItsOwnCause() {
        val failure = IOException("Failed to decode audio")

        val surface = resolveServerLoadFailureSurface(
            error = failure,
            cachedJobId = jobId,
            cachedDecodeFailure = null,
            hasNetwork = true
        )

        assertEquals(ErrorDisplay.LOADING_FAILED, surface.message)
        assertSame(failure, surface.cause)
        assertEquals("IOException", surface.reason)
    }

    // A decode memo only re-attributes failures whose surfaced error is the secondary
    // network one; a non-network final error already is the real failure.
    @Test
    fun decodeMemoDoesNotOverrideNonNetworkFailure() {
        val decodeFailure = IllegalStateException("codec unavailable")
        val failure = IOException("Failed to decode audio")

        val surface = resolveServerLoadFailureSurface(
            error = failure,
            cachedJobId = jobId,
            cachedDecodeFailure = decodeFailure,
            hasNetwork = true
        )

        assertEquals(ErrorDisplay.LOADING_FAILED, surface.message)
        assertSame(failure, surface.cause)
    }

    @Test
    fun onlyNetworkFailureWithoutNetworkIsExpected() {
        val connectFailure = ConnectException("Failed to connect to /10.0.2.2:8000")

        val offline = resolveServerLoadFailureSurface(connectFailure, jobId, null, hasNetwork = false)
        assertTrue(offline.expected)
        assertEquals(UiText.Res(R.string.error_network), offline.message)
        assertFalse(resolveServerLoadFailureSurface(connectFailure, jobId, null, hasNetwork = true).expected)
        assertFalse(resolveServerLoadFailureSurface(IOException("decode"), jobId, null, hasNetwork = false).expected)
        val codecFailure = IllegalStateException("codec")
        val decodeBlocked = resolveServerLoadFailureSurface(connectFailure, jobId, codecFailure, hasNetwork = false)
        assertFalse(decodeBlocked.expected)
    }
}
