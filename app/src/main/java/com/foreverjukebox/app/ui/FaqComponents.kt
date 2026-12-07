package com.foreverjukebox.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.foreverjukebox.app.R

@Composable
internal fun FaqText(text: String) {
    FaqText(AnnotatedString(text))
}

@Composable
internal fun FaqHtmlText(html: String) {
    val linkStyle = SpanStyle(
        color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline
    )
    FaqText(AnnotatedString.fromHtml(html, linkStyles = TextLinkStyles(style = linkStyle)))
}

@Composable
private fun FaqText(text: AnnotatedString) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface
        )
    )
}

@Composable
internal fun FaqAccordionSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                fontWeight = FontWeight.Bold
            )
            Icon(
                imageVector = Icons.Filled.ArrowDropDown,
                contentDescription = stringResource(
                    if (expanded) R.string.faq_collapse_section else R.string.faq_expand_section,
                    title
                ),
                modifier = Modifier.rotate(if (expanded) 180f else 0f)
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content
            )
        }
        HorizontalDivider()
    }
}

@Composable
internal fun SocialLinksSection() {
    val uriHandler = LocalUriHandler.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SocialLinkButton(
                label = stringResource(R.string.faq_link_reddit),
                iconResId = R.drawable.ic_reddit,
                onClick = { uriHandler.openUri(REDDIT_COMMUNITY_URL) },
                modifier = Modifier.weight(1f)
            )
            SocialLinkButton(
                label = stringResource(R.string.faq_link_discord),
                iconResId = R.drawable.ic_discord,
                onClick = { uriHandler.openUri(DISCORD_SERVER_URL) },
                modifier = Modifier.weight(1f)
            )
            SocialLinkButton(
                label = stringResource(R.string.faq_link_github),
                iconResId = R.drawable.ic_github,
                onClick = { uriHandler.openUri(GITHUB_PROJECT_URL) },
                modifier = Modifier.weight(1f)
            )
        }
        HorizontalDivider()
    }
}

@Composable
private fun SocialLinkButton(
    label: String,
    iconResId: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        shape = SurfaceShape,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Icon(
            painter = painterResource(id = iconResId),
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

internal fun Int.nextAccordionIndex(index: Int): Int = if (this == index) -1 else index

@Composable
internal fun BulletListItem(text: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text("•")
        Text(
            text = text,
            modifier = Modifier
                .padding(start = 8.dp)
                .weight(1f)
        )
    }
}

internal const val INFINITE_JUKEBOX_URL =
    "https://musicmachinery.com/2012/11/12/the-infinite-jukebox/"
internal const val AUTOCANONIZER_URL =
    "https://musicmachinery.com/2014/03/18/how-the-autocanonizer-works/"
internal const val CREIGHTON_URL = "https://creighton.dev/"
private const val REDDIT_COMMUNITY_URL = "https://www.reddit.com/r/infinitejukebox/"
private const val DISCORD_SERVER_URL = "https://discord.com/invite/KWN5BfD"
internal const val GITHUB_PROJECT_URL = "https://github.com/creightonlinza/forever-jukebox-android/"
internal const val AGPL_LICENSE_URL =
    "https://github.com/creightonlinza/forever-jukebox-android/blob/main/LICENSE"
internal const val THIRD_PARTY_LICENSES_URL =
    "https://github.com/creightonlinza/forever-jukebox-android/blob/main/THIRD_PARTY_LICENSES.md"
