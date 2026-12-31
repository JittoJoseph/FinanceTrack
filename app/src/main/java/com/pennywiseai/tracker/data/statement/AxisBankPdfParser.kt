package com.pennywiseai.tracker.data.statement

import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Axis rows carry a date only; the import matches them as date-only. */
internal const val AXIS_PDF_SENDER = "Axis PDF"

/**
 * Axis Bank savings-account statement ("Statement of Axis Account No: … for the
 * period" or "… Account Number … (… to …)", the PDF net banking and the mobile app send).
 *
 * Each row comes out of the PDF as loose lines: a line starting with the date
 * (dd-MM-yyyy), the particulars wrapped over a few more lines, and a last line
 * ending in the amount, the running balance and the branch code, e.g.
 * `500.00             35765.00 616`. The debit and credit columns don't survive
 * extraction, so which way the money went comes from the running balance: it
 * falls by the amount for a debit and rises by it for a credit, starting from
 * the "OPENING BALANCE" line.
 *
 * The UPI reference (`UPI/P2M/<ref>/…`) is the one the bank SMS and the UPI apps
 * carry, so the import matches a row to what the app already has by it rather
 * than adding a second copy.
 */
class AxisBankPdfParser : PdfStatementParser {

    override fun canHandle(text: String): Boolean =
        HEADER.containsMatchIn(text) && ANY_ROW.containsMatchIn(text)

