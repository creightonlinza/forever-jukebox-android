package com.foreverjukebox.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.AppMode

private val BottomNavBarMinHeight = 64.dp

@Composable
fun BottomNavBar(state: UiState, onTabSelected: (TabId) -> Unit, twoPane: Boolean = false) {
    val tokens = LocalThemeTokens.current
    val tabs = navBarTabs(state.appMode, twoPane)
    NavigationBar(
        containerColor = tokens.background,
        contentColor = tokens.onBackground,
        // The app column already applies navigation-bar insets.
        windowInsets = WindowInsets(0.dp),
        modifier = Modifier.heightIn(min = BottomNavBarMinHeight)
    ) {
        tabs.forEach { tabId ->
            NavigationBarItem(
                selected = state.activeTab == tabId,
                onClick = { onTabSelected(tabId) },
                // Without its own minimum, a Material item is at least 80dp high.
                modifier = Modifier.heightIn(min = BottomNavBarMinHeight),
                icon = {
                    Icon(
                        imageVector = navIconForTab(tabId),
                        contentDescription = null
                    )
                },
                label = {
                    Text(
                        text = stringResource(navLabelForTab(tabId)),
                        style = MaterialTheme.typography.labelSmall,
                        // The bar grows with its labels, so a second line would make it taller.
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = tokens.accent,
                    selectedTextColor = tokens.accent,
                    unselectedIconColor = tokens.muted,
                    unselectedTextColor = tokens.muted,
                    indicatorColor = tokens.controlSurface
                )
            )
        }
    }
}

// Two-pane mode shows the Listen screen in its own pane, so the bar leaves it out.
internal fun navBarTabs(mode: AppMode?, twoPane: Boolean): List<TabId> =
    if (twoPane) tabsForMode(mode) - TabId.Play else tabsForMode(mode)

@StringRes
internal fun navLabelForTab(tabId: TabId): Int {
    return when (tabId) {
        TabId.Input, TabId.Top -> R.string.navigation_home
        TabId.Search -> R.string.common_search
        TabId.Play -> R.string.navigation_listen
        TabId.Faq -> R.string.common_faq
    }
}

private fun navIconForTab(tabId: TabId): ImageVector {
    return when (tabId) {
        TabId.Input, TabId.Top -> Icons.Outlined.Home
        TabId.Search -> Icons.Outlined.Search
        TabId.Play -> Icons.Outlined.AllInclusive
        TabId.Faq -> Icons.AutoMirrored.Outlined.HelpOutline
    }
}
