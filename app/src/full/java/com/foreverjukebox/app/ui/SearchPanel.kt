package com.foreverjukebox.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import coil3.compose.AsyncImage
import com.foreverjukebox.app.R

@Composable
fun SearchPanel(
    state: UiState,
    onSearch: (String) -> Unit,
    onSpotifySelect: (RemoteMusicSearchItem) -> Unit,
    onYoutubeSelect: (RemoteVideoSearchItem) -> Unit,
    onOpenYoutube: (String) -> Unit,
    onSelectPanelTab: (SearchPanelTab) -> Unit,
    onSubmitUrl: (String) -> Unit,
    onClearUrlError: () -> Unit,
    onUploadFile: (Uri) -> Unit
) {
    val searchState = state.search
    // Hoisted above the sub-tab switch so a typed query and an open preview survive a visit to
    // the Upload tab.
    // Keyed so text saved before the view model cleared the query is not restored over it.
    var query by key(searchState.query) { rememberSaveable { mutableStateOf(searchState.query) } }
    var previewItem by rememberSaveable(stateSaver = PreviewItemSaver) { mutableStateOf(null) }
    var thumbnailFailed by remember { mutableStateOf(false) }
    val uploadTabAvailable = uploadTabAvailable(state.allowUserUrl, state.allowUserUpload)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (uploadTabAvailable) {
                SearchPanelTabs(
                    activeTab = state.searchPanelTab,
                    onTabSelected = onSelectPanelTab
                )
            }
            if (state.searchPanelTab == SearchPanelTab.Upload) {
                AddYourOwnSection(
                    state = state,
                    onSubmitUrl = onSubmitUrl,
                    onClearUrlError = onClearUrlError,
                    onUploadFile = onUploadFile
                )
            } else {
                SearchSection(
                    searchState = searchState,
                    query = query,
                    onQueryChange = { query = it },
                    onSearch = onSearch,
                    onSpotifySelect = onSpotifySelect,
                    onYoutubeSelect = onYoutubeSelect,
                    onPreview = {
                        thumbnailFailed = false
                        previewItem = it
                    }
                )
            }
        }
    }

    previewItem?.let { item ->
        val videoId = item.id?.trim().orEmpty()
        YoutubePreviewDialog(
            videoId = videoId,
            thumbnailFailed = thumbnailFailed,
            onThumbnailFailed = { thumbnailFailed = true },
            onUseResult = {
                previewItem = null
                onYoutubeSelect(item)
            },
            onOpenYoutube = { onOpenYoutube(videoId) },
            onClose = { previewItem = null }
        )
    }
}

