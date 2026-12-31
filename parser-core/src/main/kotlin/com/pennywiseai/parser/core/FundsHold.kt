package com.pennywiseai.parser.core

import java.math.BigDecimal

/**
 * Money a bank set aside for a later payment (a one-time UPI mandate). It leaves the available
 * balance but isn't spent: the bank either takes it later, with its own debit SMS, or lets it go.
 */
data class FundsHold(
    val amount: BigDecimal,
    val currency: String,
    val accountLast4: String,
    val merchant: String,
    /** The mandate's reference, which later messages about it repeat. */
    val umn: String?
) {
    /** Whether [message] says this hold is over: the bank about the mandate, or a share issue's registrar. */
    fun isEndedBy(message: String): Boolean {
        if (umn != null && message.contains(umn, ignoreCase = true)) return ENDED.containsMatchIn(message)
        // "Informed your Bnk. to unblk Rs. 14500.00 for SAMPLE IPO applno ... due to non-allotment."
        val m = UNBLOCK.find(message) ?: return false
        return m.groupValues[1].replace(",", "").toBigDecimalOrNull()?.compareTo(amount) == 0 &&
            m.groupValues[2].equals(merchant.substringBefore(' '), ignoreCase = true)
    }

    private companion object {
        val UNBLOCK = Regex("""\bunbl(?:oc)?k\s+(?:Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)\s+for\s+(\S+)""", RegexOption.IGNORE_CASE)
        val ENDED = Regex(
            """\b(?:revoked|cancell?ed|released|unblocked|expired|declined|rejected)\b""",
            RegexOption.IGNORE_CASE
        )
    }
}
