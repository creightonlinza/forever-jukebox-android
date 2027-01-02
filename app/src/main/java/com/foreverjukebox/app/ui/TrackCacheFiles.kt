package com.foreverjukebox.app.ui

import java.io.File
import java.io.IOException
import kotlinx.serialization.json.Json

internal const val ANALYSIS_FILE_SUFFIX = ".analysis.json"

internal const val SERVER_TRACK_CACHE_DIR = "jukebox-cache"

internal fun serverTrackAnalysisFile(cacheDir: File, jobId: String): File =
    File(cacheDir, "$jobId$ANALYSIS_FILE_SUFFIX")

internal fun serverTrackAudioFile(cacheDir: File, jobId: String): File = File(cacheDir, "$jobId.audio")

internal fun hasCompleteServerTrackCache(cacheDir: File, jobId: String): Boolean =
    serverTrackAnalysisFile(cacheDir, jobId).exists() && serverTrackAudioFile(cacheDir, jobId).exists()

/** A cached analysis that fails to decode is discarded, so the caller falls back to the server. */
internal fun readCachedAnalysis(
    file: File,
    json: Json,
    onDiscard: (Throwable) -> Unit = {}
): TrackAnalysisResult? = readCacheFileOrDiscard(file, onDiscard) { json.decodeFromString<TrackAnalysisResult>(it) }

/** Decodes a cache file with [decode]; a file that fails to read or decode is deleted and passed to [onDiscard]. */
internal fun <T> readCacheFileOrDiscard(file: File, onDiscard: (Throwable) -> Unit, decode: (String) -> T): T? {
    return try {
        decode(file.readText())
    } catch (error: IOException) {
        onDiscard(error)
        file.delete()
        null
    } catch (error: IllegalArgumentException) {
        // kotlinx.serialization's SerializationException extends IllegalArgumentException.
        onDiscard(error)
        file.delete()
        null
    }
}

/** Writes a synced temp sibling and renames it over [target], so a crash or power loss never leaves a partial file. */
internal fun writeTextAtomically(target: File, text: String) {
    val temp = File(target.parentFile, "${target.name}.tmp")
    temp.outputStream().use { stream ->
        stream.write(text.toByteArray())
        stream.fd.sync()
    }
    if (!temp.renameTo(target)) {
        temp.delete()
        throw IOException("Could not move ${temp.name} into place")
    }
}