    override fun parse(text: String): List<ParsedTransaction> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val last4 = HEADER.find(text)?.groupValues?.get(1)?.takeLast(4)
        var previous: BigDecimal? = lines.firstNotNullOfOrNull { OPENING.matchEntire(it) }
            ?.let { money(it.groupValues[1]) }
        val rows = mutableListOf<ParsedTransaction>()
        var i = 0
        while (i < lines.size) {
            val start = ROW_START.matchEntire(lines[i])
            val date = start?.let { parseDate(it.groupValues[1]) }
            if (date == null) { i++; continue }
            // Gather the particulars up to the line that closes the row with its columns.
            val parts = mutableListOf(start.groupValues[2])
            var end: MatchResult? = ROW_END.find(start.groupValues[2])
            var j = i
            while (end == null && j + 1 < lines.size && j - i < MAX_ROW_LINES) {
                j++
                val line = lines[j]
                // An interest row's period ("… 19-08-2026 to" / "30-09-2026  49.00 …") wraps onto a date.
                if (ROW_START.matches(line) && !parts.last().endsWith(" to")) break
                parts += line
                end = ROW_END.find(line)
            }
            if (end == null) { i++; continue }
            parts[parts.lastIndex] = parts.last().substring(0, end.range.first).trim()
            val amount = money(end.groupValues[1])
            val balance = money(end.groupValues[2])
            val particulars = parts.filter { it.isNotBlank() }.joinToString(" ").replace(SPACES, " ").trim()
            if (amount != null && amount.signum() > 0 && balance != null) {
                val type = direction(previous, amount, balance, particulars)
                rows += toTransaction(date, particulars, amount, balance, type, last4)
                previous = balance
            }
            i = j + 1
        }
        return rows
    }

    /**
     * A credit when the balance rose by [amount] since the previous row, a debit
     * when it fell by it. Without a previous balance (no opening line), the
     * particulars decide: refunds, reversals and interest are credits.
     */
    private fun direction(previous: BigDecimal?, amount: BigDecimal, balance: BigDecimal, particulars: String): TransactionType {
        if (previous != null) {
            val delta = balance.subtract(previous)
            if (delta.compareTo(amount) == 0) return TransactionType.INCOME
            if (delta.compareTo(amount.negate()) == 0) return TransactionType.EXPENSE
            if (delta.signum() != 0) return if (delta.signum() > 0) TransactionType.INCOME else TransactionType.EXPENSE
        }
        val upper = particulars.uppercase()
        return if (CREDIT_HINTS.any { it in upper }) TransactionType.INCOME else TransactionType.EXPENSE
    }

    private fun toTransaction(
        date: LocalDate,
        particulars: String,
        amount: BigDecimal,
        balance: BigDecimal,
        type: TransactionType,
        last4: String?,
    ): ParsedTransaction {
        val (merchant, reference) = describe(particulars, type)
        return ParsedTransaction(
            amount = amount,
            type = type,
            merchant = merchant,
            reference = reference,
            accountLast4 = last4,
            balance = balance,
            // Date and balance lead: the import's duplicate hash is built from the text,
            // and the running balance keeps two same-day, same-amount rows apart.
            smsBody = "${date.format(DATE_FORMAT)} · balance ${balance.toPlainString()}\n$particulars",
            sender = AXIS_PDF_SENDER,
            timestamp = date.atTime(LocalTime.NOON).atZone(IST).toInstant().toEpochMilli(),
            bankName = BANK_NAME,
        )
    }

    /** Who the money went to or came from, and the row's reference, from its particulars. */
    private fun describe(d: String, type: TransactionType): Pair<String, String?> {
        UPI.find(d)?.let { m -> return m.groupValues[2].trim().ifBlank { "UPI" } to m.groupValues[1] }
        NEFT.find(d)?.let { m -> return m.groupValues[2].trim().ifBlank { "NEFT" } to m.groupValues[1] }
        IMPS.find(d)?.let { m -> return m.groupValues[2].trim().ifBlank { "IMPS" } to m.groupValues[1] }
        // A reversal carries its purchase's reference: leaving it off keeps the two
        // from claiming the same SMS.
        if (REVERSAL.containsMatchIn(d)) return "Card purchase reversal" to null
        CARD.find(d)?.let { m ->
            val name = m.groupValues[1].substringBefore('*').trim().ifBlank { "Card purchase" }
            val reference = m.groupValues[2].replace(" ", "").takeIf { it.length >= 6 }
            return name to reference
        }
        REFUND.find(d)?.let { m -> return m.groupValues[1].trim().ifBlank { "Card refund" } to null }
        val upper = d.uppercase()
        return when {
            "ATM-" in upper || "ATM CASH" in upper || "CASH WDL" in upper -> "Cash withdrawal" to null
            "INT.PD" in upper -> "Interest" to null
            "CASH DEP" in upper -> "Cash deposit" to null
            else -> d.split('/', ' ').filter { it.isNotBlank() }.take(3).joinToString(" ").ifBlank {
                if (type == TransactionType.INCOME) "Deposit" else "Withdrawal"
            } to null
        }
    }

    private fun money(s: String): BigDecimal? = s.replace(",", "").toBigDecimalOrNull()

    private fun parseDate(s: String): LocalDate? = runCatching { LocalDate.parse(s, ROW_DATE) }.getOrNull()

    private companion object {
        const val BANK_NAME = "Axis Bank"
        const val MAX_ROW_LINES = 10
        val IST: ZoneId = ZoneId.of("Asia/Kolkata")
        val ROW_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
        const val AMOUNT = """[\d,]+\.\d{2}"""
        val HEADER = Regex("""Statement of Axis Account (?:No|Number)\b\s*:?\s*(\d{6,20})""", RegexOption.IGNORE_CASE)
        val OPENING = Regex("""^OPENING BALANCE\s+($AMOUNT)$""", RegexOption.IGNORE_CASE)
        // Group 2: the particulars on the date line, "" when the line is the date alone.
        val ROW_START = Regex("""^(\d{2}-\d{2}-\d{4})(?:\s+(.*))?$""")
        val ANY_ROW = Regex("""^\s*\d{2}-\d{2}-\d{4}\b""", RegexOption.MULTILINE)
        // Amount, running balance, branch code.
        val ROW_END = Regex("""(?:^|\s)($AMOUNT)\s+($AMOUNT)\s+(\d{1,6})\s*$""")
        val SPACES = Regex("""\s+""")
        val UPI = Regex("""UPI/P2[AM]/(\d{6,})/([^/]*)""")
        val NEFT = Regex("""NEFT/([A-Z0-9]{8,})/([^/]*)""")
        val IMPS = Regex("""IMPS/(?:P2[AM]/)?(\d{6,})/([^/]*)""")
        val REVERSAL = Regex("""^PUR-REV/""")
        // POS/<merchant>/<city>/ddMMyy/HH:mm/<ref> and ECOM PUR/<merchant>/…; the
        // time or the reference may wrap, leaving a space inside it.
        val CARD = Regex("""^(?:POS|ECOM PUR)/([^/]*)/.*?/\d{2}: ?\d{2}/([\d ]+)$""")
        val REFUND = Regex("""MERCH Refund/[^/]*/([^/]+)""", RegexOption.IGNORE_CASE)
        val CREDIT_HINTS = listOf("REFUND", "PUR-REV", "INT.PD", "CASH DEP")
    }
}
