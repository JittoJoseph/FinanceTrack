package com.pennywiseai.tracker.domain.loan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class SplitWaysTest {

    private fun d(v: String) = BigDecimal(v)

    @Test
    fun `your share and the others' part add up to the bill`() {
        assertEquals(d("25.83"), SplitWays.yourShare(d("155"), 6))
        assertEquals(d("129.17"), SplitWays.othersPart(d("155"), 6))
        assertEquals(0, d("155").compareTo(SplitWays.yourShare(d("155"), 6) + SplitWays.othersPart(d("155"), 6)))
    }

    @Test
    fun `a payment of one or more shares is recognised, with rounding`() {
        assertEquals(1, SplitWays.sharesIn(d("25.83"), d("155"), 6))
        assertEquals(1, SplitWays.sharesIn(d("26"), d("155"), 6))
        assertEquals(2, SplitWays.sharesIn(d("51.66"), d("155"), 6))
        assertEquals(1, SplitWays.sharesIn(d("51"), d("204"), 4))
    }

    @Test
    fun `other amounts, and paying for everyone, are not shares`() {
        assertNull(SplitWays.sharesIn(d("40"), d("155"), 6))
        assertNull(SplitWays.sharesIn(d("10"), d("155"), 6))
        // Six ways leaves at most five others' shares.
        assertNull(SplitWays.sharesIn(d("155"), d("155"), 6))
    }

    @Test
    fun `the ways are read back from the note, and only that note`() {
        assertEquals(6, SplitWays.waysOf(SplitWays.note(6)))
        assertNull(SplitWays.waysOf("Lent for the trip"))
        assertNull(SplitWays.waysOf(null))
    }

    @Test
    fun `each bill gets its own name`() {
        assertEquals("Split · Sample Cafe · 5 Nov", SplitWays.poolName("Sample Cafe", LocalDate.of(2026, 11, 5)))
    }
}
