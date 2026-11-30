package com.foreverjukebox.app.net

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Exercises the Google Forms submission contract against a MockWebServer: the form-urlencoded
 * entry mapping, the redirect-to-confirmation success path, and failure mapping. Version and
 * device strings are passed as literals — [FeedbackClient.deviceSummary] reads
 * `android.os.Build` and can't run on the JVM.
 */
class FeedbackClientTest {

    private lateinit var server: MockWebServer
    private val client = FeedbackClient()
    private lateinit var form: FeedbackForm

    private val feedback = "It broke"
    private val appVersion = "Android 2026.08.1 (Build 42)"
    private val deviceInfo = "Acme Phone, Android 14 (SDK 34)"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        form = parseFeedbackForm("form-id,11,22,33,44")!!
            .copy(endpoint = server.url("/formResponse").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun submitPostsFormEncodedEntries() = runTest {
        server.enqueue(MockResponse().setResponseCode(200))

        val result = client.submit(form, feedback, appVersion, deviceInfo)

        assertTrue(result)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/formResponse", request.path)
        assertEquals(
            "application/x-www-form-urlencoded",
            request.getHeader("Content-Type")?.substringBefore(';')
        )
        assertEquals(
            "entry.11=It+broke" +
                "&entry.22=Android+2026.08.1+%28Build+42%29" +
                "&entry.33=Acme+Phone%2C+Android+14+%28SDK+34%29",
            request.body.readUtf8()
        )
    }

    @Test
    fun submitIncludesHostWhenProvided() = runTest {
        server.enqueue(MockResponse().setResponseCode(200))

        assertTrue(client.submit(form, feedback, appVersion, deviceInfo, host = "https://jb.example"))

        assertTrue(
            server.takeRequest().body.readUtf8()
                .endsWith("&entry.44=https%3A%2F%2Fjb.example")
        )
    }

    @Test
    fun submitOmitsBlankHost() = runTest {
        server.enqueue(MockResponse().setResponseCode(200))

        assertTrue(client.submit(form, feedback, appVersion, deviceInfo, host = ""))

        assertFalse(server.takeRequest().body.readUtf8().contains("entry.44"))
    }

    @Test
    fun parseFeedbackFormBuildsEndpointAndEntries() {
        assertEquals(
            FeedbackForm(
                endpoint = "https://docs.google.com/forms/d/e/aB-9_z/formResponse",
                feedbackEntry = "entry.11",
                appVersionEntry = "entry.22",
                deviceEntry = "entry.33",
                hostEntry = "entry.44"
            ),
            parseFeedbackForm(" aB-9_z , 11,22 ,33,44 ")
        )
    }

    @Test
    fun parseFeedbackFormRejectsAbsentOrMalformed() {
        listOf(
            null, "", "form-id", "form-id,11,22,33", "form-id,11,22,33,44,55", "form-id,11,22,33,",
            ",11,22,33,44", "form/id,11,22,33,44", "form-id,11,22,33,x4", "form-id,entry.11,22,33,44"
        ).forEach { assertNull(it, parseFeedbackForm(it)) }
    }

    @Test
    fun hostSummaryKeepsOnlyOrigin() {
        assertEquals(
            "https://jb.example",
            FeedbackClient.hostSummary(" https://user:pw@jb.example/api/?q=1#f ")
        )
        assertEquals("http://10.0.2.2:8000", FeedbackClient.hostSummary("http://10.0.2.2:8000/"))
        assertEquals("http://[::1]:8000", FeedbackClient.hostSummary("http://[::1]:8000"))
        assertEquals("https://jb.example", FeedbackClient.hostSummary("https://jb.example:443"))
        assertNull(FeedbackClient.hostSummary(""))
        assertNull(FeedbackClient.hostSummary("ftp://jb.example"))
    }

    @Test
    fun submitFollowsRedirectToSuccess() = runTest {
        // Google Forms answers a submission with a redirect to the confirmation page.
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", server.url("/confirmation").toString())
        )
        server.enqueue(MockResponse().setResponseCode(200))

        val result = client.submit(form, feedback, appVersion, deviceInfo)

        assertTrue(result)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun submitReturnsFalseWhenRedirectedBackToViewform() = runTest {
        // Google Forms answers a rejected submission (form closed, stale entry ids,
        // missing required answer) with a 200 redirect back to the form itself.
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", server.url("/viewform").toString())
        )
        server.enqueue(MockResponse().setResponseCode(200))

        assertFalse(client.submit(form, feedback, appVersion, deviceInfo))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun submitReturnsFalseOnHttpError() = runTest {
        server.enqueue(MockResponse().setResponseCode(400))
        assertFalse(client.submit(form, feedback, appVersion, deviceInfo))

        server.enqueue(MockResponse().setResponseCode(500))
        assertFalse(client.submit(form, feedback, appVersion, deviceInfo))
    }

    @Test
    fun submitReturnsFalseOnConnectionFailure() = runTest {
        server.shutdown()

        assertFalse(client.submit(form, feedback, appVersion, deviceInfo))
    }
}
