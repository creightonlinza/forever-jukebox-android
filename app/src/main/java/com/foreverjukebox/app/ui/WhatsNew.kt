package com.foreverjukebox.app.ui

import com.foreverjukebox.app.R

// A blank version name gets its own title, so no language has to fit a phrase after "v".
internal fun whatsNewTitle(versionName: String): UiText {
    val version = versionName.removePrefix("v").removePrefix("V")
    return if (version.isBlank()) {
        UiText.Res(R.string.whats_new_title_current)
    } else {
        UiText.Res(R.string.whats_new_title, version)
    }
}

internal fun buildWhatsNewPrompt(
    versionCode: Int,
    versionName: String,
    bullets: List<String> = currentWhatsNewBullets
): WhatsNewPrompt {
    val cleanedBullets = bullets
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .ifEmpty { currentWhatsNewBullets }
    return WhatsNewPrompt(
        versionCode = versionCode,
        title = whatsNewTitle(versionName),
        bullets = cleanedBullets
    )
}

internal fun shouldShowAutomaticWhatsNew(
    showAppModeGate: Boolean,
    whatsNewVersionCodeLoaded: Boolean,
    lastShownVersionCode: Int?,
    currentVersionCode: Int,
    currentPrompt: WhatsNewPrompt?
): Boolean {
    if (showAppModeGate) return false
    if (!whatsNewVersionCodeLoaded) return false
    if (currentPrompt != null) return false
    return lastShownVersionCode == null || currentVersionCode > lastShownVersionCode
}

internal fun stateAfterWhatsNewDismissed(
    state: UiState,
    dismissedVersionCode: Int
): UiState {
    return state.copy(
        lastShownWhatsNewVersionCode = dismissedVersionCode,
        whatsNewPrompt = null
    )
}
