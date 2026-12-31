package com.pennywiseai.tracker.utils

import com.pennywiseai.parser.core.FundsHold
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDateTime

class BlockedMoneyTest {
    private val day = LocalDateTime.of(2026, 1, 1, 12, 0)

    private fun hold(amount: String, placedOn: Long) = BlockedMoney.Hold(
        FundsHold(BigDecimal(amount), "INR", "1234", "Sample Store", "ref$placedOn@upi"), day.plusDays(placedOn)
    )

    private fun gap(from: Long, to: Long, delta: String) =
        BlockedMoney.Gap(day.plusDays(from), day.plusDays(to), BigDecimal(delta))

    private fun assertEffect(expected: String, result: BlockedMoney.Result) =
        assertEquals(0, BigDecimal(expected).compareTo(result.effectOnLast))

    @Test
    fun `blocking money explains the drop and it stays blocked`() {
        val hold = hold("5000", 2)
        val result = BlockedMoney.replay(listOf(hold), listOf(gap(1, 3, "-5000")))
        assertEffect("-5000", result)
        assertEquals(listOf(hold), result.open)
    }

    @Test
    fun `letting it go explains the rise and ends it, once`() {
        val gaps = listOf(gap(1, 3, "-5000"), gap(3, 8, "5000"))
        val released = BlockedMoney.replay(listOf(hold("5000", 2)), gaps)
        assertEffect("5000", released)
        assertEquals(emptyList<BlockedMoney.Hold>(), released.open)
        assertEffect("0", BlockedMoney.replay(listOf(hold("5000", 2)), gaps + gap(8, 9, "5000")))
    }

    @Test
    fun `what a hold doesn't explain is still missing`() {
        // 900 came in unrecorded while 5000 was blocked.
        assertEffect("-5000", BlockedMoney.replay(listOf(hold("5000", 2)), listOf(gap(1, 3, "-4100"))))
    }

    @Test
    fun `a gap of another size or direction isn't put down to the hold`() {
        assertEffect("0", BlockedMoney.replay(listOf(hold("800", 2)), listOf(gap(1, 3, "-500"))))
        assertEffect("0", BlockedMoney.replay(listOf(hold("5000", 2)), listOf(gap(1, 3, "5000"))))
        assertEffect("0", BlockedMoney.replay(listOf(hold("5000", 2)), listOf(gap(3, 5, "-5000"))))
    }

    @Test
    fun `blocked and let go between two balances isn't blocked any more`() {
        // Like a refused share application, with an older hold coming back in the same stretch.
        val gaps = listOf(gap(1, 3, "-5000"), gap(3, 9, "5900"))
        val result = BlockedMoney.replay(listOf(hold("5000", 2), hold("4800", 5)), gaps)
        assertEffect("5000", result)
        assertEquals(emptyList<BlockedMoney.Hold>(), result.open)
        assertEquals(emptyList<BlockedMoney.Hold>(), BlockedMoney.replay(listOf(hold("4800", 5)), listOf(gap(3, 9, "0"))).open)
    }

    @Test
    fun `two holds let go together`() {
        val result = BlockedMoney.replay(listOf(hold("5000", 2), hold("700", 3)), listOf(gap(4, 6, "5700")))
        assertEffect("5700", result)
        assertEquals(emptyList<BlockedMoney.Hold>(), result.open)
    }

    @Test
    fun `a hold nobody mentioned for months is not used`() {
        assertEffect("0", BlockedMoney.replay(listOf(hold("5000", 2)), listOf(gap(95, 100, "5000"))))
    }
}
