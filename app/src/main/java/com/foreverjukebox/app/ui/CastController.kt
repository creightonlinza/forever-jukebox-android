package com.foreverjukebox.app.ui

import android.app.Application
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject

/** LOAD customData; `vizIndex`, `tuningParams` and `debug` are absent unless set. */
internal fun buildCastLoadCustomData(
    fingerprint: String,
    tuningParams: String?,
    vizIndex: Int?,
    spectrum: Boolean,
    upcomingJump: Boolean,
    anchorHighlight: Boolean,
    debug: Boolean
): String = buildJsonObject {
    put("fingerprint", fingerprint)
    if (!tuningParams.isNullOrBlank()) {
        put("tuningParams", tuningParams)
    }
    if (vizIndex != null) {
        put("vizIndex", vizIndex)
    }
    put("spectrum", spectrum)
    put("upcomingJump", upcomingJump)
    put("anchorHighlight", anchorHighlight)
    // The receiver checks `debug === true`.
    if (debug) {
        put("debug", true)
    }
}.toString()

/** The display options a LOAD carries. */
data class CastLoadVizOptions(
    val vizIndex: Int,
    val spectrum: Boolean,
    val upcomingJump: Boolean,
    val anchorHighlight: Boolean
)

internal fun castLoadVizOptions(state: UiState) = CastLoadVizOptions(
    vizIndex = state.playback.activeVizIndex,
    spectrum = state.playback.spectrumEnabled,
    upcomingJump = state.tuning.highlightUpcomingJump,
    anchorHighlight = state.tuning.highlightAnchorBranch
)

/** A `setVizOptions` command; a null option is left out, so the receiver keeps its value. */
internal fun buildSetVizOptionsMessage(
    spectrum: Boolean?,
    upcomingJump: Boolean?,
    anchorHighlight: Boolean? = null
): String = buildJsonObject {
    put("type", "setVizOptions")
    spectrum?.let { put("spectrum", it) }
    upcomingJump?.let { put("upcomingJump", it) }
    anchorHighlight?.let { put("anchorHighlight", it) }
}.toString()

class CastController(private val application: Application) {
    private var statusListenerSession: CastSession? = null

    fun resetStatusListener() {
        statusListenerSession = null
    }

    fun getSession(): CastSession? {
        val castContext = try {
            CastContext.getSharedInstance(application)
        } catch (_: Exception) {
            return null
        }
        return castContext.sessionManager.currentCastSession
    }

    fun endSession() {
        val castContext = try {
            CastContext.getSharedInstance(application)
        } catch (_: Exception) {
            null
        }
        castContext?.sessionManager?.endCurrentSession(true)
    }

    fun ensureStatusListener(
        session: CastSession,
        namespace: String,
        onMessage: (String) -> Unit
    ) {
        if (statusListenerSession === session) {
            return
        }
        session.setMessageReceivedCallbacks(namespace) { _, _, message ->
            onMessage(message)
        }
        statusListenerSession = session
    }

    fun requestStatus(session: CastSession, namespace: String) {
        val payload = JSONObject().apply { put("type", "getStatus") }
        runCatching { session.sendMessage(namespace, payload.toString()) }
    }

    fun sendCommand(namespace: String, command: String): Boolean {
        val session = getSession() ?: return false
        val payload = JSONObject().apply { put("type", command) }
        return runCatching {
            session.sendMessage(namespace, payload.toString())
        }.isSuccess
    }

    fun sendTuningParams(namespace: String, tuningParams: String?): Boolean {
        val session = getSession() ?: return false
        val payload = JSONObject().apply {
            put("type", "setTuning")
            if (tuningParams == null) {
                put("tuningParams", JSONObject.NULL)
            } else {
                put("tuningParams", tuningParams)
            }
        }
        return runCatching {
            session.sendMessage(namespace, payload.toString())
        }.isSuccess
    }

    fun sendVisualizationIndex(namespace: String, vizIndex: Int): Boolean {
        val session = getSession() ?: return false
        val payload = JSONObject().apply {
            put("type", "setVisualization")
            put("vizIndex", vizIndex)
        }
        return runCatching {
            session.sendMessage(namespace, payload.toString())
        }.isSuccess
    }

    fun sendVizOptions(
        namespace: String,
        spectrum: Boolean?,
        upcomingJump: Boolean?,
        anchorHighlight: Boolean?
    ): Boolean {
        val session = getSession() ?: return false
        return runCatching {
            session.sendMessage(namespace, buildSetVizOptionsMessage(spectrum, upcomingJump, anchorHighlight))
        }.isSuccess
    }

    /**
     * LOAD a relay track by its id (Local cacheKey or Server jobId — the relay receiver treats both
     * identically). Sending the same [fingerprint] again is a tuning/viz update, not a reload.
     */
    fun loadTrack(
        session: CastSession,
        fingerprint: String,
        title: String?,
        artist: String?,
        tuningParams: String?,
        vizOptions: CastLoadVizOptions,
        debug: Boolean
    ) {
        val customData = JSONObject(
            buildCastLoadCustomData(
                fingerprint,
                tuningParams,
                vizOptions.vizIndex,
                vizOptions.spectrum,
                vizOptions.upcomingJump,
                vizOptions.anchorHighlight,
                debug
            )
        )
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
            title?.let { putString(MediaMetadata.KEY_TITLE, it) }
            artist?.let { putString(MediaMetadata.KEY_ARTIST, it) }
        }
        val mediaInfo = MediaInfo.Builder("foreverjukebox://cast/$fingerprint")
            .setStreamType(MediaInfo.STREAM_TYPE_NONE)
            .setContentType("application/json")
            .setMetadata(metadata)
            .build()
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(mediaInfo)
            .setAutoplay(true)
            .setCustomData(customData)
            .build()
        session.remoteMediaClient?.load(request)
    }
}
