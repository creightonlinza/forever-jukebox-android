package com.foreverjukebox.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
    var expandedTitle by rememberSaveable { mutableIntStateOf(R.string.faq_how_title) }

    @Composable
    fun Section(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) = FaqAccordionSection(
        title = stringResource(title),
        expanded = expandedTitle == title,
        onToggle = { expandedTitle = if (expandedTitle == title) 0 else title },
        content = content
    )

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
            Section(R.string.faq_how_title) {
                FaqText(stringResource(R.string.faq_how_body))
                FaqText(stringResource(R.string.faq_how_analysis))
                FaqText(stringResource(R.string.faq_how_classic))
            }
            Section(R.string.faq_modes_title) {
                LabeledBullet(R.string.faq_modes_jukebox, R.string.playback_jukebox)
                LabeledBullet(R.string.faq_modes_autocanonizer, R.string.playback_autocanonizer)
                LabeledBullet(R.string.faq_modes_wub_machine, R.string.playback_wub_machine)
                BulletListItem(stringResource(R.string.faq_modes_switch))
            }
            Section(R.string.faq_tune_title) {
                LabeledBullet(R.string.faq_tune_open, R.string.playback_tune)
                LabeledBullet(R.string.faq_tune_threshold, R.string.tuning_similarity_threshold)
                LabeledBullet(R.string.faq_tune_min_jump, R.string.tuning_min_jump_distance)
                LabeledBullet(R.string.faq_tune_probability, R.string.tuning_probability, R.string.tuning_ramp_speed)
                LabeledBullet(R.string.faq_tune_only_reverse, R.string.tuning_only_reverse)
                LabeledBullet(R.string.faq_tune_remove_sequential, R.string.tuning_remove_sequential)
                LabeledBullet(R.string.faq_tune_highlight_anchor, R.string.tuning_highlight_anchor)
                LabeledBullet(R.string.faq_tune_highlight_upcoming, R.string.tuning_highlight_upcoming_jump)
                BulletListItem(stringResource(R.string.faq_tune_delete_branch))
                LabeledBullet(R.string.faq_tune_reset, R.string.common_reset)
                BulletListItem(stringResource(R.string.faq_tune_saved))
            }
            Section(R.string.faq_audio_modes_title) {
                LabeledBullet(R.string.faq_audio_modes_open, R.string.playback_tune, R.string.tuning_audio_mode)
                BulletListItem(stringResource(R.string.faq_audio_modes_nightcore))
                BulletListItem(stringResource(R.string.faq_audio_modes_slow))
                BulletListItem(stringResource(R.string.faq_audio_modes_eight_d))
                BulletListItem(stringResource(R.string.faq_audio_modes_tone))
                BulletListItem(stringResource(R.string.faq_audio_modes_beat))
            }
            Section(R.string.faq_playlists_title) {
                BulletListItem(stringResource(R.string.faq_playlists_add, MAX_PLAYLIST_TRACKS))
                BulletListItem(stringResource(R.string.faq_playlists_manage))
                BulletListItem(stringResource(R.string.faq_playlists_jukebox))
                LabeledBullet(R.string.faq_playlists_wub_machine, R.string.playback_loop_track)
                LabeledBullet(R.string.faq_playlists_autocanonizer, R.string.playback_finish_track)
                BulletListItem(stringResource(R.string.faq_playlists_saved))
            }
            if (BuildConfig.SERVER_MODE_AVAILABLE) {
                Section(R.string.faq_favorites_title) {
                    BulletListItem(stringResource(R.string.faq_favorites_star))
                    BulletListItem(stringResource(R.string.faq_favorites_changed))
                    BulletListItem(stringResource(R.string.faq_favorites_remove))
                    BulletListItem(stringResource(R.string.faq_favorites_sync))
                }
            }
            Section(R.string.faq_tools_title) {
                BulletListItem(stringResource(R.string.faq_tools_cast))
                BulletListItem(stringResource(R.string.faq_tools_export))
                LabeledBullet(R.string.faq_tools_sleep_timer, R.string.settings_sleep_timer)
            }
            Section(R.string.faq_loading_title) {
                BulletListItem(stringResource(R.string.faq_loading_analyze))
                BulletListItem(stringResource(R.string.faq_loading_decode))
                BulletListItem(stringResource(R.string.faq_loading_screen_on))
            }
            if (BuildConfig.SERVER_MODE_AVAILABLE) {
                Section(R.string.faq_server_title) {
                    BulletListItem(stringResource(R.string.faq_server_local))
                    BulletListItem(stringResource(R.string.faq_server_server))
                    BulletListItem(stringResource(R.string.faq_server_offline))
                    LabeledBullet(R.string.faq_server_switch, R.string.settings_app_mode)
                }
            }
            Section(R.string.faq_licenses_title) {
                FaqHtmlText(
                    stringResource(
                        R.string.faq_licenses_credits,
                        CREIGHTON_URL,
                        INFINITE_JUKEBOX_URL,
                        AUTOCANONIZER_URL,
                        WUB_MACHINE_URL
                    )
                )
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

/** A bullet that names controls by the controls' own label resources, so the names match the screen. */
@Composable
private fun LabeledBullet(@StringRes text: Int, @StringRes vararg labels: Int) =
    BulletListItem(UiText.Res(text, labels.map { UiText.Res(it) }).resolve())
