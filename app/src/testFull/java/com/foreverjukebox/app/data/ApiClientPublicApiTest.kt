package com.foreverjukebox.app.data

import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ApiClientPublicApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: ApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = ApiClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun searchSpotifyUsesExpectedPathAndQueryAndParsesItems() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "items": [
                        {
                          "id": "sp1",
                          "name": "Around the World",
                          "artist": "Daft Punk",
                          "duration": 431.0,
                          "image": "https://i.scdn.co/image/sp1-64"
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val result = api.searchSpotify(baseUrl = baseUrl, query = "daft punk")

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/base/api/search/spotify?q=daft%20punk", request.path)
        assertEquals(1, result.size)
        assertEquals("sp1", result.first().id)
        assertEquals("Around the World", result.first().name)
        assertEquals("https://i.scdn.co/image/sp1-64", result.first().image)
    }

    @Test
    fun searchYoutubeUsesExpectedPathAndQueryAndParsesItems() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "items": [
                        {
                          "id": "yt1",
                          "title": "Never Gonna Give You Up",
                          "duration": 212.0
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val result = api.searchYoutube(
            baseUrl = baseUrl,
            query = "rick astley",
            duration = 212.0
        )

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/base/api/search/youtube?q=rick%20astley&target_duration=212.0", request.path)
        assertEquals(1, result.size)
        assertEquals("yt1", result.first().id)
        assertEquals("Never Gonna Give You Up", result.first().title)
    }

    @Test
    fun startYoutubeAnalysisUsesExpectedPathAndBody() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "id": "job_start",
                      "status": "queued",
                      "source_provider": "youtube",
                      "source_id": "dQw4w9WgXcQ"
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val response = api.startYoutubeAnalysis(
            baseUrl = baseUrl,
            youtubeId = "dQw4w9WgXcQ",
            title = "Track",
            artist = "Artist"
        )

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/base/api/analysis/youtube", request.path)
        val payload = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("dQw4w9WgXcQ", payload.getValue("youtube_id").toString().trim('"'))
        assertEquals("Track", payload.getValue("title").toString().trim('"'))
        assertEquals("Artist", payload.getValue("artist").toString().trim('"'))
        assertEquals("job_start", response.id)
        assertEquals("queued", response.status)
        assertNull(response.deleteToken)
    }

    @Test
    fun startYoutubeAnalysisParsesDeleteTokenForNewJob() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setBody("""{"id": "job_new", "status": "downloading", "delete_token": "token-new"}""")
        )

        val response = api.startYoutubeAnalysis(
            baseUrl = server.url("/base/").toString(),
            youtubeId = "dQw4w9WgXcQ",
            title = null,
            artist = null
        )

        assertEquals("token-new", response.deleteToken)
    }

    @Test
    fun getAnalysisUsesExpectedPathAndParsesResponse() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "id": "job_123",
                      "status": "processing",
                      "source_provider": "youtube",
                      "source_id": "dQw4w9WgXcQ"
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val response = api.getAnalysis(baseUrl = baseUrl, jobId = "job_123")

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/base/api/analysis/job_123", request.path)
        assertEquals("job_123", response.id)
        assertEquals("processing", response.status)
    }

    @Test
    fun retryJobUsesEmptyPostAndParsesResponse() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "id": "job_123",
                      "status": "queued",
                      "progress": 0.0,
                      "message": "Retry queued"
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val response = api.retryJob(baseUrl = baseUrl, jobId = "job_123")

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/base/api/jobs/job_123/retry", request.path)
        assertEquals(0L, request.bodySize)
        assertEquals("job_123", response.id)
        assertEquals("queued", response.status)
        assertEquals("Retry queued", response.message)
    }

    @Test
    fun createFavoritesSyncTrimsPayloadToServerLimit() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"code":"abc123","count":150,"favorites":[]}""")
        )
        val baseUrl = server.url("/api/").toString()
        val favorites = (1..155).map { index ->
            FavoriteTrack(
                uniqueSongId = "song_$index",
                title = "Song $index",
                artist = "Artist $index"
            )
        }

        val response = api.createFavoritesSync(baseUrl = baseUrl, favorites = favorites)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/api/favorites/sync", request.path)
        val payload = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        val payloadFavorites = payload.getValue("favorites").jsonArray
        assertEquals(150, payloadFavorites.size)
        assertEquals("song_1", payloadFavorites.first().jsonObject.getValue("uniqueSongId").toString().trim('"'))
        assertEquals("abc123", response.code)
    }

    @Test
    fun createFavoritesSyncTrimsPayloadToConfiguredLimit() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"code":"abc123","count":2,"favorites":[]}""")
        )
        val baseUrl = server.url("/api/").toString()
        val favorites = (1..3).map { index ->
            FavoriteTrack(
                uniqueSongId = "song_$index",
                title = "Song $index",
                artist = "Artist $index"
            )
        }

        api.createFavoritesSync(
            baseUrl = baseUrl,
            favorites = favorites,
            maxFavorites = 2
        )

        val request = server.takeRequest()
        val payload = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        val payloadFavorites = payload.getValue("favorites").jsonArray
        assertEquals(2, payloadFavorites.size)
        assertEquals("song_2", payloadFavorites.last().jsonObject.getValue("uniqueSongId").toString().trim('"'))
    }

    @Test
    fun createFavoritesSyncEncodesSchemaFieldsIncludingTuningParams() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"code":"abc123","count":1,"favorites":[]}""")
        )
        val baseUrl = server.url("/api/").toString()
        val favorites = listOf(
            FavoriteTrack(
                uniqueSongId = "mvJjmWTg7Qo",
                title = "Song 1",
                artist = "Artist 1",
                duration = 123.45,
                sourceType = FavoriteSourceType.Youtube,
                tuningParams = "jb=1&thresh=7"
            )
        )

        api.createFavoritesSync(baseUrl = baseUrl, favorites = favorites)

        val request = server.takeRequest()
        val payload = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        val item = payload.getValue("favorites").jsonArray.single().jsonObject
        assertEquals("mvJjmWTg7Qo", item.getValue("uniqueSongId").toString().trim('"'))
        assertEquals("Song 1", item.getValue("title").toString().trim('"'))
        assertEquals("Artist 1", item.getValue("artist").toString().trim('"'))
        assertEquals("123.45", item.getValue("duration").toString())
        assertEquals("youtube", item.getValue("sourceType").toString().trim('"'))
        assertEquals("jb=1&thresh=7", item.getValue("tuningParams").toString().trim('"'))
        assertFalse(item.containsKey("playMode"))
    }

    @Test
    fun createFavoritesSyncEncodesAutocanonizerPlayModeOnlyWhenPresent() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"code":"abc123","count":1,"favorites":[]}""")
        )
        val baseUrl = server.url("/api/").toString()
        val favorites = listOf(
            FavoriteTrack(
                uniqueSongId = "mvJjmWTg7Qo",
                title = "Song 1",
                artist = "Artist 1",
                playMode = FavoritePlayMode.Autocanonizer
            )
        )

        api.createFavoritesSync(baseUrl = baseUrl, favorites = favorites)

        val request = server.takeRequest()
        val payload = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        val item = payload.getValue("favorites").jsonArray.single().jsonObject
        assertEquals("autocanonizer", item.getValue("playMode").toString().trim('"'))
    }

    @Test
    fun updateFavoritesSyncUsesExpectedPathMethodAndBody() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "code": "abc123",
                      "count": 1,
                      "favorites": [
                        {
                          "uniqueSongId": "song_1",
                          "title": "Song 1",
                          "artist": "Artist 1",
                          "sourceType": "youtube"
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val response = api.updateFavoritesSync(
            baseUrl = baseUrl,
            code = "abc123",
            favorites = listOf(
                FavoriteTrack(
                    uniqueSongId = "song_1",
                    title = "Song 1",
                    artist = "Artist 1",
                    sourceType = FavoriteSourceType.Youtube
                )
            )
        )

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/base/api/favorites/sync/abc123", request.path)
        val payload = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        val payloadFavorites = payload.getValue("favorites").jsonArray
        assertEquals(1, payloadFavorites.size)
        assertEquals("song_1", payloadFavorites.first().jsonObject.getValue("uniqueSongId").toString().trim('"'))
        assertEquals("abc123", response.code)
    }

    @Test
    fun fetchFavoritesSyncParsesNullSourceTypeAndTuningParams() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "favorites": [
                        {
                          "uniqueSongId": "song_1",
                          "title": "Song 1",
                          "artist": "Artist 1",
                          "duration": null,
                          "sourceType": null,
                          "tuningParams": "jb=1&thresh=7"
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val favorites = api.fetchFavoritesSync(baseUrl = baseUrl, code = "abc123")

        assertEquals(1, favorites.size)
        assertNull(favorites.first().sourceType)
        assertEquals("jb=1&thresh=7", favorites.first().tuningParams)
    }

    @Test
    fun fetchFavoritesSyncKeepsFavoritesWithUnknownPlayMode() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "favorites": [
                        {"uniqueSongId": "one", "title": "One", "artist": "A", "playMode": "futuremode"},
                        {"uniqueSongId": "two", "title": "Two", "artist": "B", "playMode": "autocanonizer"},
                        {"title": "no id"}
                      ]
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val result = api.fetchFavoritesSync(baseUrl = baseUrl, code = "ABCD")

        assertEquals(listOf("one", "two"), result.map { it.uniqueSongId })
        assertEquals(FavoritePlayMode("futuremode"), result[0].playMode)
        assertEquals(FavoritePlayMode.Autocanonizer, result[1].playMode)
    }

    @Test
    fun createFavoritesSyncParsesResponseWithUnknownPlayMode() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "code": "ABCD",
                      "count": 1,
                      "favorites": [
                        {"uniqueSongId": "one", "title": "One", "artist": "A", "playMode": "futuremode"}
                      ]
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val response = api.createFavoritesSync(
            baseUrl = baseUrl,
            favorites = listOf(FavoriteTrack(uniqueSongId = "one", title = "One", artist = "A"))
        )

        assertEquals("ABCD", response.code)
        assertEquals(1, response.favorites.size)
        assertEquals(FavoritePlayMode("futuremode"), response.favorites.first().playMode)
    }

    @Test
    fun fetchFavoritesSyncUsesExpectedPathAndParsesFavorites() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "favorites": [
                        {
                          "uniqueSongId": "song_1",
                          "title": "Song 1",
                          "artist": "Artist 1",
                          "sourceType": "youtube"
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val favorites = api.fetchFavoritesSync(baseUrl = baseUrl, code = "abc123")

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/base/api/favorites/sync/abc123", request.path)
        assertEquals(1, favorites.size)
        assertEquals("song_1", favorites.first().uniqueSongId)
    }

    @Test
    fun fetchTopSongsThrowsIoExceptionForHttpError() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(500)
                .setBody("boom")
        )

        val baseUrl = server.url("/").toString()
        val result = runCatching {
            api.fetchTopSongs(baseUrl)
        }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IOException)
    }

    @Test
    fun fetchTrendingSongsUsesExpectedPathAndParsesItems() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "items": [
                        {
                          "id": "job_1",
                          "source_provider": "soundcloud",
                          "source_id": "sc:abc",
                          "title": "Trending Song"
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val items = api.fetchTrendingSongs(baseUrl)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/base/api/trending?limit=25", request.path)
        assertEquals(1, items.size)
        assertEquals("Trending Song", items.first().title)
    }

    @Test
    fun fetchRecentSongsUsesExpectedPathAndParsesItems() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "items": [
                        {
                          "id": "job_2",
                          "source_provider": "bandcamp",
                          "source_id": "bc_123",
                          "title": "Recent Song"
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val items = api.fetchRecentSongs(baseUrl)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/base/api/recent?limit=25", request.path)
        assertEquals(1, items.size)
        assertEquals("Recent Song", items.first().title)
    }

    @Test
    fun getAppConfigUsesExpectedPathAndParsesTrackReportsFlag() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "allow_user_upload": false,
                      "allow_user_url": false,
                      "allow_favorites_sync": false,
                      "allow_track_reports": true,
                      "max_favorites": 150,
                      "feedback_form": "form-id,11,22,33,44"
                    }
                    """.trimIndent()
                )
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"allow_user_upload": false, "allow_user_url": false, "max_favorites": 150}""")
        )

        val baseUrl = server.url("/base/").toString()
        val config = api.getAppConfig(baseUrl)
        val legacyConfig = api.getAppConfig(baseUrl)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/base/api/app-config", request.path)
        assertTrue(config.allowTrackReports)
        assertFalse(legacyConfig.allowTrackReports)
        assertEquals("form-id,11,22,33,44", config.feedbackForm)
        assertNull(legacyConfig.feedbackForm)
    }

    @Test
    fun getAppConfigRejectsInvalidBaseUrl() = runTest {
        val result = runCatching {
            api.getAppConfig("not-a-url")
        }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun postPlayUsesExpectedPathAndMethod() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(204)
        )

        val baseUrl = server.url("/base/").toString()
        api.postPlay(baseUrl = baseUrl, jobId = "job_123")

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/base/api/plays/job_123", request.path)
    }

    @Test
    fun reportTrackPostsReasonToExpectedPath() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"status":"ok"}""")
        )

        val baseUrl = server.url("/base/").toString()
        api.reportTrack(baseUrl = baseUrl, jobId = "job_123", reason = "wrong_track")

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/base/api/reports/job_123", request.path)
        assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
        assertEquals("""{"reason":"wrong_track"}""", request.body.readUtf8())
    }

    @Test
    fun reportTrackThrowsOnNonSuccessStatus() = runTest {
        server.enqueue(MockResponse().setResponseCode(422))

        val baseUrl = server.url("/base/").toString()
        val result = runCatching {
            api.reportTrack(baseUrl = baseUrl, jobId = "job_123", reason = "bogus")
        }

        assertTrue(result.exceptionOrNull() is HttpStatusException)
    }

    @Test
    fun fetchAudioToFileUsesExpectedPathAndWritesBytes() = runTest {
        val payload = "audio-bytes".toByteArray()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(okio.Buffer().write(payload))
        )

        val baseUrl = server.url("/base/").toString()
        val tempFile = File.createTempFile("api-audio-", ".bin")
        try {
            val written = api.fetchAudioToFile(baseUrl = baseUrl, jobId = "job_audio", target = tempFile)
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/base/api/audio/job_audio", request.path)
            assertEquals(tempFile.absolutePath, written.absolutePath)
            assertEquals("audio-bytes", written.readText())
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun deleteJobUsesExpectedPathAndMethod() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "status": "deleted",
                      "id": "job_delete"
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val response = api.deleteJob(baseUrl = baseUrl, jobId = "job_delete")

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/base/api/jobs/job_delete", request.path)
        assertNull(request.getHeader("X-Admin-Key"))
        assertNull(request.getHeader("X-Delete-Token"))
        assertEquals("", request.body.readUtf8())
        assertEquals("deleted", response.status)
        assertEquals("job_delete", response.id)
    }

    @Test
    fun deleteJobSendsAdminKeyHeaderWhenProvided() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "status": "deleted",
                      "id": "job_delete"
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        api.deleteJob(
            baseUrl = baseUrl,
            jobId = "job_delete",
            adminKey = " admin-secret "
        )

        val request = server.takeRequest()
        assertEquals("admin-secret", request.getHeader("X-Admin-Key"))
    }

    @Test
    fun deleteJobSendsDeleteTokenHeaderWhenProvided() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"status": "deleted", "id": "job_delete"}""")
        )

        api.deleteJob(
            baseUrl = server.url("/base/").toString(),
            jobId = "job_delete",
            deleteToken = "token-delete"
        )

        val request = server.takeRequest()
        assertEquals("token-delete", request.getHeader("X-Delete-Token"))
        assertNull(request.getHeader("X-Admin-Key"))
    }

    @Test
    fun deleteJobIgnoresBlankAdminKeyHeader() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "status": "deleted",
                      "id": "job_delete"
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        api.deleteJob(
            baseUrl = baseUrl,
            jobId = "job_delete",
            adminKey = "   "
        )

        val request = server.takeRequest()
        assertNull(request.getHeader("X-Admin-Key"))
    }

    @Test
    fun deleteJobThrowsHttpStatusExceptionWithFastApiErrorBody() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(404)
                .setBody("""{"detail":"Job not found"}""")
        )

        val baseUrl = server.url("/base/").toString()
        val result = runCatching {
            api.deleteJob(baseUrl = baseUrl, jobId = "job_missing")
        }

        assertTrue(result.isFailure)
        val exception = result.exceptionOrNull()
        assertTrue(exception is HttpStatusException)
        assertEquals(404, (exception as HttpStatusException).statusCode)
        assertEquals("""{"detail":"Job not found"}""", exception.responseBody)
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/base/api/jobs/job_missing", request.path)
    }

    @Test
    fun fetchLatestGitHubReleaseUsesExpectedPathHeadersAndParsesResponse() = runTest {
        val githubApi = ApiClient(
            githubApiBaseUrl = server.url("/gh/").toString()
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "tag_name": "v1.2.3",
                      "html_url": "https://github.com/forever-jukebox/forever-jukebox-android/releases/tag/v1.2.3",
                      "assets": [
                        {"name": "mapping.txt"},
                        {"name": "forever-jukebox-v1.2.3.apk"}
                      ]
                    }
                    """.trimIndent()
                )
        )

        val response = githubApi.fetchLatestGitHubRelease(
            owner = "forever-jukebox",
            repo = "forever-jukebox-android"
        )

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/gh/repos/forever-jukebox/forever-jukebox-android/releases/latest", request.path)
        assertEquals("application/vnd.github+json", request.getHeader("Accept"))
        assertEquals("2022-11-28", request.getHeader("X-GitHub-Api-Version"))
        assertEquals("ForeverJukebox-Android", request.getHeader("User-Agent"))
        assertEquals("v1.2.3", response.tagName)
        assertEquals(listOf("mapping.txt", "forever-jukebox-v1.2.3.apk"), response.assets.map { it.name })
    }

    @Test
    fun getJobByYoutubeReturnsNullOn404WithoutRepair() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(404)
                .setBody("not found")
        )

        val baseUrl = server.url("/base/").toString()
        val result = api.getJobByYoutube(baseUrl = baseUrl, youtubeId = "dQw4w9WgXcQ")

        assertNull(result)
        val lookup = server.takeRequest()
        assertEquals("GET", lookup.method)
        assertEquals("/base/api/jobs/by-source/youtube/dQw4w9WgXcQ", lookup.path)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun getJobByTrackReturnsNullOn404WithoutRepair() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(404)
                .setBody("not found")
        )

        val baseUrl = server.url("/base/").toString()
        val result = api.getJobByTrack(baseUrl = baseUrl, title = "Track", artist = "Artist")

        assertNull(result)
        val lookup = server.takeRequest()
        assertEquals("GET", lookup.method)
        assertEquals("/base/api/jobs/by-track?title=Track&artist=Artist", lookup.path)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun getJobByTrackKeepsFailedResponseWithoutAutoRepair() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "id": "job_123",
                      "status": "failed",
                      "error": "Analysis missing"
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val result = api.getJobByTrack(baseUrl = baseUrl, title = "Track", artist = "Artist")

        assertEquals("failed", result?.status)
        assertEquals("Analysis missing", result?.error)
        val lookup = server.takeRequest()
        assertEquals("GET", lookup.method)
        assertEquals("/base/api/jobs/by-track?title=Track&artist=Artist", lookup.path)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun getJobByYoutubeKeepsFailedResponseWithoutAutoRepair() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "id": "job_yt",
                      "source_provider": "youtube",
                      "source_id": "dQw4w9WgXcQ",
                      "status": "failed",
                      "error": "Analysis missing"
                    }
                    """.trimIndent()
                )
        )

        val baseUrl = server.url("/base/").toString()
        val result = api.getJobByYoutube(baseUrl = baseUrl, youtubeId = "dQw4w9WgXcQ")

        assertEquals("failed", result?.status)
        assertEquals("Analysis missing", result?.error)
        assertEquals("job_yt", result?.id)
        val lookup = server.takeRequest()
        assertEquals("GET", lookup.method)
        assertEquals("/base/api/jobs/by-source/youtube/dQw4w9WgXcQ", lookup.path)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun getJobBySourceReturnsNullOn404() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(404)
                .setBody("not found")
        )

        val baseUrl = server.url("/base/").toString()
        val result = api.getJobBySource(
            baseUrl = baseUrl,
            sourceProvider = "soundcloud",
            sourceId = "abc123"
        )

        assertNull(result)
        val lookup = server.takeRequest()
        assertEquals("GET", lookup.method)
        assertEquals("/base/api/jobs/by-source/soundcloud/abc123", lookup.path)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun getJobBySourceThrowsHttpStatusExceptionForNon404Errors() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(422)
                .setBody("""{"detail":[{"msg":"too long"}]}""")
        )

        val baseUrl = server.url("/base/").toString()
        val result = runCatching {
            api.getJobBySource(
                baseUrl = baseUrl,
                sourceProvider = "youtube",
                sourceId = "dQw4w9WgXcQ"
            )
        }

        assertTrue(result.isFailure)
        val exception = result.exceptionOrNull()
        assertTrue(exception is HttpStatusException)
        assertEquals(422, (exception as HttpStatusException).statusCode)
        val lookup = server.takeRequest()
        assertEquals("GET", lookup.method)
        assertEquals("/base/api/jobs/by-source/youtube/dQw4w9WgXcQ", lookup.path)
    }

    @Test
    fun getJobByTrackThrowsForNon404HttpError() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(500)
                .setBody("boom")
        )

        val baseUrl = server.url("/base/").toString()
        val result = runCatching {
            api.getJobByTrack(baseUrl = baseUrl, title = "Track", artist = "Artist")
        }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IOException)
        val lookup = server.takeRequest()
        assertEquals("GET", lookup.method)
        assertEquals("/base/api/jobs/by-track?title=Track&artist=Artist", lookup.path)
        assertEquals(1, server.requestCount)
    }
}