@Composable
private fun SearchPanelTabs(
    activeTab: SearchPanelTab,
    onTabSelected: (SearchPanelTab) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SubTabCard(
            label = stringResource(R.string.common_search),
            icon = Icons.Outlined.Search,
            active = activeTab == SearchPanelTab.Search,
            onClick = { onTabSelected(SearchPanelTab.Search) },
            modifier = Modifier.weight(1f)
        )
        SubTabCard(
            label = stringResource(R.string.upload_tab),
            icon = Icons.Outlined.Upload,
            active = activeTab == SearchPanelTab.Upload,
            onClick = { onTabSelected(SearchPanelTab.Upload) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SearchSection(
    searchState: SearchState,
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onSpotifySelect: (RemoteMusicSearchItem) -> Unit,
    onYoutubeSelect: (RemoteVideoSearchItem) -> Unit,
    onPreview: (RemoteVideoSearchItem) -> Unit
) {
    Text(stringResource(R.string.common_search), style = MaterialTheme.typography.labelLarge)
    val trimmedQuery = query.trim()
    val searchInFlight = searchState.spotifyLoading
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text(stringResource(R.string.search_placeholder)) },
        textStyle = MaterialTheme.typography.bodySmall,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            if (searchInFlight || trimmedQuery.isBlank()) return@KeyboardActions
            onSearch(trimmedQuery)
            keyboardController?.hide()
            focusManager.clearFocus()
        }),
        trailingIcon = {
            SquareIconButton(
                onClick = {
                    if (searchInFlight || trimmedQuery.isBlank()) return@SquareIconButton
                    onSearch(trimmedQuery)
                    keyboardController?.hide()
                    focusManager.clearFocus()
                },
                enabled = trimmedQuery.isNotBlank() && !searchInFlight
            ) {
                if (searchInFlight) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = stringResource(R.string.common_search)
                    )
                }
            }
        },
        shape = SurfaceShape,
        modifier = Modifier.fillMaxWidth()
    )

    if (searchState.spotifyLoading) {
        Text(stringResource(R.string.search_spotify_searching), style = MaterialTheme.typography.bodySmall)
    } else if (searchState.spotifyResults.isNotEmpty()) {
        Text(stringResource(R.string.search_hint_step1), style = MaterialTheme.typography.bodySmall)
        // Rows keep an art slot whenever any result has art, so titles line up.
        val showArt = searchState.spotifyResults.any { !it.image.isNullOrBlank() }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(searchState.spotifyResults) { item ->
                SpotifyRow(item = item, showArt = showArt, onSelect = onSpotifySelect)
            }
        }
    }

    if (searchState.youtubeLoading) {
        Text(stringResource(R.string.search_youtube_searching), style = MaterialTheme.typography.bodySmall)
    } else if (searchState.videoMatches.isNotEmpty()) {
        Text(stringResource(R.string.search_hint_step2), style = MaterialTheme.typography.bodySmall)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(searchState.videoMatches) { item ->
                YoutubeRow(
                    item = item,
                    onSelect = onYoutubeSelect,
                    onPreview = onPreview
                )
            }
        }
    }
}

