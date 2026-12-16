package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.isCanonicalJobId
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class ListenLinkCoordinator(
    private val engineTuningParams: () -> String?,
    private val getState: () -> UiState,
    private val setPlaybackMode: (PlaybackMode) -> Unit,
    private val loadTrackById: (
        trackId: String,
        title: String?,
        artist: String?,
        tuningParams: String?
    ) -> Unit
) {
    fun buildShareUrl(): String? = buildListenUrl(getState().baseUrl)

    /**
     * The host a feedback report carries in Server mode: the listen link of the current
     * track on the server's origin, or the bare origin with no track. Null in Local mode.
     */
    fun buildFeedbackHost(): String? {
        val origin = feedbackHost(getState().appMode, getState().baseUrl) ?: return null
        return buildListenUrl(origin) ?: origin
    }

    private fun buildListenUrl(rawBaseUrl: String): String? {
        val playback = getState().playback
        val trackId = playback.shareTrackIdOrNull() ?: return null
        val baseUrl = rawBaseUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) return null
        val encodedId = encodeUriComponent(trackId)
        val query = when (playback.playMode) {
            PlaybackMode.Autocanonizer -> "mode=autocanonizer"
            PlaybackMode.WubMachine -> "mode=wubmachine"
            PlaybackMode.Jukebox -> tuningParamsForCurrentTrack(getState(), engineTuningParams = engineTuningParams)
        }
        return if (query.isNullOrBlank()) {
            "$baseUrl/listen/$encodedId"
        } else {
            "$baseUrl/listen/$encodedId?$query"
        }
    }

    /** Returns true when the URI was a listen link to a job and a track load was dispatched for it. */
    fun handleDeepLink(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        val uri = runCatching { URI(uriString) }.getOrNull() ?: return false
        val base = getState().baseUrl.trim().trimEnd('/')
        val baseUri = runCatching { URI(base) }.getOrNull()
        if (!matchesKnownListenHost(uri, baseUri)) return false
        val segments = uri.path
            ?.trim('/')
            ?.split('/')
            ?.filter { it.isNotBlank() }
            ?: emptyList()
        if (segments.size < 2 || segments.firstOrNull() != "listen") {
            return false
        }
        val id = decodeUriComponent(segments[1])
        // Listen links name a job; a source id (YouTube, soundcloud:, bandcamp:) is not one.
        if (!isCanonicalJobId(id)) return false
        val queryParams = parseQueryParams(uri.rawQuery)
        val mode = when (queryParams["mode"]?.firstOrNull()) {
            "autocanonizer" -> PlaybackMode.Autocanonizer
            "wubmachine" -> PlaybackMode.WubMachine
            else -> PlaybackMode.Jukebox
        }
        // The link's mode belongs to the track it opens, so this stays off the
        // capture path that records a mode switch on the loaded track.
        setPlaybackMode(mode)
        val tuningParams = if (mode == PlaybackMode.Jukebox) {
            buildQueryWithoutMode(queryParams)
        } else {
            null
        }
        loadTrackById(id, null, null, tuningParams)
        return true
    }

    private fun matchesKnownListenHost(uri: URI, baseUri: URI?): Boolean {
        val uriScheme = uri.scheme?.lowercase()
        val uriHost = uri.host?.lowercase()
        if (uriScheme == "https" && uriHost == CANONICAL_LISTEN_HOST) {
            return true
        }
        if (baseUri == null) {
            return false
        }
        if (uriScheme != baseUri.scheme?.lowercase()) {
            return false
        }
        if (uriHost != baseUri.host?.lowercase()) {
            return false
        }
        if (baseUri.port != -1 && uri.port != baseUri.port) {
            return false
        }
        return true
    }

    private fun parseQueryParams(rawQuery: String?): LinkedHashMap<String, List<String>> {
        if (rawQuery.isNullOrBlank()) return linkedMapOf()
        val params = linkedMapOf<String, MutableList<String>>()
        rawQuery.split('&')
            .filter { it.isNotBlank() }
            .forEach { token ->
                val parts = token.split('=', limit = 2)
                val name = decodeUriComponent(parts[0])
                val value = if (parts.size == 2) decodeUriComponent(parts[1]) else null
                val values = params.getOrPut(name) { mutableListOf() }
                if (value == null) {
                    if (values.isEmpty()) {
                        values.add("")
                    }
                } else {
                    values.add(value)
                }
            }
        return LinkedHashMap(params.mapValues { it.value.toList() })
    }

    private fun buildQueryWithoutMode(paramsMap: LinkedHashMap<String, List<String>>): String? {
        val params = mutableListOf<String>()
        for ((name, values) in paramsMap) {
            if (name == "mode") continue
            if (values.isEmpty() || (values.size == 1 && values.first().isBlank())) {
                params.add(encodeUriComponent(name))
            } else {
                for (value in values) {
                    params.add("${encodeUriComponent(name)}=${encodeUriComponent(value)}")
                }
            }
        }
        return params.joinToString("&").ifBlank { null }
    }

    private fun encodeUriComponent(value: String): String {
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
    }

    private fun decodeUriComponent(value: String): String {
        return URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    }

    private companion object {
        private const val CANONICAL_LISTEN_HOST = "foreverjukebox.com"
    }
}
