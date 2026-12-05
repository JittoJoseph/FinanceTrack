package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType
import java.math.BigDecimal

/**
 * Parser for Utkarsh Small Finance Bank (SFBL) SuperCard credit card transactions.
 * Handles messages from UTKSPR and similar senders.
 */
class UtkarshBankParser : BaseIndianBankParser() {

    override fun getBankName() = "Utkarsh Bank"

    override fun canHandle(sender: String): Boolean {
        val normalizedSender = sender.uppercase()
        return normalizedSender.contains("UTKSPR") ||
                normalizedSender.contains("UTKARSH") ||
                normalizedSender.contains("UTKSFB")
    }

    override fun extractMerchant(message: String, sender: String): String? {
        val lowerMessage = message.lowercase()

        // Pattern 1: "for UPI - merchant/reference"
        val upiPattern = Regex("""for\s+UPI\s*[-–]\s*([^\s.]+)""", RegexOption.IGNORE_CASE)
        upiPattern.find(message)?.let { match ->
            val merchant = match.groupValues[1].trim()
            // Check if it's just a reference number (all digits or with x's)
            if (!merchant.matches(Regex("""[x0-9]+"""))) {
                return cleanMerchantName(merchant)
            }
        }

        // Pattern 2: "for merchant on date"
        val forPattern =
            Regex("""for\s+([^0-9][^\s]+?)(?:\s+on\s+|\s+at\s+|$)""", RegexOption.IGNORE_CASE)
        forPattern.find(message)?.let { match ->
            val merchant = match.groupValues[1].trim()
            if (!merchant.equals("UPI", ignoreCase = true) &&
                !merchant.equals("INR", ignoreCase = true)
            ) {
                return cleanMerchantName(merchant)
            }
        }

        // Check for specific patterns
        return when {
            lowerMessage.contains("supercard") && lowerMessage.contains("upi") -> "UPI Payment"
            else -> super.extractMerchant(message, sender) ?: "Utkarsh SuperCard"
        }
    }

    /**
     * A bill payment ("We have received payment of INR X for your SuperCard ending 1234.
     * Your available limit is now INR Y") is money into the card: it lowers what's owed,
     * like the SBI card's "payment ... credited to your SBI Credit Card". It carries the
     * available limit, so the app can set outstanding exactly when it knows the card's limit.
     */
    override fun parse(smsBody: String, sender: String, timestamp: Long): ParsedTransaction? {
        val parsed = super.parse(smsBody, sender, timestamp) ?: return null
        if (!isCardPayment(smsBody)) return parsed
        return parsed.copy(
            // "card ending 1234" reads as a card SMS, but the number is the SuperCard
            // account itself (purchases land there too), not a debit card to resolve.
            isFromCard = false,
            merchant = "SuperCard bill payment",
            creditLimit = extractAvailableLimit(smsBody) ?: parsed.creditLimit
        )
    }

    // The shared "have received payment" filter is for merchant acknowledgements; here it's
    // the card's own bill-payment notice, which is wanted.
    override fun isTransactionMessage(message: String): Boolean =
        isCardPayment(message) || super.isTransactionMessage(message)

    override fun extractTransactionType(message: String): TransactionType {
        if (isCardPayment(message)) return TransactionType.INCOME
        // Utkarsh SuperCard is a credit card product, all other transactions are credit
        return TransactionType.CREDIT
    }

    private fun isCardPayment(message: String): Boolean {
        val lower = message.lowercase()
        return Regex("""received\s+(?:your\s+)?payment""").containsMatchIn(lower) && lower.contains("supercard")
    }

    override fun extractAvailableLimit(message: String): BigDecimal? =
        Regex("""available\s+limit\s+is\s+now\s+INR\s*([\d,]+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)
            .find(message)?.groupValues?.get(1)?.replace(",", "")?.toBigDecimalOrNull()
            ?: super.extractAvailableLimit(message)

    override fun extractAccountLast4(message: String): String? {
        super.extractAccountLast4(message)?.let { return it }
        // Pattern for "SuperCard 1234" / "SuperCard ending 1234"
        val cardPattern = Regex("""SuperCard\s+(?:ending\s+(?:with\s+)?)?([xX*\d]+)""", RegexOption.IGNORE_CASE)
        cardPattern.find(message)?.let { match ->
            return extractLast4Digits(match.groupValues[1])
        }

        // Pattern for account XXXX
        val accountPattern = Regex("""(?:account|a/c)\s+([xX*\d]+)""", RegexOption.IGNORE_CASE)
        accountPattern.find(message)?.let { match ->
            return extractLast4Digits(match.groupValues[1])
        }

        return null
    }
}