@Composable
private fun AddYourOwnSection(
    state: UiState,
    onSubmitUrl: (String) -> Unit,
    onClearUrlError: () -> Unit,
    onUploadFile: (Uri) -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    if (state.allowUserUrl) {
        var urlInput by rememberSaveable { mutableStateOf("") }
        val trimmedUrl = urlInput.trim()
        val urlError = state.search.urlErrorMessage
        val submitUrl = {
            if (trimmedUrl.isNotBlank()) {
                onSubmitUrl(trimmedUrl)
                keyboardController?.hide()
                focusManager.clearFocus()
            }
        }
        Text(stringResource(R.string.upload_by_url), style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(
            value = urlInput,
            onValueChange = {
                urlInput = it
                if (urlError != null) onClearUrlError()
            },
            label = { Text(stringResource(R.string.upload_url_label)) },
            textStyle = MaterialTheme.typography.bodySmall,
            singleLine = true,
            isError = urlError != null,
            supportingText = urlError?.let { message ->
                { Text(message.resolve(), style = MaterialTheme.typography.labelSmall) }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submitUrl() }),
            trailingIcon = {
                SquareIconButton(
                    onClick = submitUrl,
                    enabled = trimmedUrl.isNotBlank()
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.upload_add_by_link)
                    )
                }
            },
            shape = SurfaceShape,
            modifier = Modifier.fillMaxWidth()
        )
    }
    if (state.allowUserUpload) {
        val filePicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            onUploadFile(uri)
        }
        Text(stringResource(R.string.upload_by_file), style = MaterialTheme.typography.labelLarge)
        SubTabCard(
            label = stringResource(R.string.upload_audio),
            icon = Icons.Outlined.AudioFile,
            iconTint = LocalThemeTokens.current.titleAccent,
            onClick = { filePicker.launch(uploadMimeTypesForPicker(state.allowedUploadExts)) },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SpotifyRow(
    item: RemoteMusicSearchItem,
    showArt: Boolean,
    onSelect: (RemoteMusicSearchItem) -> Unit
) {
    val name = item.name ?: stringResource(R.string.common_untitled)
    val artist = item.artist ?: ""
    val duration = item.duration
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect(item) },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showArt) {
            AlbumArt(url = item.image)
        }
        Text(
            text = titleWithArtist(name, artist),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = formatTrackDuration(duration),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun YoutubeRow(
    item: RemoteVideoSearchItem,
    onSelect: (RemoteVideoSearchItem) -> Unit,
    onPreview: (RemoteVideoSearchItem) -> Unit
) {
    val title = item.title ?: stringResource(R.string.common_untitled)
    val videoId = item.id?.trim().orEmpty()
    if (videoId.isEmpty()) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        VideoThumbnail(videoId = videoId, onClick = { onPreview(item) })
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable { onSelect(item) }
                .padding(start = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = formatTrackDuration(item.duration),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private val RowThumbnailHeight = 36.dp
private val RowVideoThumbnailWidth = 64.dp

// Album art for a Spotify result row, or a note icon when there is none or it fails to load.
@Composable
private fun AlbumArt(url: String?) {
    var failed by remember(url) { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .padding(end = 8.dp)
            .size(RowThumbnailHeight)
            .clip(SurfaceShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNullOrBlank() || failed) {
            Icon(
                imageVector = Icons.Outlined.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        } else {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

// Opens the preview: the thumbnail with a corner popup icon, or the icon alone if the thumbnail fails to load.
@Composable
private fun VideoThumbnail(videoId: String, onClick: () -> Unit) {
    var failed by remember(videoId) { mutableStateOf(false) }
    val thumbnailDescription = stringResource(R.string.search_youtube_thumbnail)
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(width = RowVideoThumbnailWidth, height = RowThumbnailHeight)
            .clip(SurfaceShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = thumbnailDescription }
            .clickable(
                onClickLabel = stringResource(R.string.search_preview_youtube),
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (failed) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        } else {
            AsyncImage(
                model = youtubeRowThumbnailUrl(videoId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .size(14.dp)
                    .clip(SurfaceShape)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                // White on the scrim, whatever the theme, since it sits over a photo.
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(10.dp)
                )
            }
        }
    }
}

@Composable
private fun YoutubePreviewDialog(
    videoId: String,
    thumbnailFailed: Boolean,
    onThumbnailFailed: () -> Unit,
    onUseResult: () -> Unit,
    onOpenYoutube: () -> Unit,
    onClose: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {
            CompactTouchTarget {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onUseResult,
                        colors = pillButtonColors(),
                        border = pillButtonBorder(),
                        shape = PillShape,
                        contentPadding = SmallButtonPadding,
                        modifier = Modifier.heightIn(min = SmallButtonHeight)
                    ) {
                        Text(stringResource(R.string.search_use_result), style = MaterialTheme.typography.labelSmall)
                    }
                    Button(
                        onClick = onOpenYoutube,
                        colors = pillButtonColors(),
                        border = pillButtonBorder(),
                        shape = PillShape,
                        contentPadding = SmallButtonPadding,
                        modifier = Modifier.heightIn(min = SmallButtonHeight)
                    ) {
                        Text(stringResource(R.string.search_open_youtube), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        dismissButton = {
            CompactTouchTarget {
                OutlinedButton(
                    onClick = onClose,
                    colors = pillOutlinedButtonColors(),
                    border = pillButtonBorder(),
                    shape = PillShape,
                    contentPadding = SmallButtonPadding,
                    modifier = Modifier.heightIn(min = SmallButtonHeight)
                ) {
                    Text(stringResource(R.string.common_close), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        title = { Text(stringResource(R.string.search_youtube_preview)) },
        text = {
            if (!thumbnailFailed) {
                AsyncImage(
                    model = youtubeThumbnailUrl(videoId),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onError = { onThumbnailFailed() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(SurfaceShape)
                )
            }
        }
    )
}

private val PreviewItemSaver = listSaver<RemoteVideoSearchItem?, Any?>(
    save = { item -> item?.let { listOf(it.id, it.title, it.duration) } ?: emptyList() },
    restore = { if (it.isEmpty()) null else RemoteVideoSearchItem(it[0] as String?, it[1] as String?, it[2] as Double?) }
)
