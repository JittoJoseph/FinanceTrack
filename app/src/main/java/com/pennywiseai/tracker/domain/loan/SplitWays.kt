package com.pennywiseai.tracker.domain.loan

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A bill split "N ways" without naming anyone — the way a Google Pay group split is
 * made. Everyone else's part is one share, owed by "the others" as a single loan named
 * after the bill, its note recording the number of ways. Money any friend sends after
 * the bill repays it when it's a whole number of shares.
 */
object SplitWays {
    const val MIN = 2
    const val MAX = 10

    private val NOTE = Regex("""^Split (\d+) ways$""")
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    fun note(ways: Int): String = "Split $ways ways"

    /** The ways a loan was split, from its note; null for a loan with a person. */
    fun waysOf(note: String?): Int? =
        note?.let { NOTE.matchEntire(it.trim())?.groupValues?.get(1)?.toIntOrNull() }?.takeIf { it in MIN..MAX }

    /** The name the others' share goes under: one per bill, so two bills never merge. */
    fun poolName(merchant: String, date: LocalDate): String =
        "Split · ${merchant.trim().ifEmpty { "Bill" }.take(40)} · ${date.format(DAY)}"

    /** Your equal part, rounded to the paisa. */
    fun yourShare(total: BigDecimal, ways: Int): BigDecimal =
        total.divide(BigDecimal(ways), 2, RoundingMode.HALF_UP)

    /** Everyone else's part: the rest of the bill, so the two always add up to it. */
    fun othersPart(total: BigDecimal, ways: Int): BigDecimal = total - yourShare(total, ways)

    /**
     * How many shares [payment] is of [total] split [ways] ways — one friend's share, or
     * a friend paying for two — or null when it isn't a whole number of shares. Allows
     * ₹1 (or 2%) for rounding: a ₹155 bill six ways is paid as ₹25.83 or ₹26.
     */
    fun sharesIn(payment: BigDecimal, total: BigDecimal, ways: Int): Int? {
        if (ways !in MIN..MAX || payment.signum() <= 0) return null
        val per = total.divide(BigDecimal(ways), 4, RoundingMode.HALF_UP)
        if (per.signum() <= 0) return null
        val count = payment.divide(per, 0, RoundingMode.HALF_UP).toInt()
        if (count < 1 || count > ways - 1) return null
        val tolerance = BigDecimal.ONE.max(payment.multiply(BigDecimal("0.02")))
        return count.takeIf { (payment - per.multiply(BigDecimal(count))).abs() <= tolerance }
    }
}
