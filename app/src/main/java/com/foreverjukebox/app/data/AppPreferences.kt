package com.foreverjukebox.app.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.foreverjukebox.app.visualization.defaultVisualizationIndex
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

private val Context.dataStore by preferencesDataStore(name = "fj_preferences")

enum class ThemeMode {
    System,
    Light,
    Dark
}

/** Theme used when no theme is saved; matches the web app's default. */
val DefaultThemeMode = ThemeMode.Dark

/** Resolves a stored theme name; a missing or unknown value gives [DefaultThemeMode]. */
fun themeModeFromStored(raw: String?): ThemeMode =
    ThemeMode.entries.firstOrNull { it.name == raw } ?: DefaultThemeMode

private val KEY_BASE_URL = stringPreferencesKey("base_url")
private val KEY_APP_CONFIG = stringPreferencesKey("app_config")

// One write: the new address starts a config fetch, and a later clear would remove what that fetch stored.
internal fun writeBaseUrl(prefs: MutablePreferences, url: String, serverChanged: Boolean) {
    prefs[KEY_BASE_URL] = url
    if (serverChanged) prefs.remove(KEY_APP_CONFIG)
}

private val KEY_SPECTRUM_ENABLED = booleanPreferencesKey("spectrum_enabled")

/** Spectrum bars behind the jukebox viz; off when unset, as on the web app. */
internal fun readSpectrumEnabled(prefs: Preferences): Boolean = prefs[KEY_SPECTRUM_ENABLED] ?: false

internal fun writeSpectrumEnabled(prefs: MutablePreferences, enabled: Boolean) {
    prefs[KEY_SPECTRUM_ENABLED] = enabled
}

@Serializable
enum class SavedPlaylistTrackType {
    Server,
    LocalCached
}

@Serializable
data class SavedPlaylistTrack(
    val id: String,
    val type: SavedPlaylistTrackType,
    val title: String? = null,
    val artist: String? = null,
    val tuningParams: String? = null,
    val playMode: FavoritePlayMode? = null
)

@Serializable
data class SavedPlaylist(
    @Serializable(with = LenientSavedPlaylistTrackListSerializer::class)
    val tracks: List<SavedPlaylistTrack> = emptyList(),
    // Position to resume from on the next launch; absent in playlists written before it existed.
    val lastIndex: Int? = null
)

internal fun encodeSavedPlaylist(
    playlist: SavedPlaylist,
    json: Json = tolerantJson()
): String {
    return json.encodeToString(SavedPlaylist.serializer(), playlist)
}

/**
 * Accepts the current object shape and the legacy bare track array. Entries that cannot be decoded
 * are dropped and the resume index follows the entry it pointed at; wholly malformed input decodes
 * as empty.
 */
internal fun decodeSavedPlaylist(
    raw: String?,
    json: Json = tolerantJson()
): SavedPlaylist {
    if (raw.isNullOrBlank()) return SavedPlaylist()
    return try {
        when (val element = json.parseToJsonElement(raw)) {
            is JsonArray -> SavedPlaylist(tracks = decodeSavedPlaylistTracks(json, element).items)
            is JsonObject -> {
                val tracks = decodeSavedPlaylistTracks(json, element["tracks"] as? JsonArray)
                val lastIndex = (element["lastIndex"] as? JsonPrimitive)?.intOrNull
                SavedPlaylist(
                    tracks = tracks.items,
                    lastIndex = lastIndex?.let(tracks::remapIndex)
                )
            }
            else -> SavedPlaylist()
        }
    } catch (_: Exception) {
        SavedPlaylist()
    }
}

private fun decodeSavedPlaylistTracks(json: Json, array: JsonArray?): LenientListResult<SavedPlaylistTrack> {
    return decodeLenientList(json, SavedPlaylistTrack.serializer(), array ?: JsonArray(emptyList()))
}

/** Entries that cannot be decoded are dropped; wholly malformed input decodes as empty. */
internal fun decodeFavorites(raw: String?, json: Json = tolerantJson()): List<FavoriteTrack> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
        json.decodeFromString(LenientFavoriteTrackListSerializer, raw)
    } catch (_: Exception) {
        emptyList()
    }
}

/** The last list the server confirmed for one server and sync code; local edits are the difference to it. */
@Serializable
data class FavoritesSyncBase(
    val server: String,
    val code: String,
    @Serializable(with = LenientFavoriteTrackListSerializer::class)
    val favorites: List<FavoriteTrack>
)

/** Where the favorites list and its sync state are kept. */
interface FavoritesStore {
    /** With a sync base, both values change in one write. */
    suspend fun setFavorites(items: List<FavoriteTrack>, syncBase: FavoritesSyncBase? = null)

    /** Null forgets the code and the sync base with it. */
    suspend fun setFavoritesSyncCode(code: String?)
}

