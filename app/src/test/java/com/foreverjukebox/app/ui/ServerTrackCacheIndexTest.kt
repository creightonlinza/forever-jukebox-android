package com.foreverjukebox.app.ui

import java.io.File
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerTrackCacheIndexTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val youtubeId = "dQw4w9WgXcQ"
    private val cachedJob = "0f41364f0e234cea98c8409385b410d3"
    private val analysisOnlyJob = "1f41364f0e234cea98c8409385b410d3"
    private val audioOnlyJob = "2f41364f0e234cea98c8409385b410d3"
    private val localKey = "3f41364f0e234cea98c8409385b410d3"

    private fun writeServerAnalysis(jobId: String, sourceId: String?) {
        val result = TrackAnalysisResult(
            id = jobId,
            status = "complete",
            sourceId = sourceId,
            sourceProvider = "youtube",
            legacyVideoId = sourceId,
            result = JsonObject(emptyMap())
        )
        serverTrackAnalysisFile(folder.root, jobId)
            .writeText(Json.encodeToString(TrackAnalysisResult.serializer(), result))
    }

    private fun writeAudio(jobId: String) = serverTrackAudioFile(folder.root, jobId).writeBytes(byteArrayOf(1, 2, 3))

    @Test
    fun rebuildIndexesOnlyServerTracksWithBothFiles() = runTest {
        writeServerAnalysis(cachedJob, youtubeId)
        writeAudio(cachedJob)
        writeServerAnalysis(analysisOnlyJob, "other-source")
        writeAudio(audioOnlyJob)
        serverTrackAnalysisFile(folder.root, localKey).writeText("""{"track":{},"beats":[],"segments":[]}""")
        writeAudio(localKey)
        File(folder.root, "$cachedJob.analysis.json.tmp").writeText("{")
        val index = ServerTrackCacheIndex(folder.root, StandardTestDispatcher(testScheduler))

        index.rebuild()

        val snapshot = index.snapshot.value
        assertEquals(setOf(cachedJob), snapshot.cachedJobIds)
        assertEquals(mapOf(youtubeId to cachedJob), snapshot.sourceIdToJobId)
        assertEquals(cachedJob, snapshot.jobIdFor(" $youtubeId "))
        assertEquals(cachedJob, snapshot.jobIdFor(cachedJob))
        assertFalse(snapshot.isCached(analysisOnlyJob))
        assertFalse(snapshot.isCached("other-source"))
        assertNull(snapshot.jobIdFor(null))
    }

    @Test
    fun updatesFollowCacheWritesAndDeletes() = runTest {
        val index = ServerTrackCacheIndex(folder.root, StandardTestDispatcher(testScheduler))

        writeServerAnalysis(cachedJob, youtubeId)
        writeAudio(cachedJob)
        index.refresh(cachedJob)
        assertEquals(cachedJob, index.snapshot.value.jobIdFor(youtubeId))

        index.onTrackRemoved(cachedJob)
        assertFalse(index.snapshot.value.isCached(cachedJob))
        assertFalse(index.snapshot.value.isCached(youtubeId))

        writeServerAnalysis(audioOnlyJob, youtubeId)
        writeAudio(audioOnlyJob)
        index.refresh(audioOnlyJob)
        assertEquals(audioOnlyJob, index.snapshot.value.jobIdFor(youtubeId))

        serverTrackAudioFile(folder.root, audioOnlyJob).delete()
        index.refresh(audioOnlyJob)
        assertFalse(index.snapshot.value.isCached(audioOnlyJob))

        index.onCleared()
        assertEquals(ServerTrackCacheSnapshot(), index.snapshot.value)
    }
}
