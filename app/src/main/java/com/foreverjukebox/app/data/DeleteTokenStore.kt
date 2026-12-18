package com.foreverjukebox.app.data

import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Longer than any server delete window, which can start at analysis completion; the server enforces the window. */
const val DELETE_TOKEN_MAX_AGE_MS = 24L * 60L * 60L * 1000L

@Serializable
data class SavedDeleteToken(
    val token: String,
    val savedAtMs: Long
)

private val savedDeleteTokensSerializer = MapSerializer(String.serializer(), SavedDeleteToken.serializer())

internal fun encodeDeleteTokens(tokens: Map<String, SavedDeleteToken>, json: Json = tolerantJson()): String =
    json.encodeToString(savedDeleteTokensSerializer, tokens)

/** Malformed input decodes as empty. */
internal fun decodeDeleteTokens(raw: String?, json: Json = tolerantJson()): Map<String, SavedDeleteToken> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching { json.decodeFromString(savedDeleteTokensSerializer, raw) }.getOrDefault(emptyMap())
}

/** Delete tokens for jobs this app created, by job id; an entry lives for [DELETE_TOKEN_MAX_AGE_MS]. */
class DeleteTokenStore(
    private val load: suspend () -> Map<String, SavedDeleteToken> = { emptyMap() },
    private val save: suspend (Map<String, SavedDeleteToken>) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis
) {
    private val mutex = Mutex()

    @Volatile
    private var entries: Map<String, SavedDeleteToken> = emptyMap()

    // Until a read succeeds nothing is saved, so a failed read never overwrites the stored tokens.
    private var loaded = false

    /** Reads the saved tokens and drops expired ones; later calls use the copy in memory. */
    suspend fun prune() = edit { it }

    suspend fun tokenFor(jobId: String): String? = mutex.withLock {
        loadOnce()
        entries[jobId]?.takeIf(::isLive)?.token
    }

    /** False until the saved tokens have been read. */
    fun hasToken(jobId: String): Boolean = entries[jobId]?.let(::isLive) == true

    suspend fun put(jobId: String, token: String) = edit { it + (jobId to SavedDeleteToken(token, now())) }

    suspend fun remove(jobId: String) = edit { it - jobId }

    private suspend fun edit(change: (Map<String, SavedDeleteToken>) -> Map<String, SavedDeleteToken>) {
        mutex.withLock {
            loadOnce()
            val next = change(entries).filterValues(::isLive)
            entries = next
            if (!loaded) return@withLock
            try {
                save(next)
            } catch (_: IOException) {
                // The copy in memory still serves this process.
            }
        }
    }

    private suspend fun loadOnce() {
        if (loaded) return
        try {
            entries = load() + entries
            loaded = true
        } catch (_: IOException) {
            // Tokens added meanwhile stay in memory; the read runs again on the next call.
        }
    }

    // A clock set backwards gives a negative age, which counts as live.
    private fun isLive(entry: SavedDeleteToken): Boolean = now() - entry.savedAtMs <= DELETE_TOKEN_MAX_AGE_MS
}
