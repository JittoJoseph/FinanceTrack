package com.pennywiseai.tracker.ui.screens.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pennywiseai.tracker.R
import com.pennywiseai.tracker.localbridge.AgentAccess
import com.pennywiseai.tracker.localbridge.AgentEvent
import com.pennywiseai.tracker.localbridge.AgentPairing
import com.pennywiseai.tracker.ui.components.AgentOrb
import com.pennywiseai.tracker.ui.components.PennyWiseScaffold
import com.pennywiseai.tracker.ui.components.cards.ListItemPosition
import com.pennywiseai.tracker.ui.components.cards.SectionHeaderV2
import com.pennywiseai.tracker.ui.theme.Dimensions
import com.pennywiseai.tracker.ui.theme.Spacing
import com.pennywiseai.tracker.ui.theme.green_dark
import com.pennywiseai.tracker.ui.theme.green_light
import com.pennywiseai.tracker.ui.theme.orange_dark
import com.pennywiseai.tracker.ui.theme.orange_light
import com.pennywiseai.tracker.ui.theme.success
import com.pennywiseai.tracker.utils.CurrencyFormatter
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class AgentAccessViewModel @Inject constructor(val access: AgentAccess) : ViewModel()

// Motion values from beUI's agent components (https://beui.dev, MIT), as Compose springs of mass 1.
private val EaseOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private const val FADE_MS = 180
private fun <T> layoutSpring() = spring<T>(dampingRatio = 1f, stiffness = 600f)
private fun <T> swapSpring() = spring<T>(dampingRatio = 0.94f, stiffness = 836f)

private enum class Phase { IDLE, WAITING, ASKING, CONNECTED }

@Composable
fun AgentAccessScreen(onNavigateBack: () -> Unit, viewModel: AgentAccessViewModel = hiltViewModel()) {
    val access = viewModel.access
    val state by access.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var wrongNumber by remember { mutableStateOf(false) }

    LifecycleStartEffect(access) {
        access.setPageShown(true)
        onStopOrDispose { access.setPageShown(false) }
    }
    // The Stop button and requests come as notifications. A no still starts the session.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { access.open() }
    val start = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else access.open()
    }
    LaunchedEffect(state.asking?.id) { if (state.asking != null) wrongNumber = false }

    val phase = when {
        !state.listening -> Phase.IDLE
        state.client != null -> Phase.CONNECTED
        state.asking != null -> Phase.ASKING
        else -> Phase.WAITING
    }

    PennyWiseScaffold(
        title = stringResource(R.string.agent_access_title),
        navigationIcon = {
            IconButton(onClick = onNavigateBack, shapes = IconButtonDefaults.shapes()) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.settings_back))
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(Dimensions.Padding.content),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            item(key = "hero") {
                Hero(phase, state, wrongNumber, onStart = start, onStop = access::close) { number ->
                    val let = access.answer(number)
                    wrongNumber = number != null && !let
                }
            }
            if (phase == Phase.CONNECTED || state.events.isNotEmpty()) {
                if (state.events.isEmpty()) {
                    item(key = "empty") { Note(stringResource(R.string.agent_empty), Modifier.fillMaxWidth().padding(Spacing.lg), TextAlign.Center) }
                }
                items(state.events, key = { it.id }) { event ->
                    EventRow(
                        event,
                        Modifier.animateItem(
                            fadeInSpec = tween(FADE_MS, easing = EaseOut),
                            placementSpec = layoutSpring(),
                            fadeOutSpec = tween(FADE_MS, easing = EaseOut)
                        )
                    )
                }
            }
            item(key = "allow") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    SectionHeaderV2(title = stringResource(R.string.agent_allow_section))
                    SettingsGroup {
                        SettingsSwitchRow(
                            icon = Icons.Default.Edit,
                            iconBgColor = green_light,
                            iconTint = green_dark,
                            title = stringResource(R.string.agent_allow_edit),
                            subtitle = stringResource(R.string.agent_allow_edit_subtitle),
                            checked = state.canEdit,
                            onCheckedChange = access::setCanEdit,
                            position = ListItemPosition.Top
                        )
                        SettingsSwitchRow(
                            icon = Icons.Default.Sms,
                            iconBgColor = orange_light,
                            iconTint = orange_dark,
                            title = stringResource(R.string.agent_allow_messages),
                            subtitle = stringResource(R.string.agent_allow_messages_subtitle),
                            checked = state.canReadMessages,
                            onCheckedChange = access::setCanReadMessages,
                            position = ListItemPosition.Bottom
                        )
                    }
                    Note(stringResource(R.string.agent_privacy))
                }
            }
        }
    }
}

