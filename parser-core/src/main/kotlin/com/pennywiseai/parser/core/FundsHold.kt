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
    /** Whether [message] says this hold is over. */
    fun isEndedBy(message: String): Boolean =
        umn != null && message.contains(umn, ignoreCase = true) && ENDED.containsMatchIn(message)

    private companion object {
        val ENDED = Regex(
            """\b(?:revoked|cancell?ed|released|unblocked|expired|declined|rejected)\b""",
            RegexOption.IGNORE_CASE
        )
    }
}
