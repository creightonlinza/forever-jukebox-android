package com.foreverjukebox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foreverjukebox.app.BuildConfig
import com.foreverjukebox.app.R

@Composable
fun FaqPanel() {
    var expandedSectionIndex by rememberSaveable { mutableIntStateOf(0) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(
            modifier = Modifier
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.common_faq), style = MaterialTheme.typography.labelLarge)
            SocialLinksSection()
            FaqAccordionSection(
                title = stringResource(R.string.faq_what_title),
                expanded = expandedSectionIndex == 0,
                onToggle = { expandedSectionIndex = expandedSectionIndex.nextAccordionIndex(0) }
            ) {
                FaqHtmlText(
                    stringResource(R.string.faq_what_body, INFINITE_JUKEBOX_URL, AUTOCANONIZER_URL, CREIGHTON_URL)
                )
                if (BuildConfig.SERVER_MODE_AVAILABLE) {
                    FaqText(stringResource(R.string.faq_what_full_build))
                }
            }

            FaqAccordionSection(
                title = stringResource(R.string.faq_how_title),
                expanded = expandedSectionIndex == 1,
                onToggle = { expandedSectionIndex = expandedSectionIndex.nextAccordionIndex(1) }
            ) {
                FaqText(stringResource(R.string.faq_how_engine_body))
                FaqHtmlText(stringResource(R.string.faq_source_repo_body, GITHUB_PROJECT_URL))
            }

            FaqAccordionSection(
                title = stringResource(R.string.faq_tune_title),
                expanded = expandedSectionIndex == 2,
                onToggle = { expandedSectionIndex = expandedSectionIndex.nextAccordionIndex(2) }
            ) {
                BulletListItem(stringResource(R.string.faq_tune_open))
                BulletListItem(stringResource(R.string.faq_tune_lower_threshold))
                BulletListItem(stringResource(R.string.faq_tune_probability))
                BulletListItem(stringResource(R.string.faq_tune_branch_types))
            }

            FaqAccordionSection(
                title = stringResource(R.string.faq_loading_title),
                expanded = expandedSectionIndex == 3,
                onToggle = { expandedSectionIndex = expandedSectionIndex.nextAccordionIndex(3) }
            ) {
                BulletListItem(stringResource(R.string.faq_loading_analyze))
                BulletListItem(stringResource(R.string.faq_loading_decode))
                BulletListItem(stringResource(R.string.faq_loading_screen_on))
            }

            FaqAccordionSection(
                title = stringResource(R.string.faq_playlists_title),
                expanded = expandedSectionIndex == 4,
                onToggle = { expandedSectionIndex = expandedSectionIndex.nextAccordionIndex(4) }
            ) {
                BulletListItem(stringResource(R.string.faq_playlists_intro))
                BulletListItem(stringResource(R.string.faq_playlists_add))
                BulletListItem(stringResource(R.string.faq_playlists_manage))
            }

            if (BuildConfig.SERVER_MODE_AVAILABLE) {
                FaqAccordionSection(
                    title = stringResource(R.string.faq_favorites_title),
                    expanded = expandedSectionIndex == 5,
                    onToggle = { expandedSectionIndex = expandedSectionIndex.nextAccordionIndex(5) }
                ) {
                    BulletListItem(stringResource(R.string.faq_favorites_star))
                    BulletListItem(stringResource(R.string.faq_favorites_sync))
                    BulletListItem(stringResource(R.string.faq_favorites_tuning_saved))
                    BulletListItem(stringResource(R.string.faq_favorites_reset_tuning))
                }
            }

            FaqAccordionSection(
                title = stringResource(R.string.faq_licenses_title),
                expanded = expandedSectionIndex == 6,
                onToggle = { expandedSectionIndex = expandedSectionIndex.nextAccordionIndex(6) }
            ) {
                FaqHtmlText(stringResource(R.string.faq_licenses_intro, AGPL_LICENSE_URL, GITHUB_PROJECT_URL))
                FaqText(stringResource(R.string.faq_licenses_components))
                BulletListItem(stringResource(R.string.faq_license_essentia))
                BulletListItem(stringResource(R.string.faq_license_madmom))
                BulletListItem(stringResource(R.string.faq_license_speexdsp))
                BulletListItem(stringResource(R.string.faq_license_apache))
                FaqHtmlText(stringResource(R.string.faq_licenses_notice, THIRD_PARTY_LICENSES_URL))
            }
        }
    }
}
