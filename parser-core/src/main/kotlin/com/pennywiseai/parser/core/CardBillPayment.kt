package com.pennywiseai.parser.core

/**
 * Paying the user's own credit card bill moves money between their accounts; it's
 * neither spending nor income. Both sides of it reach the app:
 *
 * - the bank debit ("UPI/P2M/.../Utkarsh SuperCard R", "HDFC Credit Card Bill"): the
 *   purchases were already counted when the card was used, so counting this too counts
 *   every rupee twice;
 * - the card's own notice ("We have received payment of INR X for your SuperCard"),
 *   parsed as money into the card so it lowers what's owed.
 *
 * The app keeps both rows (so each balance moves) but out of totals and budgets.
 */
object CardBillPayment {

    private val payee = Regex(
        """\b(?:super\s*card|credit\s*card|card\s*bill|cc\s*(?:bill|payment)|card\s*repayment)""",
        RegexOption.IGNORE_CASE
    )

    // Names the card, so an ordinary "received payment of Rs 500 from ..." credit isn't caught.
    private val cardSideNotice = Regex(
        """received\s+(?:your\s+)?payment.{0,60}?(?:super\s*card|credit\s*card|card\s+ending)""" +
            """|payment\s+of\s+.{1,40}?credited\s+to\s+your\s+.{0,30}?credit\s+card""",
        RegexOption.IGNORE_CASE
    )

    fun isBillPayment(parsed: ParsedTransaction): Boolean = when {
        parsed.type == TransactionType.EXPENSE && !parsed.isFromCard ->
            parsed.merchant?.let { payee.containsMatchIn(it) } == true
        parsed.type == TransactionType.INCOME -> cardSideNotice.containsMatchIn(parsed.smsBody)
        else -> false
    }
}
