package com.pennywiseai.tracker.utils

import com.pennywiseai.tracker.data.database.entity.BudgetImpactType
import com.pennywiseai.tracker.data.database.entity.TransactionEntity
import com.pennywiseai.tracker.data.database.entity.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

/** Made-up rows; the amounts are what matter. */
class SpendNettingTest {

    private var counter = 0L
    private val start = LocalDate.of(2026, 12, 1)

    private fun row(
        amount: String,
        category: String,
        day: Int,
        type: TransactionType = TransactionType.EXPENSE,
        refundOf: String? = null,
    ) = TransactionEntity(
        id = ++counter,
        amount = BigDecimal(amount),
        merchantName = "Sample $counter",
        category = category,
        transactionType = type,
        dateTime = start.plusDays(day - 1L).atTime(12, 0),
        transactionHash = "synthetic-$counter",
        budgetCategory = refundOf,
        budgetImpactType = if (refundOf != null) BudgetImpactType.DEDUCT_SPENT else null,
    )

    private val isExpense: (TransactionEntity) -> Boolean = { it.transactionType == TransactionType.EXPENSE }

    private fun assertMoney(expected: String, actual: BigDecimal) = assertEquals(0, BigDecimal(expected).compareTo(actual))

    @Test
    fun `a refund in a category with no spend leaves the rest of the month alone`() {
        val rows = listOf(
            row("6000", "Family", day = 4),
            row("119", "Groceries", day = 5),
            // Money in from a payee filed under an expense category this month has no spend in.
            row("35000", "Housing", day = 7, type = TransactionType.INCOME, refundOf = "Housing"),
        )
        assertMoney("6119", SpendNetting.netSpend(rows, isExpense))
    }

    @Test
    fun `a refund comes off its own category, and only down to zero`() {
        val rows = listOf(
            row("6000", "Family", day = 4),
            row("500", "Food & Dining", day = 5),
            row("800", "Food & Dining", day = 6, type = TransactionType.INCOME, refundOf = "Food & Dining"),
            row("1000", "Family", day = 6, type = TransactionType.INCOME, refundOf = "Family"),
        )
        assertMoney("5000", SpendNetting.netSpend(rows, isExpense))
    }

    @Test
    fun `the running total ends on the month's figure`() {
        val rows = listOf(
            row("300", "Food & Dining", day = 2),
            row("6000", "Family", day = 4),
            row("35000", "Housing", day = 7, type = TransactionType.INCOME, refundOf = "Housing"),
            row("100", "Food & Dining", day = 8, type = TransactionType.INCOME, refundOf = "Food & Dining"),
        )
        val days = (0L until 9L).map { start.plusDays(it) }
        val curve = SpendNetting.cumulativeNetSpend(rows, days, isExpense)
        assertEquals(listOf("0", "300", "300", "6300", "6300", "6300", "6300", "6200", "6200").map { BigDecimal(it) },
            curve.map { it.stripTrailingZeros().let { v -> if (v.signum() == 0) BigDecimal.ZERO else v.setScale(0) } })
        assertMoney(SpendNetting.netSpend(rows, isExpense).toPlainString(), curve.last())
    }
}
