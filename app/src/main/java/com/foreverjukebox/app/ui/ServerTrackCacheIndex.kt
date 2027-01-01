package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.isCanonicalJobId
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream

data class ServerTrackCacheSnapshot(
    val cachedJobIds: Set<String> = emptySet(),
    val sourceIdToJobId: Map<String, String> = emptyMap()
) {
    /** The cached job id for a job id or a source id, or null when the track is not cached. */
    fun jobIdFor(trackId: String?): String? {
        val id = trackId?.trim().orEmpty()
        return id.takeIf { it in cachedJobIds } ?: sourceIdToJobId[id]
    }

    fun isCached(trackId: String?): Boolean = jobIdFor(trackId) != null

    internal fun with(jobId: String, sourceIds: List<String>) = copy(
        cachedJobIds = cachedJobIds + jobId,
        sourceIdToJobId = sourceIdToJobId + sourceIds.associateWith { jobId }
    )

    internal fun without(jobId: String) = copy(
        cachedJobIds = cachedJobIds - jobId,
        sourceIdToJobId = sourceIdToJobId.filterValues { it != jobId }
    )
}

/** Server tracks whose analysis and audio are both in [cacheDir], readable with no network. */
class ServerTrackCacheIndex(
    private val cacheDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lock = Any()
    private var version = 0
    private val _snapshot = MutableStateFlow(ServerTrackCacheSnapshot())
    val snapshot: StateFlow<ServerTrackCacheSnapshot> = _snapshot.asStateFlow()

    suspend fun rebuild() = readThenApply(::scan) { _, scanned -> scanned }

    /** Re-reads one entry from disk after a write to its cache files. */
    suspend fun refresh(jobId: String) = readThenApply({ readSourceIds(jobId) }) { snapshot, sourceIds ->
        if (sourceIds == null) snapshot.without(jobId) else snapshot.with(jobId, sourceIds)
    }

    fun onTrackRemoved(jobId: String) = update { it.without(jobId) }

    fun onCleared() = update { ServerTrackCacheSnapshot() }

    private fun update(change: (ServerTrackCacheSnapshot) -> ServerTrackCacheSnapshot) = synchronized(lock) {
        version++
        _snapshot.value = change(_snapshot.value)
    }

    // An update that lands during the read may be missing from it, so read again.
    private suspend fun <T> readThenApply(
        read: () -> T,
        apply: (ServerTrackCacheSnapshot, T) -> ServerTrackCacheSnapshot
    ) {
        while (true) {
            val seen = synchronized(lock) { version }
            val result = withContext(ioDispatcher) { read() }
            synchronized(lock) {
                if (version == seen) return update { apply(it, result) }
            }
        }
    }

    private fun scan(): ServerTrackCacheSnapshot {
        val entries = cacheDir.listFiles().orEmpty()
            .map { it.name.removeSuffix(ANALYSIS_FILE_SUFFIX) }
            .filter(::isCanonicalJobId)
            .mapNotNull { jobId -> readSourceIds(jobId)?.let { jobId to it } }
        return ServerTrackCacheSnapshot(
            cachedJobIds = entries.mapTo(HashSet()) { it.first },
            sourceIdToJobId = entries.flatMap { (jobId, ids) -> ids.map { it to jobId } }.toMap()
        )
    }

    // A streaming decode of 3 fields: unknown keys are skipped by the lexer with no JSON tree built.
    @OptIn(ExperimentalSerializationApi::class)
    private fun readSourceIds(jobId: String): List<String>? {
        if (!hasCompleteServerTrackCache(cacheDir, jobId)) return null
        val ids = runCatching {
            serverTrackAnalysisFile(cacheDir, jobId).inputStream().buffered().use {
                idsJson.decodeFromStream(CachedTrackIds.serializer(), it)
            }
        }.getOrNull()
        // A local-mode analysis shares the folder and has no status field.
        return ids?.takeIf { it.status != null }?.let { sourceKeys(it.sourceId, it.youtubeId) }
    }
}

private val idsJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class CachedTrackIds(
    val status: String? = null,
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("youtube_id") val youtubeId: String? = null
)

private fun sourceKeys(vararg ids: String?): List<String> =
    ids.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.distinct()
