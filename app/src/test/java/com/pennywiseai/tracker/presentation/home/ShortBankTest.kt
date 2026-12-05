package com.pennywiseai.tracker.presentation.home

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortBankTest {
    @Test
    fun `a name with a connector shortens to its initials`() {
        assertEquals("SBI", shortBank("State Bank of India"))
    }

    @Test
    fun `other names keep their first word`() {
        assertEquals("Axis", shortBank("Axis Bank"))
        assertEquals("IDFC", shortBank("IDFC FIRST Bank"))
        assertEquals("Kotak", shortBank("Kotak Mahindra Bank"))
        assertEquals("Bank", shortBank("Bank"))
    }
}
