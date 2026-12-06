package com.foreverjukebox.app.ui

import java.io.File
import kotlinx.coroutines.CoroutineScope

fun createRemoteSearchController(
    scope: CoroutineScope,
    serverGateway: ServerGateway,
    getState: () -> UiState,
    updateSearchState: ((SearchState) -> SearchState) -> Unit,
    setSearchQuery: (String) -> Unit,
    logError: (String, Throwable) -> Unit,
    feedCacheDir: File
): RemoteSearchController {
    return SearchCoordinator(
        scope = scope,
        serverGateway = serverGateway,
        getState = getState,
        updateSearchState = updateSearchState,
        setSearchQuery = setSearchQuery,
        logError = logError,
        feedCacheDir = feedCacheDir
    )
}
