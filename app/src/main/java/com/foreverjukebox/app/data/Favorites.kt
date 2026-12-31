package com.foreverjukebox.app.data

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

/**
 * Play mode a favorite or playlist entry was saved in, as spelled on the wire. A mode this build
 * does not know is kept verbatim (and plays as jukebox, see toPlaybackMode) so syncing from a
 * newer web or Android version never downgrades it on the server.
 */
@Serializable
@JvmInline
value class FavoritePlayMode(val wireName: String) {
    companion object {
        val Jukebox = FavoritePlayMode("jukebox")
        val Autocanonizer = FavoritePlayMode("autocanonizer")
        val WubMachine = FavoritePlayMode("wubmachine")
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FavoriteTrack(
    // Servers differ in the name they send; only "uniqueSongId" is accepted by all of them.
    @SerialName("uniqueSongId")
    @JsonNames("jobId")
    val jobId: String,
    val title: String,
    val artist: String,
    val duration: Double? = null,
    val tuningParams: String? = null,
    // Play mode the track was favorited in; absent/null on legacy favorites,
    // which predate autocanonizer favorites and are treated as jukebox.
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val playMode: FavoritePlayMode? = null
)
