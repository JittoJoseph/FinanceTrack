package com.pennywiseai.tracker.utils

import com.pennywiseai.parser.core.FundsHold
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * A hold ([FundsHold]) lowers the balance a bank states without a transaction, and raises it again
 * when the bank lets it go, mostly without a word. Neither is missing money, so this tells which
 * part of a balance gap the holds explain, and from that, which holds are over.
 */
object BlockedMoney {
    /** Past this a hold the bank never mentioned again is taken as gone. */
    const val MAX_AGE_DAYS = 90L
    private const val MAX_COMBINED = 6

    data class Hold(val funds: FundsHold, val placedAt: LocalDateTime, val ended: Boolean = false)

    /** A stated balance against the one before it, stated at [since]: [delta] is what's unexplained. */
    data class Gap(val since: LocalDateTime, val at: LocalDateTime, val delta: BigDecimal)

    data class Result(
        /** What the holds did to the last gap: negative when money was blocked in it. */
        val effectOnLast: BigDecimal,
        /** Holds the stated balance is lower for, or that came after it. */
        val open: List<Hold>
    )

    /** Goes through an account's [gaps], oldest first. */
    fun replay(holds: List<Hold>, gaps: List<Gap>): Result {
        val open = holds.toMutableList()
        val unseen = mutableSetOf<Hold>()
        var effect = BigDecimal.ZERO
        for (gap in gaps) {
            effect = BigDecimal.ZERO
            // Blocked since the last stated balance: it can only have gone down for it. Blocked
            // before: that balance was already without it, so it can only have come back.
            val moves = open
                .filter { it.placedAt <= gap.at && it.placedAt > gap.at.minusDays(MAX_AGE_DAYS) }
                .takeLast(MAX_COMBINED)
                .map { it to if (it.placedAt > gap.since) it.funds.amount.negate() else it.funds.amount }
            val placed = moves.filter { it.second.signum() < 0 }.map { it.first }
            unseen += placed
            val best = subsets(moves).minByOrNull { set -> (gap.delta - set.sumOf { it.second }).abs() } ?: continue
            val moved = best.sumOf { it.second }
            // Only when they explain most of it: a hold of a similar size to a real gap doesn't hide it.
            if ((gap.delta - moved).abs() * BigDecimal(2) >= gap.delta.abs()) continue
            effect = moved
            unseen -= best.filter { it.second.signum() < 0 }.map { it.first }.toSet()
            open -= best.filter { it.second.signum() > 0 }.map { it.first }.toSet()
        }
        // The balance didn't go down for these: blocked and let go again before the bank stated it.
        return Result(effect, open - unseen)
    }

    private fun <T> subsets(items: List<T>): List<List<T>> =
        (1 until (1 shl items.size)).map { bits -> items.filterIndexed { i, _ -> bits shr i and 1 == 1 } }
}
