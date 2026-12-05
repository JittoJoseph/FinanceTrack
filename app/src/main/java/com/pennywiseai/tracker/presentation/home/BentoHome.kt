package com.pennywiseai.tracker.presentation.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pennywiseai.tracker.R
import com.pennywiseai.tracker.data.database.entity.AccountBalanceEntity
import com.pennywiseai.tracker.data.database.entity.BudgetGroupType
import com.pennywiseai.tracker.data.database.entity.SubscriptionEntity
import com.pennywiseai.tracker.ui.icons.CategoryMapping
import com.pennywiseai.tracker.ui.icons.categoryLabel
import com.pennywiseai.tracker.ui.theme.BentoBlock
import com.pennywiseai.tracker.ui.theme.PennyWiseText
import com.pennywiseai.tracker.ui.theme.Spacing
import com.pennywiseai.tracker.ui.theme.bento
import com.pennywiseai.tracker.utils.CurrencyFormatter
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/*
 * The Bento home: one grid of fixed-size blocks, each answering one question, with
 * what you've spent first. Every block keeps its size from the first frame (a
 * placeholder fills it while data loads), and every change inside one — a figure, a
 * ring, a bar — animates in place, so nothing on the screen jumps.
 */

/** Fixed heights, so a block never resizes when its data arrives or changes. */
private object BentoSize {
    val hero = 228.dp
    val half = 156.dp
    val small = 124.dp
    val categoryRow = 40.dp
    val bills = 100.dp
    val gap = 10.dp
    const val CATEGORY_ROWS = 4
}

/**
 * The figure eases from its old value to the new one (no bounce: money doesn't
 * overshoot), drawn with tabular digits so its width barely moves while it counts.
 */
@Composable
fun AnimatedMoney(
    amount: BigDecimal,
    currency: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    var from by remember { mutableStateOf(amount) }
    var to by remember { mutableStateOf(amount) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(amount) {
        if (amount.compareTo(to) != 0) {
            from = from + (to - from).multiply(BigDecimal(progress.value.toDouble()))
            to = amount
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 700, easing = FastOutSlowInEasing))
        }
    }
    val shown = (from + (to - from).multiply(BigDecimal(progress.value.toDouble()))).setScale(2, RoundingMode.HALF_UP)
    Text(
        text = CurrencyFormatter.formatCurrency(shown, currency),
        style = style,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** A block: one colour, one question, a fixed height; tappable when it leads somewhere. */
@Composable
private fun Block(
    block: BentoBlock,
    height: Dp,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(block.container)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp),
        content = content,
    )
}

/** A soft bar standing in for a figure while it loads: same footprint, so nothing moves when it lands. */
@Composable
private fun Placeholder(block: BentoBlock, width: Dp, height: Dp, modifier: Modifier = Modifier) {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.45f, targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulseAlpha",
    )
    Box(
        modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(8.dp))
            .background(block.track.copy(alpha = pulse))
    )
}

/** Swaps a placeholder for content (or one value for another) with a crossfade in the same box. */
@Composable
private fun <T> Swap(target: T, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = target,
        transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
        contentAlignment = Alignment.TopStart,
        modifier = modifier,
        label = "swap",
    ) { content(it) }
}

