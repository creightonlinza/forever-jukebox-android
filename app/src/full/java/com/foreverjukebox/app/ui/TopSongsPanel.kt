package com.foreverjukebox.app.ui

import androidx.compose.ui.res.stringResource
import com.foreverjukebox.app.R
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import android.widget.Toast
import kotlinx.coroutines.launch
import com.foreverjukebox.app.data.FavoritePlayMode
import com.foreverjukebox.app.data.FavoriteTrack
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
@Suppress("AssignedValueIsNeverRead")
fun TopSongsPanel(
    items: List<RemoteSongItem>,
    trendingItems: List<RemoteSongItem>,
    recentItems: List<RemoteSongItem>,
    favorites: List<FavoriteTrack>,
    loading: Boolean,
    topSongsErrorMessage: String?,
    trendingLoading: Boolean,
    trendingErrorMessage: String?,
    recentLoading: Boolean,
    recentErrorMessage: String?,
    favoritesLoading: Boolean,
    topSongsLimit: Int,
    maxFavorites: Int,
    activeTab: TopSongsTab,
    onTabSelected: (TopSongsTab) -> Unit,
    onRefreshTopSongs: () -> Unit,
    onRefreshTrendingSongs: () -> Unit,
    onRefreshRecentSongs: () -> Unit,
    onRefreshFavorites: () -> Unit,
    onSelect: (String, String?, String?, String?) -> Unit,
    onLongSelect: (String, String?, String?, String?) -> Unit,
    onFavoriteSelect: (String, String?, String?, String?, FavoritePlayMode?) -> Unit,
    onFavoriteLongSelect: (String, String?, String?, String?, FavoritePlayMode?) -> Unit,
    onRemoveFavorite: (String) -> Unit,
    favoritesSortKey: FavoriteSortKey,
    favoritesSortDirection: FavoriteSortDirection,
    onFavoritesSortChange: (FavoriteSortKey, FavoriteSortDirection) -> Unit,
    favoritesSyncCode: String?,
    allowFavoritesSync: Boolean,
    onCreateSync: () -> Unit,
    onFetchSync: suspend (String) -> List<FavoriteTrack>?,
    onApplySync: (String, List<FavoriteTrack>) -> Unit
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val hasSyncCode = allowFavoritesSync && !favoritesSyncCode.isNullOrBlank()
    var showSyncMenu by remember { mutableStateOf(false) }
    var showEnterDialog by rememberSaveable { mutableStateOf(false) }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }
    var hasAttemptedTopSongsLoad by remember { mutableStateOf(false) }
    var hasAttemptedTrendingLoad by remember { mutableStateOf(false) }
    var hasAttemptedRecentLoad by remember { mutableStateOf(false) }
    var syncInput by rememberSaveable { mutableStateOf("") }
    var pendingFavorites by remember { mutableStateOf<List<FavoriteTrack>>(emptyList()) }
    var pendingCode by remember { mutableStateOf("") }
    var showCreateButton by rememberSaveable { mutableStateOf(true) }
    var favoritesQuery by rememberSaveable { mutableStateOf("") }
    // Hoisted above the sub-tab switch so each list keeps its scroll position while another
    // sub-tab is shown and when the favorites list moves in or out of PullToRefreshBox.
    val topSongsListState = rememberLazyListState()
    val trendingListState = rememberLazyListState()
    val recentListState = rememberLazyListState()
    val favoritesListState = rememberLazyListState()
    var createHint by remember { mutableIntStateOf(R.string.favorites_create_hint) }
    val untitled = stringResource(R.string.common_untitled)

    LaunchedEffect(showCreateDialog) {
        if (showCreateDialog) {
            showCreateButton = true
            createHint = if (hasSyncCode) R.string.favorites_share_hint else R.string.favorites_create_hint
        }
    }
    LaunchedEffect(loading) {
        if (loading) hasAttemptedTopSongsLoad = true
    }
    LaunchedEffect(trendingLoading) {
        if (trendingLoading) hasAttemptedTrendingLoad = true
    }
    LaunchedEffect(recentLoading) {
        if (recentLoading) hasAttemptedRecentLoad = true
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = SurfaceShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TopSongsTabs(activeTab = activeTab, onTabSelected = onTabSelected)
            if (activeTab == TopSongsTab.TopSongs) {
                Text(
                    stringResource(R.string.top_tracks_top, topSongsLimit),
                    style = MaterialTheme.typography.labelLarge
                )
                PullToRefreshBox(
                    isRefreshing = loading,
                    onRefresh = onRefreshTopSongs,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (items.isNotEmpty()) {
                        LazyColumn(
                            state = topSongsListState,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(items) { index, item ->
                                val title = item.title
                                val artist = item.artist
                                val displayTitle = title ?: untitled
                                val trackId = trackIdFromRemoteSong(item) ?: return@itemsIndexed
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(
                                            onClick = {
                                                onSelect(
                                                    trackId,
                                                    title,
                                                    artist,
                                                    null
                                                )
                                            },
                                            onLongClick = {
                                                onLongSelect(
                                                    trackId,
                                                    title,
                                                    artist,
                                                    null
                                                )
                                            }
                                        ),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${index + 1}.",
                                        modifier = Modifier.alignByBaseline(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = titleWithArtist(displayTitle, artist),
                                        modifier = Modifier
                                            .weight(1f)
                                            .alignByBaseline(),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    } else if (loading || !hasAttemptedTopSongsLoad) {
                        ListLoadingPlaceholder()
                    } else if (!topSongsErrorMessage.isNullOrBlank()) {
                        ListLoadingFailedStatus(
                            message = topSongsErrorMessage,
                            onRetry = onRefreshTopSongs
                        )
                    } else {
                        ListStatusMessage(text = stringResource(R.string.top_tracks_empty_top))
                    }
                }
            } else if (activeTab == TopSongsTab.Trending) {
                Text(stringResource(R.string.top_tracks_trending), style = MaterialTheme.typography.labelLarge)
                PullToRefreshBox(
                    isRefreshing = trendingLoading,
                    onRefresh = onRefreshTrendingSongs,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (trendingItems.isNotEmpty()) {
                        LazyColumn(
                            state = trendingListState,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(trendingItems) { index, item ->
                                val title = item.title
                                val artist = item.artist
                                val displayTitle = title ?: untitled
                                val trackId = trackIdFromRemoteSong(item) ?: return@itemsIndexed
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(
                                            onClick = {
                                                onSelect(
                                                    trackId,
                                                    title,
                                                    artist,
                                                    null
                                                )
                                            },
                                            onLongClick = {
                                                onLongSelect(
                                                    trackId,
                                                    title,
                                                    artist,
                                                    null
                                                )
                                            }
                                        ),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${index + 1}.",
                                        modifier = Modifier.alignByBaseline(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = titleWithArtist(displayTitle, artist),
                                        modifier = Modifier
                                            .weight(1f)
                                            .alignByBaseline(),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    } else if (trendingLoading || !hasAttemptedTrendingLoad) {
                        ListLoadingPlaceholder()
                    } else if (!trendingErrorMessage.isNullOrBlank()) {
                        ListLoadingFailedStatus(
                            message = trendingErrorMessage,
                            onRetry = onRefreshTrendingSongs
                        )
                    } else {
                        ListStatusMessage(text = stringResource(R.string.top_tracks_empty_trending))
                    }
                }
            } else if (activeTab == TopSongsTab.Recent) {
                Text(
                    stringResource(R.string.top_tracks_recent, topSongsLimit),
                    style = MaterialTheme.typography.labelLarge
                )
                PullToRefreshBox(
                    isRefreshing = recentLoading,
                    onRefresh = onRefreshRecentSongs,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (recentItems.isNotEmpty()) {
                        LazyColumn(
                            state = recentListState,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(recentItems) { index, item ->
                                val title = item.title
                                val artist = item.artist
                                val displayTitle = title ?: untitled
                                val trackId = trackIdFromRemoteSong(item) ?: return@itemsIndexed
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(
                                            onClick = {
                                                onSelect(
                                                    trackId,
                                                    title,
                                                    artist,
                                                    null
                                                )
                                            },
                                            onLongClick = {
                                                onLongSelect(
                                                    trackId,
                                                    title,
                                                    artist,
                                                    null
                                                )
                                            }
                                        ),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${index + 1}.",
                                        modifier = Modifier.alignByBaseline(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = titleWithArtist(displayTitle, artist),
                                        modifier = Modifier
                                            .weight(1f)
                                            .alignByBaseline(),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    } else if (recentLoading || !hasAttemptedRecentLoad) {
                        ListLoadingPlaceholder()
                    } else if (!recentErrorMessage.isNullOrBlank()) {
                        ListLoadingFailedStatus(
                            message = recentErrorMessage,
                            onRetry = onRefreshRecentSongs
                        )
                    } else {
                        ListStatusMessage(text = stringResource(R.string.top_tracks_empty_recent))
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(stringResource(R.string.favorites_title), style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = "${favorites.size} / $maxFavorites",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (allowFavoritesSync) {
                        SquareIconButton(onClick = { showSyncMenu = true }, modifier = Modifier.size(24.dp)) {
                            Icon(
                                imageVector = if (hasSyncCode) Icons.Outlined.Cloud else Icons.Outlined.CloudOff,
                                contentDescription = stringResource(R.string.favorites_sync),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showSyncMenu,
                            onDismissRequest = { showSyncMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    val label = if (hasSyncCode) {
                                        R.string.favorites_view_code
                                    } else {
                                        R.string.favorites_create_code
                                    }
                                    Text(stringResource(label))
                                },
                                onClick = {
                                    showSyncMenu = false
                                    showCreateDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.favorites_enter_code)) },
                                onClick = {
                                    showSyncMenu = false
                                    showEnterDialog = true
                                }
                            )
                        }
                    }
                }
                val favoritesPullRefreshEnabled = allowFavoritesSync && hasSyncCode
                if (favoritesPullRefreshEnabled) {
                    PullToRefreshBox(
                        isRefreshing = favoritesLoading,
                        onRefresh = onRefreshFavorites,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FavoritesListContent(
                            favorites = favorites,
                            rawQuery = favoritesQuery,
                            listState = favoritesListState,
                            onQueryChange = { favoritesQuery = it },
                            loading = favoritesLoading,
                            showLoadingSpinner = false,
                            onSelect = onFavoriteSelect,
                            onLongSelect = onFavoriteLongSelect,
                            onRemoveFavorite = onRemoveFavorite,
                            sortKey = favoritesSortKey,
                            sortDirection = favoritesSortDirection,
                            onSortChange = onFavoritesSortChange
                        )
                    }
                } else {
                    FavoritesListContent(
                        favorites = favorites,
                        rawQuery = favoritesQuery,
                        listState = favoritesListState,
                        onQueryChange = { favoritesQuery = it },
                        loading = favoritesLoading,
                        showLoadingSpinner = true,
                        onSelect = onFavoriteSelect,
                        onLongSelect = onFavoriteLongSelect,
                        onRemoveFavorite = onRemoveFavorite,
                        sortKey = favoritesSortKey,
                        sortDirection = favoritesSortDirection,
                        onSortChange = onFavoritesSortChange
                    )
                }
            }
        }
    }

    if (showEnterDialog) {
        AlertDialog(
            onDismissRequest = {
                showEnterDialog = false
                syncInput = ""
            },
            title = { Text(stringResource(R.string.favorites_sync_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.favorites_enter_hint))
                    OutlinedTextField(
                        value = syncInput,
                        onValueChange = { syncInput = it },
                        placeholder = { Text("the-forever-jukebox") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Done
                        )
                    )
                }
            },
            confirmButton = {
                val enterCodeFirst = stringResource(R.string.favorites_enter_code_first)
                val syncFailed = stringResource(R.string.favorites_sync_failed)
                Button(
                    onClick = {
                        val code = syncInput.trim()
                        if (code.isBlank()) {
                            Toast.makeText(appContext, enterCodeFirst, Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        scope.launch {
                            val result = onFetchSync(code)
                            if (result == null) {
                                Toast.makeText(appContext, syncFailed, Toast.LENGTH_SHORT).show()
                            } else {
                                pendingFavorites = result
                                pendingCode = code.lowercase()
                                showEnterDialog = false
                                syncInput = ""
                                showConfirmDialog = true
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.favorites_sync_action))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    showEnterDialog = false
                    syncInput = ""
                }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = {
                showCreateDialog = false
                syncInput = ""
            },
            title = { Text(stringResource(R.string.favorites_sync_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(createHint))
                    if (hasSyncCode) {
                        OutlinedTextField(
                            value = favoritesSyncCode ?: "",
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Done
                            )
                        )
                    }
                }
            },
            confirmButton = {
                if (showCreateButton) {
                    Button(
                        onClick = {
                            showCreateButton = false
                            createHint = R.string.favorites_share_hint
                            onCreateSync()
                        }
                    ) {
                        Text(
                            stringResource(
                                if (hasSyncCode) R.string.favorites_create_new_code else R.string.favorites_create_code
                            )
                        )
                    }
                }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    showCreateDialog = false
                    syncInput = ""
                }) {
                    Text(stringResource(R.string.common_close))
                }
            }
        )
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = {
                showConfirmDialog = false
                syncInput = ""
            },
            title = { Text(stringResource(R.string.favorites_replace_title)) },
            text = { Text(stringResource(R.string.favorites_replace_confirm)) },
            confirmButton = {
                val favoritesUpdated = stringResource(R.string.favorites_updated)
                Button(
                    onClick = {
                        onApplySync(pendingCode, pendingFavorites)
                        showConfirmDialog = false
                        Toast.makeText(appContext, favoritesUpdated, Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text(stringResource(R.string.favorites_replace_action))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    showConfirmDialog = false
                    syncInput = ""
                }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavoritesListContent(
    favorites: List<FavoriteTrack>,
    rawQuery: String,
    listState: LazyListState,
    onQueryChange: (String) -> Unit,
    loading: Boolean,
    showLoadingSpinner: Boolean,
    onSelect: (String, String?, String?, String?, FavoritePlayMode?) -> Unit,
    onLongSelect: (String, String?, String?, String?, FavoritePlayMode?) -> Unit,
    onRemoveFavorite: (String) -> Unit,
    sortKey: FavoriteSortKey,
    sortDirection: FavoriteSortDirection,
    onSortChange: (FavoriteSortKey, FavoriteSortDirection) -> Unit
) {
    val trimmedQuery = rawQuery.trim()
    val filteredFavorites = filterFavorites(favorites, rawQuery)
    val sortedFavorites = sortFavoritesForDisplay(filteredFavorites, sortKey, sortDirection)
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val onSortSelected: (FavoriteSortKey) -> Unit = { selectedKey ->
        if (sortKey == selectedKey) {
            onSortChange(selectedKey, sortDirection.toggled())
        } else {
            onSortChange(selectedKey, FavoriteSortDirection.Ascending)
        }
    }

    if (loading) {
        if (showLoadingSpinner) {
            ListStatusMessage(
                text = stringResource(R.string.favorites_loading),
                loading = true
            )
        } else {
            ListLoadingPlaceholder()
        }
    } else if (favorites.isEmpty()) {
        ListStatusMessage(text = stringResource(R.string.favorites_none))
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = rawQuery,
                onValueChange = onQueryChange,
                label = { Text(stringResource(R.string.favorites_search_placeholder)) },
                textStyle = MaterialTheme.typography.bodySmall,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                trailingIcon = {
                    if (trimmedQuery.isNotEmpty()) {
                        SquareIconButton(
                            onClick = {
                                onQueryChange("")
                                focusRequester.requestFocus()
                                keyboardController?.show()
                            }
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.favorites_clear_search)
                            )
                        }
                    }
                },
                shape = SurfaceShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
            )
            if (filteredFavorites.isEmpty()) {
                ListStatusMessage(text = stringResource(R.string.favorites_none_matching, trimmedQuery))
            } else {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FavoritesTableHeader(
                            sortKey = sortKey,
                            sortDirection = sortDirection,
                            onSortSelected = onSortSelected
                        )
                    }
                    items(sortedFavorites) { item ->
                        val title = item.title
                        val artist = item.artist
                        val displayTitle = title.ifBlank { stringResource(R.string.common_untitled) }
                        val displayArtist = favoriteDisplayArtist(artist)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        onSelect(
                                            item.uniqueSongId,
                                            title,
                                            artist,
                                            item.tuningParams,
                                            item.playMode
                                        )
                                    },
                                    onLongClick = {
                                        onLongSelect(
                                            item.uniqueSongId,
                                            title,
                                            artist,
                                            item.tuningParams,
                                            item.playMode
                                        )
                                    }
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f, fill = true)
                                    .alignByBaseline(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = displayTitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (!item.tuningParams.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        Icons.Outlined.Tune,
                                        contentDescription = stringResource(R.string.favorites_custom_tuning),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            Text(
                                text = displayArtist,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(0.8f, fill = true)
                                    .alignByBaseline()
                            )
                            SquareIconButton(
                                onClick = { onRemoveFavorite(item.uniqueSongId) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.favorites_remove),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoritesTableHeader(
    sortKey: FavoriteSortKey,
    sortDirection: FavoriteSortDirection,
    onSortSelected: (FavoriteSortKey) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FavoritesSortHeaderCell(
            text = stringResource(R.string.common_title),
            column = FavoriteSortKey.Title,
            sortKey = sortKey,
            sortDirection = sortDirection,
            onSortSelected = onSortSelected,
            modifier = Modifier.weight(1f, fill = true)
        )
        FavoritesSortHeaderCell(
            text = stringResource(R.string.common_artist),
            column = FavoriteSortKey.Artist,
            sortKey = sortKey,
            sortDirection = sortDirection,
            onSortSelected = onSortSelected,
            modifier = Modifier.weight(0.8f, fill = true)
        )
        Spacer(modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun FavoritesSortHeaderCell(
    text: String,
    column: FavoriteSortKey,
    sortKey: FavoriteSortKey,
    sortDirection: FavoriteSortDirection,
    onSortSelected: (FavoriteSortKey) -> Unit,
    modifier: Modifier = Modifier
) {
    val active = sortKey == column
    Row(
        modifier = modifier
            .clickable { onSortSelected(column) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (active) {
            Spacer(modifier = Modifier.width(2.dp))
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = if (sortDirection == FavoriteSortDirection.Ascending) {
                    stringResource(R.string.input_sorted_ascending)
                } else {
                    stringResource(R.string.input_sorted_descending)
                },
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer {
                        rotationZ = if (sortDirection == FavoriteSortDirection.Ascending) {
                            180f
                        } else {
                            0f
                        }
                    }
            )
        }
    }
}

@Composable
private fun ListLoadingPlaceholder() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp)
    )
}

@Composable
private fun ListStatusMessage(
    text: String,
    loading: Boolean = false
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun ListLoadingFailedStatus(
    message: String,
    onRetry: () -> Unit
) {
    LoadingFailedStatus(
        message = message,
        onRetry = onRetry,
        modifier = Modifier.heightIn(min = 120.dp)
    )
}

@Composable
private fun TopSongsTabs(activeTab: TopSongsTab, onTabSelected: (TopSongsTab) -> Unit) {
    val tokens = LocalThemeTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SubTabCard(
                label = stringResource(R.string.top_tracks_all_time),
                icon = Icons.Outlined.EmojiEvents,
                active = activeTab == TopSongsTab.TopSongs,
                onClick = { onTabSelected(TopSongsTab.TopSongs) },
                modifier = Modifier.weight(1f)
            )
            SubTabCard(
                label = stringResource(R.string.top_tracks_trending),
                icon = Icons.AutoMirrored.Outlined.TrendingUp,
                active = activeTab == TopSongsTab.Trending,
                onClick = { onTabSelected(TopSongsTab.Trending) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SubTabCard(
                label = stringResource(R.string.top_tracks_recents),
                icon = Icons.Outlined.History,
                active = activeTab == TopSongsTab.Recent,
                onClick = { onTabSelected(TopSongsTab.Recent) },
                modifier = Modifier.weight(1f)
            )
            SubTabCard(
                label = stringResource(R.string.favorites_title),
                icon = Icons.Filled.Star,
                iconTint = tokens.beatFill,
                active = activeTab == TopSongsTab.Favorites,
                onClick = { onTabSelected(TopSongsTab.Favorites) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}
