package com.pennywiseai.tracker.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class CardOutstandingFromLimitTest {

    @Test
    fun `outstanding is the total limit less what is available`() {
        assertEquals(
            BigDecimal("73.20"),
            BalanceCalculator.cardOutstandingFromLimit(true, BigDecimal("1834.80"), BigDecimal("1908.00"))
        )
    }

    @Test
    fun `nothing without a known total, an available figure, or a card`() {
        assertNull(BalanceCalculator.cardOutstandingFromLimit(true, BigDecimal("1834.80"), null))
        assertNull(BalanceCalculator.cardOutstandingFromLimit(true, null, BigDecimal("1908.00")))
        assertNull(BalanceCalculator.cardOutstandingFromLimit(false, BigDecimal("1834.80"), BigDecimal("1908.00")))
    }

    @Test
    fun `never negative when available exceeds the stored limit`() {
        assertEquals(
            BigDecimal.ZERO,
            BalanceCalculator.cardOutstandingFromLimit(true, BigDecimal("2000.00"), BigDecimal("1908.00"))
        )
    }
}