// --- The session card --------------------------------------------------------------------------

@Composable
private fun Hero(
    phase: Phase,
    state: AgentAccess.State,
    wrongNumber: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onAnswer: (Int?) -> Unit
) {
    val working = state.working
    val orbSize by animateDpAsState(
        if (phase == Phase.CONNECTED || phase == Phase.ASKING) Dimensions.Icon.extraLarge else Dimensions.Icon.extraLarge * 1.5f,
        layoutSpring(), label = "orbSize"
    )
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(Dimensions.Padding.dialog),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            AgentOrb(
                activity = when {
                    working != null -> 1f
                    phase == Phase.ASKING -> 0.6f
                    phase == Phase.WAITING -> 0.25f
                    else -> 0f
                },
                modifier = Modifier.size(orbSize)
            )
            AnimatedContent(
                targetState = phase,
                transitionSpec = {
                    (fadeIn(tween(FADE_MS, easing = EaseOut)) + slideInVertically(layoutSpring()) { it / 12 }) togetherWith
                        fadeOut(tween(120, easing = EaseOut)) using SizeTransform(clip = false) { _, _ -> layoutSpring() }
                },
                label = "phase"
            ) { shown ->
                Column(
                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    when (shown) {
                        Phase.IDLE -> Idle(state.failed, onStart)
                        Phase.WAITING -> Waiting(state.address, wrongNumber)
                        Phase.ASKING -> state.asking?.let { Asking(it, onAnswer) }
                        Phase.CONNECTED -> state.client?.let { Connected(it, working, state.events) }
                    }
                    if (shown == Phase.WAITING || shown == Phase.CONNECTED) {
                        FilledTonalButton(
                            onClick = onStop,
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm)
                        ) { Text(stringResource(R.string.agent_stop_session)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Idle(failed: Boolean, onStart: () -> Unit) {
    Heading(stringResource(R.string.agent_idle_title))
    Body(stringResource(R.string.agent_idle_body))
    if (failed) Text(stringResource(R.string.agent_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onStart, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm)) {
        Text(stringResource(R.string.agent_start))
    }
}

@Composable
private fun Waiting(address: String?, wrongNumber: Boolean) {
    if (address == null) {
        Heading(stringResource(R.string.agent_no_network))
        Body(stringResource(R.string.agent_waiting_network))
        return
    }
    ShimmerText(stringResource(R.string.agent_waiting_title), MaterialTheme.typography.titleMedium)
    if (wrongNumber) {
        Text(
            stringResource(R.string.agent_ask_wrong),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )
    }
    Body(stringResource(R.string.agent_waiting_body))
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        SelectionContainer {
            Text(
                stringResource(R.string.agent_waiting_say, address),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(Spacing.md)
            )
        }
    }
    Note(stringResource(R.string.agent_waiting_network), align = TextAlign.Center)
    Note(stringResource(R.string.agent_waiting_leave), align = TextAlign.Center)
}

@Composable
private fun Asking(request: AgentPairing.Request, onAnswer: (Int?) -> Unit) {
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(request.id) { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    Heading(stringResource(R.string.agent_ask_title, request.name))
    Body(stringResource(R.string.agent_ask_body))
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        request.options.forEach { number ->
            FilledTonalButton(
                onClick = { onAnswer(number) },
                shapes = ButtonDefaults.shapes(),
                contentPadding = PaddingValues(vertical = Spacing.md),
                modifier = Modifier.weight(1f)
            ) {
                Text(number.toString(), style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
    Note(stringResource(R.string.agent_ask_from, request.address), align = TextAlign.Center)
    TextButton(onClick = { onAnswer(null) }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.agent_ask_deny)) }
}

@Composable
private fun Connected(client: AgentPairing.Request, working: AgentEvent?, events: List<AgentEvent>) {
    Heading(client.name)
    // The status rolls up as the agent moves on.
    AnimatedContent(
        targetState = working?.let { eventTitle(it) },
        transitionSpec = {
            (fadeIn(tween(FADE_MS, easing = EaseOut)) + slideInVertically(tween(FADE_MS, easing = EaseOut)) { it / 3 }) togetherWith
                (fadeOut(tween(FADE_MS, easing = EaseOut)) + slideOutVertically(tween(FADE_MS, easing = EaseOut)) { -it / 3 })
        },
        label = "status"
    ) { now ->
        if (now != null) ShimmerText(now, MaterialTheme.typography.bodyMedium)
        else Body(stringResource(R.string.agent_connected_ready))
    }
    val done = events.filter { it.status == AgentEvent.Status.DONE }
    val lookups = done.count { it.kind == AgentEvent.Kind.READ }
    val changes = done.size - lookups
    if (done.isNotEmpty()) {
        Note(
            listOfNotNull(
                changes.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.agent_changes, it, it) },
                lookups.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.agent_lookups, it, it) }
            ).joinToString(" · "),
            align = TextAlign.Center
        )
    }
}

// --- The feed ------------------------------------------------------------------------------------

/** Lookups are a quiet line; anything that changed the user's data is a card. */
@Composable
private fun EventRow(event: AgentEvent, modifier: Modifier = Modifier) {
    val card = event.kind != AgentEvent.Kind.READ
    Surface(
        color = if (card) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = Dimensions.Component.minTouchTarget)
                .padding(horizontal = Spacing.md, vertical = if (card) Spacing.smd else Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.smd),
            verticalAlignment = if (card) Alignment.Top else Alignment.CenterVertically
        ) {
            Marker(event)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                    val title = eventTitle(event)
                    if (event.status == AgentEvent.Status.RUNNING) {
                        ShimmerText(title, MaterialTheme.typography.labelLarge)
                    } else {
                        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    if (!card) {
                        event.subject?.let {
                            Text(
                                it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                    }
                }
                if (card) CardDetail(event)
                event.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            event.count?.let { Text(it.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface) }
            val context = LocalContext.current
            Note(remember(event.at) { android.text.format.DateFormat.getTimeFormat(context).format(Date.from(event.at)) })
        }
    }
}

@Composable
private fun CardDetail(event: AgentEvent) {
    val struck = if (event.kind == AgentEvent.Kind.DELETE && event.status == AgentEvent.Status.DONE) TextDecoration.LineThrough else null
    if (event.subject != null || event.amount != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(
                event.subject.orEmpty(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
                textDecoration = struck, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            val amount = event.amount
            val currency = event.currency
            if (amount != null && currency != null) {
                Text(
                    CurrencyFormatter.formatCurrency(amount, currency), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface, textDecoration = struck, maxLines = 1
                )
            }
        }
    }
    event.changes.forEach { change ->
        fun shown(value: String) = when (change.field) {
            "amount" -> value.toBigDecimalOrNull()?.let { n -> event.currency?.let { CurrencyFormatter.formatCurrency(n, it) } } ?: value
            "date" -> value.replace('T', ' ').take(16)
            else -> value.ifEmpty { "–" }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            DiffPart(shown(change.from), old = change.field != "merchant" || event.tool == "edit_transaction", Modifier.weight(1f, fill = false))
            Icon(
                Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(Dimensions.Icon.small)
            )
            DiffPart(shown(change.to), old = false, Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun DiffPart(text: String, old: Boolean, modifier: Modifier) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = if (old) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    textDecoration = if (old) TextDecoration.LineThrough else null,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier
)

/** A spinner that turns into what was done. */
@Composable
private fun Marker(event: AgentEvent) {
    val tint by animateColorAsState(
        when {
            event.status == AgentEvent.Status.FAILED || event.kind == AgentEvent.Kind.DELETE -> MaterialTheme.colorScheme.error
            event.kind == AgentEvent.Kind.READ -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.success
        },
        label = "marker"
    )
    AnimatedContent(
        targetState = event.status,
        transitionSpec = {
            (fadeIn(swapSpring()) + scaleIn(swapSpring(), initialScale = 0.6f)) togetherWith
                (fadeOut(swapSpring()) + scaleOut(swapSpring(), targetScale = 0.6f))
        },
        contentAlignment = Alignment.Center,
        label = "marker"
    ) { status ->
        Box(Modifier.size(Dimensions.Icon.inline), contentAlignment = Alignment.Center) {
            if (status == AgentEvent.Status.RUNNING) {
                CircularProgressIndicator(Modifier.size(Dimensions.Icon.small), strokeWidth = Spacing.xxs)
            } else {
                Icon(
                    imageVector = if (status == AgentEvent.Status.FAILED) Icons.Default.PriorityHigh else event.kind.icon(),
                    contentDescription = if (status == AgentEvent.Status.FAILED) stringResource(R.string.agent_failed_label) else null,
                    tint = tint
                )
            }
        }
    }
}

private fun AgentEvent.Kind.icon(): ImageVector = when (this) {
    AgentEvent.Kind.READ -> Icons.Default.Search
    AgentEvent.Kind.ADD -> Icons.Default.Add
    AgentEvent.Kind.EDIT -> Icons.Default.Edit
    AgentEvent.Kind.DELETE -> Icons.Default.DeleteOutline
}

@Composable
private fun eventTitle(event: AgentEvent): String = when (event.tool) {
    "search_transactions" -> R.string.agent_did_search
    "spending_summary" -> R.string.agent_did_summary
    "list_accounts" -> R.string.agent_did_accounts
    "read_sms" -> R.string.agent_did_sms
    "add_transaction" -> R.string.agent_did_add
    "edit_transaction" -> R.string.agent_did_edit
    "delete_transaction" -> R.string.agent_did_delete
    "categorize_merchants" -> R.string.agent_did_sort
    "set_merchant_aliases" -> R.string.agent_did_rename
    "statement_preview" -> R.string.agent_did_preview
    "statement_import" -> R.string.agent_did_import
    "rescan_sms" -> R.string.agent_did_rescan
    else -> null
}?.takeIf { event.status == AgentEvent.Status.DONE }?.let { stringResource(it) } ?: event.title

// --- Text ----------------------------------------------------------------------------------------

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)

@Composable
private fun Body(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)

@Composable
private fun Note(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = align, modifier = modifier)

/** A band of light sweeping over the words while something is going on. */
@Composable
private fun ShimmerText(text: String, style: TextStyle) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val bright = MaterialTheme.colorScheme.primary
    val sweep by rememberInfiniteTransition(label = "shimmer").animateFloat(
        initialValue = -1f, targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "sweep"
    )
    val band = with(androidx.compose.ui.platform.LocalDensity.current) { Dimensions.Icon.extraLarge.toPx() }
    Text(
        text,
        style = style.copy(
            brush = Brush.linearGradient(
                0f to muted, 0.5f to bright, 1f to muted,
                start = Offset(band * 2 * sweep, 0f), end = Offset(band * 2 * sweep + band, band * 0.3f)
            )
        ),
        textAlign = TextAlign.Center,
        maxLines = 1
    )
}