class AppPreferences(private val context: Context) : FavoritesStore {
    companion object {
        private val KEY_ADMIN_KEY = stringPreferencesKey("admin_key")
        private val KEY_APP_MODE = stringPreferencesKey("app_mode")
        private val KEY_THEME = stringPreferencesKey("theme")
        private val KEY_VIZ_INDEX = intPreferencesKey("viz_index")
        private val KEY_FAVORITES = stringPreferencesKey("favorites")
        private val KEY_FAVORITES_SYNC_CODE = stringPreferencesKey("favorites_sync_code")
        private val KEY_FAVORITES_SYNC_BASE = stringPreferencesKey("favorites_sync_base")
        private val KEY_FAVORITES_SORT_KEY = stringPreferencesKey("favorites_sort_key")
        private val KEY_FAVORITES_SORT_DIRECTION =
            stringPreferencesKey("favorites_sort_direction")
        private val KEY_LOCAL_ANALYSIS_SORT_KEY = stringPreferencesKey("local_analysis_sort_key")
        private val KEY_LOCAL_ANALYSIS_SORT_DIRECTION =
            stringPreferencesKey("local_analysis_sort_direction")
        private val KEY_CANONIZER_FINISH = booleanPreferencesKey("canonizer_finish_out_song")
        private val KEY_WUB_MACHINE_LOOP = booleanPreferencesKey("wub_machine_loop")
        private val KEY_HIGHLIGHT_ANCHOR_BRANCH = booleanPreferencesKey("highlight_anchor_branch")
        private val KEY_HIGHLIGHT_UPCOMING_JUMP = booleanPreferencesKey("highlight_upcoming_jump")
        private val KEY_LOADING_AUDIO_FEEDBACK = booleanPreferencesKey("loading_audio_feedback")
        private val KEY_CAST_DEBUG_OVERLAY = booleanPreferencesKey("cast_debug_overlay")
        private val KEY_SAVED_PLAYLIST = stringPreferencesKey("saved_playlist")
        private val KEY_WHATS_NEW_VERSION_CODE = intPreferencesKey("whats_new_version_code")
        private val KEY_DELETE_TOKENS = stringPreferencesKey("delete_tokens")
    }

    private val json = tolerantJson()

