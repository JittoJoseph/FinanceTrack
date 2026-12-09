package com.pennywiseai.tracker.utils

import com.pennywiseai.tracker.data.database.entity.BudgetImpactType
import com.pennywiseai.tracker.data.database.entity.TransactionEntity
import com.pennywiseai.tracker.data.database.entity.TransactionType
import java.math.BigDecimal
import java.time.LocalDate

/**
 * How every spend figure nets refunds (INCOME + DEDUCT_SPENT): a refund comes off the
 * category it was booked against and never takes that category below zero. Money in
 * marked as a refund for a category with no spend in the period, such as a payee filed
 * under "Family" sending money in, can't cancel spending in other categories.
 *
 * Rows must already be one currency's, or [amountOf] must put them in one; callers
 * apply [forTotals] first where they need it. [parentOf] rolls a sub-category into its
 * parent, so a refund booked against the parent nets a child's spend.
 */
object SpendNetting {

    fun isRefund(tx: TransactionEntity): Boolean =
        tx.transactionType == TransactionType.INCOME && tx.budgetImpactType == BudgetImpactType.DEDUCT_SPENT

    @PublishedApi
    internal fun key(name: String?, parentOf: Map<String, String>): String =
        (name?.takeIf { it.isNotBlank() } ?: "Others").let { parentOf[it] ?: it }

    /** The category a row's spend, or its refund, belongs to; null when it's neither. */
    @PublishedApi
    internal fun bucketOf(tx: TransactionEntity, isSpend: Boolean, parentOf: Map<String, String>): Pair<Boolean, String>? = when {
        isSpend -> true to key(tx.category, parentOf)
        isRefund(tx) -> false to key(tx.budgetCategory?.takeIf { it.isNotBlank() } ?: tx.category, parentOf)
        else -> null
    }

    /** Spending over [rows] net of refunds. [isSpend] picks the rows that count as spend. */
    inline fun netSpend(
        rows: Iterable<TransactionEntity>,
        isSpend: (TransactionEntity) -> Boolean,
        parentOf: Map<String, String> = emptyMap(),
        amountOf: (TransactionEntity) -> BigDecimal? = { it.amount },
    ): BigDecimal {
        val tally = Tally()
        for (tx in rows) {
            val (spend, key) = bucketOf(tx, isSpend(tx), parentOf) ?: continue
            tally.add(spend, key, amountOf(tx) ?: continue)
        }
        return tally.net()
    }

    /**
     * The running net spend at the end of each of [days] (oldest first), counting the
     * rows dated on or before it: a chart that ends where [netSpend] does.
     */
    inline fun cumulativeNetSpend(
        rows: Iterable<TransactionEntity>,
        days: List<LocalDate>,
        isSpend: (TransactionEntity) -> Boolean,
        parentOf: Map<String, String> = emptyMap(),
        amountOf: (TransactionEntity) -> BigDecimal? = { it.amount },
    ): List<BigDecimal> {
        if (days.isEmpty()) return emptyList()
        val tally = Tally()
        val sorted = rows.sortedBy { it.dateTime }
        var next = 0
        val out = ArrayList<BigDecimal>(days.size)
        for (day in days) {
            // Rows before the first day count toward it.
            while (next < sorted.size && !sorted[next].dateTime.toLocalDate().isAfter(day)) {
                val tx = sorted[next++]
                val (spend, key) = bucketOf(tx, isSpend(tx), parentOf) ?: continue
                tally.add(spend, key, amountOf(tx) ?: continue)
            }
            out += tally.net()
        }
        return out
    }

    class Tally {
        private val spent = HashMap<String, BigDecimal>()
        private val refunded = HashMap<String, BigDecimal>()

        fun add(spend: Boolean, category: String, amount: BigDecimal) {
            val bucket = if (spend) spent else refunded
            bucket[category] = (bucket[category] ?: BigDecimal.ZERO) + amount
        }

        fun net(): BigDecimal = spent.entries.fold(BigDecimal.ZERO) { acc, (category, amount) ->
            acc + (amount - (refunded[category] ?: BigDecimal.ZERO)).coerceAtLeast(BigDecimal.ZERO)
        }
    }
}
