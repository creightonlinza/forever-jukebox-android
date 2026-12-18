package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.DeleteTokenStore
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class FullServerGatewayDeleteTokenTest {

    private lateinit var server: MockWebServer
    private lateinit var deleteTokens: DeleteTokenStore
    private lateinit var gateway: ServerGateway
    private lateinit var baseUrl: String

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        baseUrl = server.url("/base/").toString()
        deleteTokens = DeleteTokenStore()
        gateway = createServerGateway(deleteTokens)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun deleteSendsTokenFromJobCreationThenForgetsIt() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setBody("""{"id": "job_new", "status": "downloading", "delete_token": "token-new"}""")
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status": "deleted", "id": "job_new"}"""))

        gateway.startVideoAnalysis(baseUrl, "dQw4w9WgXcQ", null, null)
        gateway.deleteJob(baseUrl, "job_new", adminKey = null)

        server.takeRequest()
        assertEquals("token-new", server.takeRequest().getHeader("X-Delete-Token"))
        assertNull(deleteTokens.tokenFor("job_new"))
    }

    @Test
    fun reusedJobWithoutTokenDeletesWithoutTokenHeader() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id": "job_old", "status": "complete"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status": "deleted", "id": "job_old"}"""))

        gateway.startUrlAnalysis(baseUrl, "https://youtu.be/dQw4w9WgXcQ", null, null)
        gateway.deleteJob(baseUrl, "job_old", adminKey = "admin-secret")

        server.takeRequest()
        val request = server.takeRequest()
        assertNull(request.getHeader("X-Delete-Token"))
        assertEquals("admin-secret", request.getHeader("X-Admin-Key"))
    }

    @Test
    fun uploadSavesTokenForTheCreatedJob() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setBody("""{"id": "job_upload", "status": "queued", "delete_token": "token-upload"}""")
        )

        gateway.uploadTrack(baseUrl, "song.mp3", 4L, "audio/mpeg", null) { "abcd".byteInputStream() }

        assertEquals("token-upload", deleteTokens.tokenFor("job_upload"))
    }
}
