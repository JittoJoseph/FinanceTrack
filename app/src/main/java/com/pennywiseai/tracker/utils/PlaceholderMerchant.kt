package com.pennywiseai.tracker.utils

/**
 * Names a transaction gets when its SMS, statement or alert says nothing about who
 * was paid: "Unknown", "UPI Payment", "ATM Withdrawal", "Card Transaction". They name
 * a channel, not a payee, so many unrelated transactions share one. A category picked
 * for one of them is about that transaction only: it is never remembered for the
 * name, and never spread to the others that carry it.
 *
 * Parsers have no shared constant for these, so they are matched by shape.
 */
object PlaceholderMerchant {

    private val EXACT = setOf(
        "unknown", "unknown merchant", "unknown payee", "unknown sender", "unknown recipient",
        "unknown subscription", "merchant", "payee", "recipient", "beneficiary", "n/a", "na",
        "nil", "null", "none", "not found", "others", "other", "misc", "transfer",
        "transaction", "transaction alert", "payment", "purchase", "debit", "credit",
        "manual entry", "card", "online", "self",
    )

    private val ATM = Regex("""\batm\b""")

    // A channel, optionally followed by what happened through it: "UPI Payment",
    // "NEFT Transfer", "Debit Card Transaction", "Online Purchase", "Transfer via IMPS".
    private val CHANNEL = Regex(
        """(upi|neft|imps|rtgs|ibft|raast|tips|npsb|visa|mastercard|rupay|pos|fund|bank|account|""" +
            """cash|cheque|wallet|mobile money|mobile banking|mobile|online|electronic|internal|money|""" +
            """card|debit card|credit card|bbps|bill|jiopay)""" +
            """( (transfer|credit|debit|transaction|payment|purchase|withdrawal|deposit|load|spend))?""" +
            """|(transfer|payment) via .*"""
    )

    /** Only digits, punctuation and spaces: a reference number, not a name. */
    private val NO_LETTERS = Regex("""[^\p{L}]*""")

    fun matches(name: String?): Boolean {
        val n = name?.trim()?.lowercase() ?: return true
        return n.length < 2 ||
            NO_LETTERS.matches(n) ||
            n in EXACT ||
            n.startsWith("unknown ") ||
            ATM.containsMatchIn(n) ||
            CHANNEL.matches(n)
    }
}
