package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType

/**
 * Payment notifications from UPI apps (Google Pay, super.money) — app notifications
 * only, reached through the "GPay" and "SuperMoney" aliases of their packages.
 *
 * These name the other person or shop, which bank SMS often don't ("UPI Payment"),
 * and arrive for payments the bank never texts about. They don't say which account
 * moved, so the row carries no account: the app merges it into the bank's own row when
 * one arrives (taking the name) and otherwise keeps it as the only record.
 *
 * Read (wording varies by app version, so each is a family of phrasings):
 * - money in:  "Sample Person paid you ₹112", "Sample Person has paid you ₹51 for dinner"
 *              (under a title line such as "You've received a payment" or a group's name),
 *              "You received ₹112 from Sample Person",
 *              "₹112 received from Sample Person"
 * - money out: "You paid ₹225 to Sample Cafe", "₹225 paid to Sample Cafe",
 *              "Payment of ₹225 to Sample Cafe was successful", "Sent ₹53 to Sample Person"
 * Skipped: requests and split bills ("requested ₹53", "split a bill"), reminders,
 * offers, cashback/rewards, failed or pending payments.
 */
class UpiAppNotificationParser : BankParser() {

    override fun getBankName() = "UPI app"

    override fun canHandle(sender: String): Boolean =
        sender.uppercase().replace(Regex("""[\s_.-]"""), "") in setOf("GPAY", "SUPERMONEY")

    private val amount = """(?:₹|Rs\.?|INR)\s*([0-9][0-9,]*(?:\.\d{1,2})?)"""
    private val name = """([A-Za-z0-9][A-Za-z0-9 .&'@_-]{0,60}?)"""
    private val end = """(?=\s*(?:[.!,\n]|$|\s+(?:on|at|using|via|from|to|for|in|with)\b))"""

    private val incoming = listOf(
        // The name starts a line: Google Pay puts a title line first ("You've received a payment").
        Regex("""^[ \t]*$name\s+(?:has\s+)?(?:paid|sent)\s+you\s+$amount""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)) to 1,
        Regex("""(?:you\s+)?received\s+$amount\s+from\s+$name$end""", RegexOption.IGNORE_CASE) to 2,
        Regex("""$amount\s+(?:received|credited)\s+from\s+$name$end""", RegexOption.IGNORE_CASE) to 2,
    )

    private val outgoing = listOf(
        Regex("""(?:you\s+)?(?:paid|sent)\s+$amount\s+to\s+$name$end""", RegexOption.IGNORE_CASE) to 2,
        Regex("""$amount\s+(?:paid|sent)\s+to\s+$name$end""", RegexOption.IGNORE_CASE) to 2,
        Regex("""payment\s+of\s+$amount\s+to\s+$name\s+(?:was\s+|is\s+)?successful""", RegexOption.IGNORE_CASE) to 2,
    )

    private val notAPayment = Regex(
        """request|split\s+(?:a\s+)?(?:bill|expense)|remind|due\b|offer|cashback|reward|scratch|failed|declined|pending|processing|could\s+not|unsuccessful|refund\s+initiated""",
        RegexOption.IGNORE_CASE
    )

    override fun parse(smsBody: String, sender: String, timestamp: Long): ParsedTransaction? {
        if (notAPayment.containsMatchIn(smsBody)) return null
        for ((type, patterns) in listOf(TransactionType.INCOME to incoming, TransactionType.EXPENSE to outgoing)) {
            for ((pattern, nameGroup) in patterns) {
                val m = pattern.find(smsBody) ?: continue
                val amountGroup = if (nameGroup == 1) 2 else 1
                val value = m.groupValues[amountGroup].replace(",", "").toBigDecimalOrNull() ?: continue
                val party = m.groupValues[nameGroup].trim().trimEnd('.', ',')
                if (party.isEmpty() || party.equals("you", ignoreCase = true)) continue
                return ParsedTransaction(
                    amount = value,
                    type = type,
                    merchant = party,
                    reference = null,
                    accountLast4 = null,
                    balance = null,
                    smsBody = smsBody,
                    sender = sender,
                    timestamp = timestamp,
                    bankName = getBankName()
                )
            }
        }
        return null
    }
}
