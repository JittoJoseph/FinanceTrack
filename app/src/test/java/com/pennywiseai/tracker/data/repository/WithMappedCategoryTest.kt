package com.pennywiseai.tracker.data.repository

import com.pennywiseai.tracker.data.database.entity.BudgetImpactType
import com.pennywiseai.tracker.data.database.entity.TransactionEntity
import com.pennywiseai.tracker.data.database.entity.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDateTime

class WithMappedCategoryTest {

    private fun row(type: TransactionType) = TransactionEntity(
        amount = BigDecimal("112"), merchantName = "Sample Friend", category = "Others",
        transactionType = type, dateTime = LocalDateTime.of(2026, 1, 8, 22, 0), transactionHash = "h"
    )

    @Test
    fun `a payment to a split friend takes the category`() {
        val out = row(TransactionType.EXPENSE).withMappedCategory("Food & Dining", false)
        assertEquals("Food & Dining", out.category)
        assertNull(out.budgetImpactType)
    }

    @Test
    fun `money back from a split friend is a refund in that category, not income`() {
        val out = row(TransactionType.INCOME).withMappedCategory("Food & Dining", false)
        assertEquals("Food & Dining", out.category)
        assertEquals("Food & Dining", out.budgetCategory)
        assertEquals(BudgetImpactType.DEDUCT_SPENT, out.budgetImpactType)
    }

    @Test
    fun `no mapping leaves the row alone`() {
        assertEquals("Others", row(TransactionType.INCOME).withMappedCategory(null, null).category)
    }
}