    val baseUrl: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_BASE_URL]
    }

    val adminKey: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_ADMIN_KEY]
    }

    val appMode: Flow<AppMode?> = context.dataStore.data.map { prefs ->
        appModeFromString(prefs[KEY_APP_MODE])
    }

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        themeModeFromStored(prefs[KEY_THEME])
    }

    val activeVizIndex: Flow<Int> = context.dataStore.data.map { prefs ->
        prefs[KEY_VIZ_INDEX] ?: defaultVisualizationIndex
    }

    val favorites: Flow<List<FavoriteTrack>> = context.dataStore.data.map { prefs ->
        decodeFavorites(prefs[KEY_FAVORITES], json)
    }

    val favoritesSyncBase: Flow<FavoritesSyncBase?> = context.dataStore.data.map { prefs ->
        prefs[KEY_FAVORITES_SYNC_BASE]?.let { runCatching { json.decodeFromString(FavoritesSyncBase.serializer(), it) }.getOrNull() }
    }

    val favoritesSyncCode: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_FAVORITES_SYNC_CODE]
    }

    val favoritesSortKey: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_FAVORITES_SORT_KEY]
    }

    val favoritesSortDirection: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_FAVORITES_SORT_DIRECTION]
    }

    val localAnalysisSortKey: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_LOCAL_ANALYSIS_SORT_KEY]
    }

    val localAnalysisSortDirection: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[KEY_LOCAL_ANALYSIS_SORT_DIRECTION]
    }

    // Every write to any key re-emits the whole preference set, so the config is deduplicated here
    // rather than making each collector tolerate replays of a value it has already applied.
    val appConfig: Flow<ServerAppConfig?> = context.dataStore.data.map { prefs ->
        val raw = prefs[KEY_APP_CONFIG] ?: return@map null
        runCatching { json.decodeFromString<ServerAppConfig>(raw) }.getOrNull()
    }.distinctUntilChanged()

    val canonizerFinishOutSong: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_CANONIZER_FINISH] ?: false
    }

    val wubMachineLoop: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_WUB_MACHINE_LOOP] ?: false
    }

    val highlightAnchorBranch: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_HIGHLIGHT_ANCHOR_BRANCH] ?: false
    }

    val highlightUpcomingJump: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_HIGHLIGHT_UPCOMING_JUMP] ?: true
    }

    val loadingAudioFeedback: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_LOADING_AUDIO_FEEDBACK] ?: false
    }

    val castDebugOverlay: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_CAST_DEBUG_OVERLAY] ?: false
    }

    val spectrumEnabled: Flow<Boolean> = context.dataStore.data.map(::readSpectrumEnabled)

    val savedPlaylist: Flow<SavedPlaylist> = context.dataStore.data.map { prefs ->
        decodeSavedPlaylist(prefs[KEY_SAVED_PLAYLIST], json)
    }

    val whatsNewVersionCode: Flow<Int?> = context.dataStore.data.map { prefs ->
        prefs[KEY_WHATS_NEW_VERSION_CODE]
    }

    val deleteTokens: Flow<Map<String, SavedDeleteToken>> = context.dataStore.data.map { prefs ->
        decodeDeleteTokens(prefs[KEY_DELETE_TOKENS], json)
    }

    /** A cached config does not outlive the server that sent it. */
    suspend fun setBaseUrl(url: String, serverChanged: Boolean) {
        context.dataStore.edit { prefs -> writeBaseUrl(prefs, url, serverChanged) }
    }

    suspend fun setAdminKey(key: String) {
        context.dataStore.edit { prefs ->
            val trimmedKey = key.trim()
            if (trimmedKey.isBlank()) {
                prefs.remove(KEY_ADMIN_KEY)
            } else {
                prefs[KEY_ADMIN_KEY] = trimmedKey
            }
        }
    }

    suspend fun setAppMode(mode: AppMode) {
        context.dataStore.edit { prefs ->
            prefs[KEY_APP_MODE] = mode.name
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { prefs ->
            prefs[KEY_THEME] = mode.name
        }
    }

    suspend fun setActiveVizIndex(index: Int) {
        context.dataStore.edit { prefs ->
            prefs[KEY_VIZ_INDEX] = index
        }
    }

    override suspend fun setFavorites(items: List<FavoriteTrack>, syncBase: FavoritesSyncBase?) {
        context.dataStore.edit { prefs ->
            val payload = json.encodeToString(ListSerializer(FavoriteTrack.serializer()), items)
            prefs[KEY_FAVORITES] = payload
            if (syncBase != null) prefs[KEY_FAVORITES_SYNC_BASE] = json.encodeToString(FavoritesSyncBase.serializer(), syncBase)
        }
    }

    override suspend fun setFavoritesSyncCode(code: String?) {
        context.dataStore.edit { prefs ->
            if (code.isNullOrBlank()) {
                prefs.remove(KEY_FAVORITES_SYNC_CODE)
                prefs.remove(KEY_FAVORITES_SYNC_BASE)
            } else {
                prefs[KEY_FAVORITES_SYNC_CODE] = code.trim().lowercase()
            }
        }
    }

    suspend fun setFavoritesSort(sortKey: String, sortDirection: String) {
        context.dataStore.edit { prefs ->
            prefs[KEY_FAVORITES_SORT_KEY] = sortKey
            prefs[KEY_FAVORITES_SORT_DIRECTION] = sortDirection
        }
    }

    suspend fun setLocalAnalysisSort(sortKey: String, sortDirection: String) {
        context.dataStore.edit { prefs ->
            prefs[KEY_LOCAL_ANALYSIS_SORT_KEY] = sortKey
            prefs[KEY_LOCAL_ANALYSIS_SORT_DIRECTION] = sortDirection
        }
    }

    suspend fun setAppConfig(config: ServerAppConfig) {
        context.dataStore.edit { prefs ->
            prefs[KEY_APP_CONFIG] = json.encodeToString(config)
        }
    }

    suspend fun setCanonizerFinishOutSong(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_CANONIZER_FINISH] = enabled
        }
    }

    suspend fun setWubMachineLoop(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_WUB_MACHINE_LOOP] = enabled
        }
    }

    suspend fun setHighlightAnchorBranch(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_HIGHLIGHT_ANCHOR_BRANCH] = enabled
        }
    }

    suspend fun setHighlightUpcomingJump(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_HIGHLIGHT_UPCOMING_JUMP] = enabled
        }
    }

    suspend fun setLoadingAudioFeedback(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_LOADING_AUDIO_FEEDBACK] = enabled
        }
    }

    suspend fun setCastDebugOverlay(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_CAST_DEBUG_OVERLAY] = enabled
        }
    }

    suspend fun setSpectrumEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs -> writeSpectrumEnabled(prefs, enabled) }
    }

    suspend fun setSavedPlaylist(playlist: SavedPlaylist) {
        context.dataStore.edit { prefs ->
            if (playlist.tracks.isEmpty()) {
                prefs.remove(KEY_SAVED_PLAYLIST)
            } else {
                prefs[KEY_SAVED_PLAYLIST] = encodeSavedPlaylist(playlist, json)
            }
        }
    }

    suspend fun setWhatsNewVersionCode(versionCode: Int) {
        context.dataStore.edit { prefs ->
            prefs[KEY_WHATS_NEW_VERSION_CODE] = versionCode
        }
    }

    suspend fun setDeleteTokens(tokens: Map<String, SavedDeleteToken>) {
        context.dataStore.edit { prefs ->
            if (tokens.isEmpty()) {
                prefs.remove(KEY_DELETE_TOKENS)
            } else {
                prefs[KEY_DELETE_TOKENS] = encodeDeleteTokens(tokens, json)
            }
        }
    }

    private fun appModeFromString(raw: String?): AppMode? {
        return when (raw) {
            AppMode.Local.name -> AppMode.Local
            AppMode.Server.name -> AppMode.Server
            else -> null
        }
    }
}
