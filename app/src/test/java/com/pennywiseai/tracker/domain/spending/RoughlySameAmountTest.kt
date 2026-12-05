package com.pennywiseai.tracker.domain.spending

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class RoughlySameAmountTest {

    @Test
    fun `a fee that varies within half to one-and-a-half times still matches`() {
        assertTrue(RecurringCharge.roughlySameAmount(BigDecimal("2250"), BigDecimal("1750")))
        assertTrue(RecurringCharge.roughlySameAmount(BigDecimal("2250"), BigDecimal("3000")))
    }

    @Test
    fun `a very different amount is a different payment`() {
        assertFalse(RecurringCharge.roughlySameAmount(BigDecimal("2250"), BigDecimal("500")))
        assertFalse(RecurringCharge.roughlySameAmount(BigDecimal("2250"), BigDecimal("5000")))
    }
}
