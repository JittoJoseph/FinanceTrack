package com.pennywiseai.tracker.presentation.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pennywiseai.tracker.R
import com.pennywiseai.tracker.data.update.AppRelease
import com.pennywiseai.tracker.data.update.UpdateState
import com.pennywiseai.tracker.ui.theme.bento

/** "Update available · 2.26.0 [Update]", then its download progress, as one ink block. */
@Composable
fun UpdateCard(state: UpdateState, onUpdate: (AppRelease) -> Unit, modifier: Modifier = Modifier) {
    val release = when (state) {
        is UpdateState.Available -> state.release
        is UpdateState.Downloading -> state.release
        is UpdateState.Installing -> state.release
        is UpdateState.Failed -> state.release
        UpdateState.None -> return
    }
    val block = bento().ink
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(block.container)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = block.content, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.update_available_title, release.version),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = block.content,
                maxLines = 1,
            )
            if (state is UpdateState.Downloading) {
                LinearProgressIndicator(
                    progress = { state.progress },
                    color = block.content,
                    trackColor = block.track,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        }
        AnimatedContent(
            targetState = state::class,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "updateAction",
        ) { kind ->
            when (kind) {
                UpdateState.Downloading::class -> Text(
                    stringResource(R.string.update_downloading, ((state as? UpdateState.Downloading)?.progress?.times(100))?.toInt() ?: 0),
                    style = MaterialTheme.typography.labelLarge,
                    color = block.muted,
                )
                UpdateState.Installing::class -> Text(
                    stringResource(R.string.update_installing),
                    style = MaterialTheme.typography.labelLarge,
                    color = block.muted,
                )
                else -> Button(
                    onClick = { onUpdate(release) },
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.buttonColors(containerColor = block.content, contentColor = block.container),
                ) {
                    Text(stringResource(if (state is UpdateState.Failed) R.string.update_retry else R.string.update_action))
                }
            }
        }
    }
}