@Composable
private fun Label(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun Supporting(text: String, color: Color, modifier: Modifier = Modifier, maxLines: Int = 1) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * The home grid. [ready] is false until the month's figures are in: every block shows
 * its placeholder at full size until then.
 */
@Composable
fun BentoHomeGrid(
    state: HomeUiState,
    safeToSpend: SafeToSpendUi?,
    cycle: Pair<LocalDate, LocalDate>,
    ready: Boolean,
    onToggleAmounts: () -> Unit,
    onOpenSpending: () -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenCard: (AccountBalanceEntity) -> Unit,
    onOpenSafeToSpend: () -> Unit,
    onOpenLoans: () -> Unit,
    onOpenCategory: (String) -> Unit,
    onOpenBills: () -> Unit,
    onOpenAnalytics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = bento()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(BentoSize.gap)) {
        SpentHero(state, cycle, ready, palette.lilac, onOpenSpending)
        Row(horizontalArrangement = Arrangement.spacedBy(BentoSize.gap)) {
            BudgetBlock(state, ready, palette.butter, onOpenBudgets, Modifier.weight(1f))
            AccountsBlock(state, ready, palette.ink, onOpenAccounts, onToggleAmounts, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(BentoSize.gap)) {
            TodayBlock(state, ready, palette.mint, onOpenSpending, Modifier.weight(1f))
            val cards = state.creditCards
            if (cards.isNotEmpty()) {
                CardBlock(cards, ready, palette.peach, onOpenCard, Modifier.weight(1f))
            } else {
                SafeToSpendBlock(safeToSpend, ready, palette.peach, onOpenSafeToSpend, Modifier.weight(1f))
            }
        }
        CategoriesBlock(state, ready, onOpenCategory, onOpenAnalytics)
        BillsStrip(state.upcomingSubscriptions, ready, palette.sky, onOpenBills)
    }
}

// ─── Spent this month (the hero) ─────────────────────────────────────────────

@Composable
private fun SpentHero(
    state: HomeUiState,
    cycle: Pair<LocalDate, LocalDate>,
    ready: Boolean,
    block: BentoBlock,
    onOpen: () -> Unit,
) {
    val monthName = cycle.first.format(DateTimeFormatter.ofPattern("MMMM"))
    Block(block, BentoSize.hero, Modifier.fillMaxWidth(), RoundedCornerShape(32.dp), onClick = onOpen) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(stringResource(R.string.bento_spent_in, monthName), block.muted, Modifier.weight(1f))
                // Card spend is outside "spent" (it's paid when the bill is), but it's
                // money out this month: shown beside it rather than in a card of its own.
                val onCards = state.currentMonthCreditCard
                if (ready && !state.countCreditCardAsExpense && onCards.signum() > 0) {
                    Supporting(
                        stringResource(R.string.bento_on_cards, CurrencyFormatter.formatCurrency(onCards.setScale(0, RoundingMode.HALF_UP), state.selectedCurrency)),
                        block.content,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Swap(ready, Modifier.fillMaxWidth().height(52.dp)) { isReady ->
                if (isReady) {
                    AnimatedMoney(
                        amount = state.currentMonthExpenses,
                        currency = state.selectedCurrency,
                        style = PennyWiseText.heroAmount,
                        color = block.content,
                    )
                } else {
                    Placeholder(block, 180.dp, 40.dp, Modifier.padding(top = 6.dp))
                }
            }
            Swap(ready to state.monthlyChangePercent, Modifier.fillMaxWidth().height(22.dp)) { (isReady, pct) ->
                if (isReady) {
                    Supporting(
                        text = when {
                            pct == null -> stringResource(R.string.bento_vs_last_none)
                            pct < 0 -> stringResource(R.string.bento_vs_last_less, -pct)
                            pct > 0 -> stringResource(R.string.bento_vs_last_more, pct)
                            else -> stringResource(R.string.bento_vs_last_same)
                        },
                        color = block.muted,
                    )
                } else Placeholder(block, 200.dp, 14.dp, Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.weight(1f))
            SpendingTrend(
                current = state.spendingHistory,
                lastMonth = state.lastMonthSpendingHistory,
                cycleDays = (ChronoUnit.DAYS.between(cycle.first, cycle.second) + 1).toInt().coerceAtLeast(28),
                block = block,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Supporting(
                    stringResource(
                        R.string.bento_spent_range,
                        cycle.first.format(DateTimeFormatter.ofPattern("d MMM")),
                        cycle.second.format(DateTimeFormatter.ofPattern("d MMM")),
                    ),
                    block.muted,
                    Modifier.weight(1f),
                )
                Row(Modifier.padding(top = 7.dp, end = 6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(3) { Box(Modifier.size(width = 4.dp, height = 2.dp).background(block.muted)) }
                }
                Supporting(stringResource(R.string.bento_last_month_legend), block.muted)
            }
        }
    }
}

/**
 * This month's running total against last month's at the same point, across the
 * whole cycle. The line draws itself in once, then eases to new shapes.
 */
@Composable
private fun SpendingTrend(
    current: List<BigDecimal>,
    lastMonth: List<BigDecimal>,
    cycleDays: Int,
    block: BentoBlock,
    modifier: Modifier = Modifier,
) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(current.isNotEmpty()) {
        if (current.isNotEmpty()) reveal.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
    }
    val top = (current + lastMonth).maxOfOrNull { it.toFloat() }?.takeIf { it > 0f } ?: 1f
    Canvas(modifier) {
        val stepX = size.width / (cycleDays - 1).coerceAtLeast(1)
        fun path(values: List<BigDecimal>, fraction: Float): Path {
            val p = Path()
            val count = ((values.size * fraction).toInt()).coerceAtMost(values.size)
            for (i in 0 until count) {
                val x = i * stepX
                val y = size.height - (values[i].toFloat() / top) * (size.height - 4.dp.toPx()) - 2.dp.toPx()
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            return p
        }
        if (lastMonth.size > 1) {
            drawPath(
                path(lastMonth, 1f),
                color = block.muted,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))),
            )
        }
        drawLine(block.track, Offset(0f, size.height - 1.dp.toPx()), Offset(size.width, size.height - 1.dp.toPx()), strokeWidth = 2.dp.toPx())
        if (current.size > 1) {
            drawPath(
                path(current, reveal.value),
                color = block.content,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

// ─── Budget ──────────────────────────────────────────────────────────────────

@Composable
private fun BudgetBlock(state: HomeUiState, ready: Boolean, block: BentoBlock, onOpen: () -> Unit, modifier: Modifier) {
    val budget = state.budgetSummary?.groups?.firstOrNull { it.group.budget.groupType == BudgetGroupType.LIMIT }
    Block(block, BentoSize.half, modifier, onClick = onOpen) {
        Swap(if (!ready) 0 else if (budget == null) 1 else 2, Modifier.fillMaxSize()) { mode ->
            when (mode) {
                0 -> Column { Placeholder(block, 56.dp, 56.dp); Spacer(Modifier.height(12.dp)); Placeholder(block, 100.dp, 14.dp) }
                1 -> Column(Modifier.fillMaxSize()) {
                    Label(stringResource(R.string.bento_budget_none_title), block.content)
                    Spacer(Modifier.weight(1f))
                    Text(
                        stringResource(R.string.bento_budget_none_action),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = block.content,
                    )
                }
                else -> {
                    val b = budget ?: return@Swap
                    val fraction = if (b.totalBudget.signum() > 0) (b.totalActual.toFloat() / b.totalBudget.toFloat()) else 0f
                    val currency = b.group.budget.currency
                    Column(Modifier.fillMaxSize()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Ring(fraction, block, Modifier.size(52.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "${(fraction * 100).toInt()}%",
                                style = PennyWiseText.amountLarge,
                                color = block.content,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Supporting(
                            stringResource(R.string.bento_budget_used, CurrencyFormatter.formatCurrency(b.totalBudget, currency)),
                            block.muted,
                        )
                        Supporting(
                            if (b.remaining.signum() >= 0) {
                                stringResource(
                                    R.string.bento_budget_left,
                                    CurrencyFormatter.formatCurrency(b.remaining.setScale(0, RoundingMode.DOWN), currency),
                                    CurrencyFormatter.formatCurrency(b.dailyAllowance.setScale(0, RoundingMode.DOWN), currency),
                                )
                            } else {
                                stringResource(R.string.bento_budget_over, CurrencyFormatter.formatCurrency(b.remaining.negate(), currency))
                            },
                            block.content,
                        )
                    }
                }
            }
        }
    }
}

/** A progress ring that sweeps to [fraction] (capped visually at a full turn). */
@Composable
private fun Ring(fraction: Float, block: BentoBlock, modifier: Modifier) {
    val sweep by animateFloatAsState(
        fraction.coerceIn(0f, 1f),
        MaterialTheme.motionScheme.slowEffectsSpec(),
        label = "ring",
    )
    Canvas(modifier) {
        val stroke = 7.dp.toPx()
        drawArc(block.track, 0f, 360f, useCenter = false, style = Stroke(stroke))
        drawArc(block.content, -90f, 360f * sweep, useCenter = false, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

// ─── Accounts ────────────────────────────────────────────────────────────────

@Composable
private fun AccountsBlock(
    state: HomeUiState,
    ready: Boolean,
    block: BentoBlock,
    onOpen: () -> Unit,
    onToggleHidden: () -> Unit,
    modifier: Modifier,
) {
    Block(block, BentoSize.half, modifier, onClick = onOpen) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(stringResource(R.string.bento_accounts), block.muted, Modifier.weight(1f))
                IconButton(onClick = onToggleHidden, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = if (state.isBalanceHidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = stringResource(if (state.isBalanceHidden) R.string.bento_show_amounts else R.string.bento_hide_amounts),
                        tint = block.muted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Swap(ready && state.isBalanceReady, Modifier.fillMaxWidth().height(32.dp)) { isReady ->
                if (isReady) {
                    if (state.isBalanceHidden) {
                        Text("••••", style = PennyWiseText.amountLarge, color = block.content)
                    } else {
                        AnimatedMoney(state.totalBalance.setScale(0, RoundingMode.DOWN), state.selectedCurrency, PennyWiseText.amountLarge, block.content)
                    }
                } else Placeholder(block, 110.dp, 26.dp)
            }
            Spacer(Modifier.weight(1f))
            val top = state.accountBalances.sortedByDescending { it.balance }.take(2)
            if (top.isEmpty() && ready) {
                Supporting(stringResource(R.string.bento_accounts_none), block.muted)
            }
            top.forEach { a ->
                Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Supporting("${shortBank(a.bankName)} ••${a.accountLast4.takeLast(4)}", block.muted, Modifier.weight(1f))
                    Supporting(
                        if (state.isBalanceHidden) "••••" else CurrencyFormatter.formatCurrency(a.balance.setScale(0, RoundingMode.DOWN), a.currency),
                        block.content,
                    )
                }
            }
        }
    }
}

/** "State Bank of India" → "SBI", "Axis Bank" → "Axis": short enough for a block row. */
internal fun shortBank(name: String): String {
    val all = name.split(' ').filter { it.isNotBlank() }
    val words = all.filter { it.lowercase() !in setOf("bank", "ltd", "limited") }
    return when {
        words.isEmpty() -> name
        // A name with a connector reads as its initials: State Bank of India → SBI.
        all.any { it in setOf("of", "and", "&") } -> all.filter { it.first().isUpperCase() }.joinToString("") { it.first().toString() }.ifEmpty { words.first() }
        else -> words.first()
    }
}

// ─── Today ───────────────────────────────────────────────────────────────────

/**
 * What today has cost against the month's daily average so far: the one figure that
 * changes your next decision. Read from the running total Home already has.
 */
@Composable
private fun TodayBlock(state: HomeUiState, ready: Boolean, block: BentoBlock, onOpen: () -> Unit, modifier: Modifier) {
    val history = state.spendingHistory
    val today = when (history.size) {
        0 -> BigDecimal.ZERO
        1 -> history[0]
        else -> (history[history.size - 1] - history[history.size - 2]).max(BigDecimal.ZERO)
    }
    val average = if (history.isNotEmpty()) {
        state.currentMonthExpenses.divide(BigDecimal(history.size), 0, RoundingMode.HALF_UP)
    } else BigDecimal.ZERO
    Block(block, BentoSize.small, modifier, onClick = onOpen) {
        Column(Modifier.fillMaxSize()) {
            Label(stringResource(R.string.bento_today), block.muted)
            Spacer(Modifier.weight(1f))
            Swap(ready, Modifier.fillMaxWidth().height(48.dp)) { isReady ->
                if (!isReady) Placeholder(block, 90.dp, 24.dp) else Column {
                    AnimatedMoney(today.setScale(0, RoundingMode.HALF_UP), state.selectedCurrency, PennyWiseText.amountLarge, block.content)
                    Supporting(
                        stringResource(R.string.bento_today_average, CurrencyFormatter.formatCurrency(average, state.selectedCurrency)),
                        block.muted,
                    )
                }
            }
        }
    }
}

// ─── Credit card (or Safe to spend when there's no card) ─────────────────────

@Composable
private fun CardBlock(
    cards: List<AccountBalanceEntity>,
    ready: Boolean,
    block: BentoBlock,
    onOpen: (AccountBalanceEntity) -> Unit,
    modifier: Modifier,
) {
    // The card with the most to pay leads; amounts in different currencies are never added.
    val lead = cards.maxByOrNull { it.balance } ?: return
    val limit = lead.creditLimit
    val used = if (limit != null && limit.signum() > 0) (lead.balance.toFloat() / limit.toFloat()) else null
    Block(block, BentoSize.small, modifier, onClick = { onOpen(lead) }) {
        Column(Modifier.fillMaxSize()) {
            Label(stringResource(R.string.bento_card_due), block.muted)
            Spacer(Modifier.weight(1f))
            Swap(ready, Modifier.fillMaxWidth().height(48.dp)) { isReady ->
                if (!isReady) Placeholder(block, 90.dp, 24.dp) else Column {
                    AnimatedMoney(lead.balance.max(BigDecimal.ZERO), lead.currency, PennyWiseText.amountLarge, block.content)
                    Supporting(
                        used?.let { stringResource(R.string.bento_card_used, (it * 100).toInt()) }
                            ?: "${shortBank(lead.bankName)} ••${lead.accountLast4.takeLast(4)}",
                        block.muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun SafeToSpendBlock(safe: SafeToSpendUi?, ready: Boolean, block: BentoBlock, onOpen: () -> Unit, modifier: Modifier) {
    Block(block, BentoSize.small, modifier, onClick = onOpen) {
        Column(Modifier.fillMaxSize()) {
            Label(stringResource(R.string.bento_safe_to_spend), block.muted)
            Spacer(Modifier.weight(1f))
            Swap(ready && safe != null, Modifier.fillMaxWidth().height(48.dp)) { isReady ->
                val s = safe?.primary
                if (!isReady || s == null) Placeholder(block, 90.dp, 24.dp) else Column {
                    AnimatedMoney(s.amount.max(BigDecimal.ZERO), s.currency, PennyWiseText.amountLarge, block.content)
                    s.perDay?.let { Supporting(stringResource(R.string.bento_safe_per_day, CurrencyFormatter.formatCurrency(it, s.currency), s.days), block.muted) }
                }
            }
        }
    }
}

// ─── Where it went (categories) ──────────────────────────────────────────────

@Composable
private fun CategoriesBlock(state: HomeUiState, ready: Boolean, onOpenCategory: (String) -> Unit, onOpenAnalytics: () -> Unit) {
    val surface = BentoBlock(
        container = MaterialTheme.colorScheme.surfaceContainerLow,
        content = MaterialTheme.colorScheme.onSurface,
        muted = MaterialTheme.colorScheme.onSurfaceVariant,
        track = MaterialTheme.colorScheme.surfaceContainerHighest,
    )
    val all = state.topCategories
    // Three named rows and the rest summed, so the block is always the same four rows tall.
    val rows: List<Pair<String?, BigDecimal>> = when {
        all.size <= BentoSize.CATEGORY_ROWS -> all.map { it.category to it.amount }
        else -> all.take(BentoSize.CATEGORY_ROWS - 1).map { it.category to it.amount } +
            (null to all.drop(BentoSize.CATEGORY_ROWS - 1).fold(BigDecimal.ZERO) { s, c -> s + c.amount })
    }
    val biggest = rows.maxOfOrNull { it.second.toFloat() }?.takeIf { it > 0f } ?: 1f
    val height = 16.dp * 2 + 28.dp + BentoSize.categoryRow * BentoSize.CATEGORY_ROWS
    Block(surface, height, Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxSize()) {
            // The heading leads to Analytics (the full breakdown); each row to its category.
            Row(
                Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpenAnalytics),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label(stringResource(R.string.bento_where_it_went), surface.content, Modifier.weight(1f))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = surface.muted,
                    modifier = Modifier.size(20.dp),
                )
            }
            Swap(if (!ready) 0 else if (rows.isEmpty()) 1 else 2, Modifier.fillMaxSize()) { mode ->
                when (mode) {
                    0 -> Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 8.dp)) {
                        repeat(BentoSize.CATEGORY_ROWS) { Placeholder(surface, (240 - it * 40).dp, 16.dp) }
                    }
                    1 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Supporting(stringResource(R.string.bento_no_spending), surface.muted)
                    }
                    else -> Column {
                        rows.forEachIndexed { index, (category, amount) ->
                            CategoryRow(
                                name = category?.let { categoryLabel(it) } ?: stringResource(R.string.bento_other_categories),
                                // The category's own colour, as in Analytics and on its badges.
                                color = category?.let { CategoryMapping.colorFor(it) } ?: MaterialTheme.colorScheme.outline,
                                amount = amount,
                                currency = state.selectedCurrency,
                                fraction = amount.toFloat() / biggest,
                                surface = surface,
                                delayIndex = index,
                                onClick = category?.let { { onOpenCategory(it) } },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(
    name: String,
    color: Color,
    amount: BigDecimal,
    currency: String,
    fraction: Float,
    surface: BentoBlock,
    delayIndex: Int,
    onClick: (() -> Unit)?,
) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(fraction) {
        grow.animateTo(fraction.coerceIn(0f, 1f), tween(650, delayMillis = 60 * delayIndex, easing = FastOutSlowInEasing))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(BentoSize.categoryRow)
            .clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = surface.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(surface.track)) {
                Box(Modifier.fillMaxWidth(grow.value).height(4.dp).clip(CircleShape).background(color))
            }
        }
        Spacer(Modifier.width(12.dp))
        AnimatedMoney(amount.setScale(0, RoundingMode.HALF_UP), currency, PennyWiseText.amountRow, surface.content)
    }
}

// ─── Coming up (bills) ───────────────────────────────────────────────────────

@Composable
private fun BillsStrip(bills: List<SubscriptionEntity>, ready: Boolean, block: BentoBlock, onOpen: () -> Unit) {
    val today = LocalDate.now()
    val upcoming = bills.filter { it.nextPaymentDate != null }.sortedBy { it.nextPaymentDate }.take(3)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.bento_coming_up),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp),
        )
        Swap(if (!ready) 0 else if (upcoming.isEmpty()) 1 else 2) { mode ->
            Row(horizontalArrangement = Arrangement.spacedBy(BentoSize.gap), modifier = Modifier.fillMaxWidth()) {
                when (mode) {
                    0 -> repeat(3) { Block(block, BentoSize.bills, Modifier.weight(1f)) { Placeholder(block, 60.dp, 14.dp) } }
                    1 -> Block(block, BentoSize.bills, Modifier.weight(1f), onClick = onOpen) {
                        Supporting(stringResource(R.string.bento_no_bills), block.content, Modifier.align(Alignment.CenterStart))
                    }
                    else -> {
                        upcoming.forEach { bill ->
                            val due = bill.nextPaymentDate!!
                            Block(block, BentoSize.bills, Modifier.weight(1f), onClick = onOpen) {
                                Column(Modifier.fillMaxSize()) {
                                    // What the bill is (Rent & PG, Mess, Family), not who's paid.
                                    Supporting(
                                        bill.category?.takeIf { it.isNotBlank() && it != "Others" }?.let { categoryLabel(it) }
                                            ?: bill.merchantName,
                                        block.muted,
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        CurrencyFormatter.formatCurrency(bill.amount.setScale(0, RoundingMode.HALF_UP), bill.currency),
                                        style = PennyWiseText.amountMedium,
                                        color = block.content,
                                        maxLines = 1,
                                    )
                                    Supporting(
                                        when (ChronoUnit.DAYS.between(today, due)) {
                                            0L -> stringResource(R.string.bento_due_today)
                                            1L -> stringResource(R.string.bento_due_tomorrow)
                                            else -> due.format(DateTimeFormatter.ofPattern("d MMM"))
                                        },
                                        block.muted,
                                    )
                                }
                            }
                        }
                        // Keep three columns, so one or two bills don't stretch to the full width.
                        repeat(3 - upcoming.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}
