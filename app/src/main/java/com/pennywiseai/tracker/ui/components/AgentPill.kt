package com.pennywiseai.tracker.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.pennywiseai.tracker.R
import com.pennywiseai.tracker.localbridge.AgentAccess
import com.pennywiseai.tracker.ui.theme.Dimensions
import com.pennywiseai.tracker.ui.theme.Spacing

/** The running agent session, floating over whatever page is open. Opens the AI agent page. */
@Composable
fun AgentPill(state: AgentAccess.State, visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = visible && state.listening,
        enter = fadeIn() + scaleIn(initialScale = 0.8f),
        exit = fadeOut() + scaleOut(targetScale = 0.8f),
        modifier = modifier
    ) {
        val asking = state.asking
        val client = state.client
        Surface(
            onClick = onClick,
            shape = MaterialTheme.shapes.extraLarge,
            color = if (asking != null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (asking != null) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            shadowElevation = Dimensions.Elevation.fab
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = Dimensions.Component.minTouchTarget)
                    .padding(start = Spacing.smd, end = Spacing.md)
                    .animateContentSize(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AgentOrb(
                    activity = if (state.working != null || asking != null) 1f else 0.2f,
                    modifier = Modifier.size(Dimensions.Icon.inline)
                )
                Text(
                    text = when {
                        client != null -> state.working?.title ?: client.name
                        asking != null -> stringResource(R.string.agent_ask_title, asking.name)
                        else -> stringResource(R.string.agent_waiting_title)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = Dimensions.Component.minTouchTarget * 4)
                )
            }
        }
    }
}
