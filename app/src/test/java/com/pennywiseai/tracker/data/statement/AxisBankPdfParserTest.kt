package com.pennywiseai.tracker.data.statement

import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** Made-up rows in the layout Axis Bank's statement PDF extracts to; no real names or numbers. */
class AxisBankPdfParserTest {

    private val parser = AxisBankPdfParser()

    private val text = """
        SAMPLE PERSON
        Customer ID: 000000000
        Currency: INR
        Statement of Axis Account No: 911010012345678 for the period (From: 01-09-2026  To: 01-12-2026)
        Tran Date Chq No Particulars Debit Credit Balance Init.
        Br
        OPENING BALANCE            10000.00
        01-09-2026 VISA MERCH Refund/31-AUG-26/SAMPLESHOP                  2.00             10002.00 100
        02-09-2026
        ATM-
        CASH/SAMPLE TOWN/SAMPLE CITY/020926

        1000.00             9002.00 123
        03-09-2026
        UPI/P2M/600000000001/Sample Cafe
        /Paid v/SAMPLE BANK                250.00             8752.00 123
        04-09-2026
        POS/SAMPLE FOODS
        PRIV/SAMPLE CITY/040926/14:03/60000000012
        3                148.00             8604.00 123
        05-09-2026
        ECOM PUR/SAMPLESTORE*
        1234/5550001112223/050926/06:23/60000000045
        6

        1,906.06             6697.94 123
        05-09-2026 PUR-REV/050926/600000000456/06:23

        1,906.06             8604.00 123
        06-09-2026
        NEFT/SMPL01234567890/SAMPLE CORP/SAMPLE
        BANK/0001salary

        35000.00             43604.00 248
        07-09-2026 UPI/P2A/600000000002/ASHA K/UPI/

        500.00             44104.00 123

        Legends :
        ICONN-Transaction trough Internet Banking
        This is a system generated output and requires no signature.

        01-10-2026
        SB:911010012345678:Int.Pd:01-07-2026 to 30-
        09-2026                 49.00             44153.00 123
        TRANSACTION TOTAL

        3304.06

        37457.06
        CLOSING BALANCE            44153.00
    """.trimIndent()

    private val rows by lazy { parser.parse(text) }

    @Test
    fun `recognises an Axis statement and nothing else`() {
        assertTrue(parser.canHandle(text))
        assertFalse(parser.canHandle("STATEMENT OF ACCOUNT State Bank of India\n25/06/2026 25/06/2026 INTEREST CREDIT"))
    }

    @Test
    fun `reads every row, across the legends between pages`() {
        assertEquals(9, rows.size)
        assertTrue(rows.all { it.sender == AXIS_PDF_SENDER && it.bankName == "Axis Bank" && it.accountLast4 == "5678" })
        assertEquals(BigDecimal("44153.00"), rows.last().balance)
    }

    @Test
    fun `direction comes from the running balance`() {
        val types = rows.map { it.type }
        assertEquals(
            listOf(
                TransactionType.INCOME, TransactionType.EXPENSE, TransactionType.EXPENSE, TransactionType.EXPENSE,
                TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.INCOME, TransactionType.INCOME,
                TransactionType.INCOME,
            ),
            types,
        )
        assertEquals(BigDecimal("1906.06"), rows[4].amount)
    }

    @Test
    fun `payees and references`() {
        assertEquals("SAMPLESHOP" to null, rows[0].merchant to rows[0].reference)
        assertEquals("Cash withdrawal", rows[1].merchant)
        assertEquals("Sample Cafe" to "600000000001", rows[2].merchant to rows[2].reference)
        assertEquals("SAMPLE FOODS PRIV" to "600000000123", rows[3].merchant to rows[3].reference)
        assertEquals("SAMPLESTORE" to "600000000456", rows[4].merchant to rows[4].reference)
        // The reversal carries its purchase's reference; it is left off so the two can't claim one SMS.
        assertEquals("Card purchase reversal", rows[5].merchant)
        assertNull(rows[5].reference)
        assertEquals("SAMPLE CORP" to "SMPL01234567890", rows[6].merchant to rows[6].reference)
        assertEquals("ASHA K" to "600000000002", rows[7].merchant to rows[7].reference)
        assertEquals("Interest", rows[8].merchant)
    }

    @Test
    fun `without an opening balance the particulars decide the first row`() {
        val noOpening = text.lines().filterNot { it.startsWith("OPENING BALANCE") }.joinToString("\n")
        val parsed = parser.parse(noOpening)
        assertEquals(TransactionType.INCOME, parsed[0].type)
        assertEquals(TransactionType.EXPENSE, parsed[1].type)
    }

    @Test
    fun `the closing row is the last one`() {
        assertEquals(BigDecimal("44153.00"), StatementBalanceCheck.closingRow(rows)?.balance)
    }

    @Test
    fun `reads the statement headed Account Number, interest period wrapped at a date`() {
        val other = """
            STATEMENT OF AXIS ACCOUNT NUMBER 911010012345678 (30-09-2026 TO 31-12-2026)
            Tran Date Chq No Particulars Debit Credit Balance Init.Br
            OPENING BALANCE            1000.00
            30-09-2026
            UPI/P2M/600000000009/SAMPLE STORE
            /UPI/SAMPLE BANK                100.00             900.00 123
            01-10-2026
            SB:911010012345678:Int.Pd:19-08-2026 to
            30-09-2026                 49.00             949.00 123
            05-10-2026
            POS/SAMPLE
            HYPERMARKET/SAMPLE CITY/051026/13:
            01/600000000010                 9.00             940.00 123
        """.trimIndent()
        assertTrue(parser.canHandle(other))
        val (paid, interest, card) = parser.parse(other)
        assertEquals("SAMPLE HYPERMARKET", card.merchant)
        assertEquals("600000000010", card.reference)
        assertEquals("SAMPLE STORE", paid.merchant)
        assertEquals("5678", paid.accountLast4)
        assertEquals("Interest", interest.merchant)
        assertEquals(TransactionType.INCOME, interest.type)
        assertEquals(BigDecimal("949.00"), interest.balance)
    }
}
