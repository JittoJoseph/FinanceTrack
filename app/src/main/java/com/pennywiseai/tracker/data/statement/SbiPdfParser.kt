package com.pennywiseai.tracker.data.statement

import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** SBI rows carry a date only; the import matches them as date-only. */
internal const val SBI_PDF_SENDER = "SBI PDF"

/**
 * State Bank of India savings-account statement ("STATEMENT OF ACCOUNT", the PDF YONO
 * and net banking send, usually password-protected).
 *
 * Each row comes out of the PDF as loose lines: a line starting with the transaction
 * and value dates (dd/MM/yyyy), the description wrapped over a few more lines, and a
 * last line ending in the reference, debit, credit and balance columns — "-" where a
 * column is empty, e.g. `- 250.00 - 8,840.00` (a debit) or `- - 100.00 8,777.00` (a
 * credit). Short rows fit on the date line itself.
 *
 * The UPI reference (`UPI/DR/<ref>/…`) is the same one the bank SMS, Google Pay and
 * other statements carry, so the import matches a row to what the app already has by
 * it rather than adding a second copy.
 */
class SbiPdfParser : PdfStatementParser {

    override fun canHandle(text: String): Boolean {
        val lower = text.lowercase()
        return "state bank of india" in lower && "statement of account" in lower && ANY_ROW.containsMatchIn(text)
    }

    override fun parse(text: String): List<ParsedTransaction> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val last4 = accountLast4(lines)
        val rows = mutableListOf<ParsedTransaction>()
        var i = 0
        while (i < lines.size) {
            val start = ROW_START.matchEntire(lines[i])
            if (start == null) { i++; continue }
            val date = parseDate(start.groupValues[1])
            if (date == null) { i++; continue }
            // Gather the description up to the line that closes the row with its columns.
            val parts = mutableListOf(start.groupValues[3])
            var end: MatchResult? = ROW_END.find(start.groupValues[3])
            var j = i
            while (end == null && j + 1 < lines.size && j - i < MAX_ROW_LINES) {
                j++
                val line = lines[j]
                if (ROW_START.matches(line)) break
                if (NOISE.matches(line)) continue
                parts += line
                end = ROW_END.find(line)
            }
            if (end != null) {
                parts[parts.lastIndex] = parts.last().substring(0, end.range.first).trim()
                toTransaction(date, parts.joinToString(" ").trim(), end, last4)?.let { rows += it }
                i = j + 1
            } else {
                i++
            }
        }
        return rows
    }

    private fun toTransaction(date: LocalDate, rawDescription: String, end: MatchResult, last4: String?): ParsedTransaction? {
        val debit = money(end.groupValues[1])
        val credit = money(end.groupValues[2])
        val balance = money(end.groupValues[3])
        val (amount, type) = when {
            debit != null && debit.signum() > 0 -> debit to TransactionType.EXPENSE
            credit != null && credit.signum() > 0 -> credit to TransactionType.INCOME
            else -> return null
        }
        // The branch suffix every transfer carries ("0097694162092 AT 08657 PALAI TOWN").
        val description = rawDescription.replace(BRANCH_SUFFIX, "").replace(SPACES, " ").trim()
        val (merchant, reference) = describe(description, type)
        return ParsedTransaction(
            amount = amount,
            type = type,
            merchant = merchant,
            reference = reference,
            accountLast4 = last4,
            balance = balance,
            // Date and balance lead: the import's duplicate hash is built from the text,
            // and the running balance keeps two same-day, same-amount rows apart.
            smsBody = "${date.format(DATE_FORMAT)} · balance ${balance?.toPlainString()}\n$description",
            sender = SBI_PDF_SENDER,
            timestamp = date.atTime(LocalTime.NOON).atZone(IST).toInstant().toEpochMilli(),
            bankName = BANK_NAME,
        )
    }

    /** Who the money went to or came from, and the row's reference, from its description. */
    private fun describe(d: String, type: TransactionType): Pair<String, String?> {
        UPI.find(d)?.let { m ->
            val name = m.groupValues[3].replace(SPACES, " ").trim()
            val label = if (m.groupValues[1] == "DRC") "UPI refund" else name.ifBlank { "UPI" }
            return label to m.groupValues[2]
        }
        NEFT.find(d)?.let { m -> return m.groupValues[2].trim().ifBlank { "NEFT" } to m.groupValues[1] }
        IMPS.find(d)?.let { m -> return m.groupValues[2].trim().ifBlank { "IMPS" } to m.groupValues[1] }
        POS.find(d)?.let { m -> return m.groupValues[2].trim().ifBlank { "Card purchase" } to m.groupValues[1] }
        val upper = d.uppercase()
        return when {
            "ATM WDL" in upper || "CASH WITHDRAWAL" in upper -> "Cash withdrawal" to null
            "CSH DEP" in upper || "CASH DEP" in upper -> "Cash deposit" to null
            "INTEREST CREDIT" in upper -> "Interest" to null
            else -> d.split(' ').take(4).joinToString(" ").ifBlank {
                if (type == TransactionType.INCOME) "Deposit" else "Withdrawal"
            } to null
        }
    }

    /**
     * The account number's last four, from the header: its values follow their labels
     * in order (CIF number, then account number), each on a line of its own digits.
     */
    private fun accountLast4(lines: List<String>): String? {
        val header = lines.takeWhile { !it.contains("STATEMENT OF ACCOUNT", ignoreCase = true) }
        val numbers = header.filter { ACCOUNT_NUMBER.matches(it) }
        val account = when {
            numbers.size >= 2 -> numbers[1]
            else -> numbers.firstOrNull()
        }
        return account?.takeLast(4)
    }

    private fun money(s: String): BigDecimal? =
        s.takeIf { it != "-" }?.replace(",", "")?.toBigDecimalOrNull()

    private fun parseDate(s: String): LocalDate? = runCatching { LocalDate.parse(s, ROW_DATE) }.getOrNull()

    private companion object {
        const val BANK_NAME = "State Bank of India"
        const val MAX_ROW_LINES = 10
        val IST: ZoneId = ZoneId.of("Asia/Kolkata")
        val ROW_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
        const val AMOUNT = """[\d,]+\.\d{2}"""
        val ROW_START = Regex("""^(\d{2}/\d{2}/\d{4})\s+(\d{2}/\d{2}/\d{4})\s*(.*)$""")
        val ANY_ROW = Regex("""^\s*\d{2}/\d{2}/\d{4}\s+\d{2}/\d{2}/\d{4}""", RegexOption.MULTILINE)
        // Reference column ("-"), debit, credit, balance — each "-" when empty.
        val ROW_END = Regex("""(?:^|\s)-\s+(-|$AMOUNT)\s+(-|$AMOUNT)\s+($AMOUNT)\s*$""")
        val NOISE = Regex("""^(\d+\s*Page no\.|Balance)$""", RegexOption.IGNORE_CASE)
        val BRANCH_SUFFIX = Regex("""\s+\d{10,}\s+AT\s+\d{3,6}\b.*$""")
        val SPACES = Regex("""\s+""")
        val UPI = Regex("""UPI/(DR|CR|DRC)/(\d{6,})/([^/]*)""")
        val NEFT = Regex("""NEFT\*[A-Z0-9]+\*([A-Z0-9]+)\*([^*]+?)(?:\s*\*|$)""")
        val IMPS = Regex("""IMPS/(\d{6,})/([^/]*)""")
        val POS = Regex("""(?:OTH|SBI)POS(\d{12})\s*(.+)$""")
        val ACCOUNT_NUMBER = Regex("""^\d{11,17}$""")
    }
}
