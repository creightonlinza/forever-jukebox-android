package com.foreverjukebox.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.foreverjukebox.app.R
import com.foreverjukebox.app.engine.Edge
import com.foreverjukebox.app.engine.isCustomAnchorEdge

/** What a tap on the visualization or the branch bar does to the selected branch. */
class BranchActions(
    val onSelect: (edgeId: Int?) -> Unit,
    val onStep: (step: Int) -> Unit,
    val onDelete: () -> Unit
)

/** Controls for the selected branch. The Surface keeps taps on the bar off the visualization under it. */
@Composable
internal fun BranchBar(edge: Edge, actions: BranchActions, buttonSize: Dp, modifier: Modifier = Modifier) {
    val from = formatCursorTime(edge.src.start)
    val to = formatCursorTime(edge.dest.start)
    val title = if (isCustomAnchorEdge(edge)) {
        stringResource(R.string.playback_custom_anchor)
    } else {
        stringResource(R.string.playback_branch_number, edge.id)
    }
    val description = stringResource(R.string.a11y_branch_times, from, to)
    Surface(
        modifier = modifier,
        shape = SurfaceShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SquareIconButton(onClick = { actions.onStep(-1) }, modifier = Modifier.size(buttonSize)) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.a11y_previous_branch)
                )
            }
            Column(
                modifier = Modifier.weight(1f, fill = false),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    // Keeps the number, which tells branches apart.
                    overflow = TextOverflow.MiddleEllipsis
                )
                Text(
                    text = stringResource(R.string.playback_branch_times, from, to),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { contentDescription = description }
                )
            }
            SquareIconButton(onClick = { actions.onStep(1) }, modifier = Modifier.size(buttonSize)) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.a11y_next_branch)
                )
            }
            SquareIconButton(onClick = actions.onDelete, modifier = Modifier.size(buttonSize)) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.a11y_delete_branch),
                    tint = LocalThemeTokens.current.danger,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
