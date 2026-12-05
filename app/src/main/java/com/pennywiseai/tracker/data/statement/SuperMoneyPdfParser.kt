package com.pennywiseai.tracker.data.statement

import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** super.money rows carry a date only; the import matches them as date-only. */
internal const val SUPERMONEY_PDF_SENDER = "SuperMoney PDF"

/**
 * super.money "Transaction History" PDF: one row per payment made in the app —
 * `Name  Bank  Amount  Date  Status`, e.g.
 * `Sample Cafe  Utkarsh XX95  -225.00  8 November 2026  SUCCESS`.
 *
 * Worth importing because it names the shop for SuperCard (credit card) purchases,
 * whose bank SMS only say "UPI". Rows the bank already texted about are matched by
 * amount, date and account and get the name; the rest are added. Failed rows are
 * skipped. The card ("Utkarsh XX95") books purchases as credit-card spends; "+"
 * amounts are money in. A row the reader splits over lines is joined back up.
 */
class SuperMoneyPdfParser : PdfStatementParser {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val dateFormat = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

    private val row = Regex(
        """^(.+?)\s+([A-Za-z]+)\s+([X*]*\d{2,})\s+([+-]\d[\d,]*(?:\.\d{1,2})?)\s+(\d{1,2}\s+[A-Za-z]+\s+\d{4})\s+(SUCCESS|FAILED|PENDING)$""",
        RegexOption.IGNORE_CASE
    )
    private val rowEnd = Regex("""\b(SUCCESS|FAILED|PENDING)$""", RegexOption.IGNORE_CASE)
    private val header = Regex("""^Name\s+Bank\s+Amount\s+Date\s+Status$""", RegexOption.IGNORE_CASE)
    private val columns = Regex("""Name\s+Bank\s+Amount\s+Date\s+Status""", RegexOption.IGNORE_CASE)

    override fun canHandle(text: String): Boolean =
        "transaction history" in text.lowercase() && columns.containsMatchIn(text)

    override fun parse(text: String): List<ParsedTransaction> {
        val rows = mutableListOf<String>()
        val buffer = StringBuilder()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (header.matches(line)) { buffer.clear(); continue }
            if (buffer.isNotEmpty()) buffer.append(' ')
            buffer.append(line)
            if (rowEnd.containsMatchIn(line)) {
                rows += buffer.toString()
                buffer.clear()
            }
        }
        return rows.mapNotNull(::parseRow)
    }

    private fun parseRow(line: String): ParsedTransaction? {
        val m = row.find(line) ?: return null
        if (!m.groupValues[6].equals("SUCCESS", ignoreCase = true)) return null
        val signed = m.groupValues[4].replace(",", "").toBigDecimalOrNull() ?: return null
        val date = runCatching { LocalDate.parse(m.groupValues[5].replace(Regex("""\s+"""), " "), dateFormat) }.getOrNull() ?: return null
        val bank = bankName(m.groupValues[2])
        val isCard = m.groupValues[2].equals("Utkarsh", ignoreCase = true)
        val type = when {
            signed.signum() > 0 -> TransactionType.INCOME
            isCard -> TransactionType.CREDIT
            else -> TransactionType.EXPENSE
        }
        return ParsedTransaction(
            amount = signed.abs(),
            type = type,
            merchant = m.groupValues[1].trim(),
            reference = null,
            accountLast4 = m.groupValues[3].filter { it.isDigit() }.takeLast(4),
            balance = null,
            smsBody = line,
            sender = SUPERMONEY_PDF_SENDER,
            timestamp = date.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli(),
            bankName = bank,
        )
    }

    /** The app's names for the banks super.money abbreviates. */
    private fun bankName(word: String): String = when (word.lowercase()) {
        "sbi" -> "State Bank of India"
        "utkarsh" -> "Utkarsh Bank"
        "axis" -> "Axis Bank"
        "canara" -> "Canara Bank"
        "hdfc" -> "HDFC Bank"
        "icici" -> "ICICI Bank"
        "kotak" -> "Kotak Mahindra Bank"
        "federal" -> "Federal Bank"
        else -> "${word.replaceFirstChar { it.uppercase() }} Bank"
    }
}
