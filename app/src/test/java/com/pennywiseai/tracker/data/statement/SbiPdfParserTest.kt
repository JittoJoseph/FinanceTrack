package com.pennywiseai.tracker.data.statement

import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** Made-up rows in the layout SBI's statement PDF extracts to; no real names or numbers. */
class SbiPdfParserTest {

    private val parser = SbiPdfParser()

    private val text = """
        Account Summary
        Welcome:
        Mr. SAMPLE  PERSON
        Date of Statement : 05-12-2026
        :CIF Number
        :Account Number
        11112222333
        44445555666
        REGULAR SB NCHQ-INDIVIDUALS
        STATEMENT OF ACCOUNT
         State Bank of India
        Balance
        25/06/2026 25/06/2026 INTEREST CREDIT - - 154.00 24,547.00
        30/06/2026 30/06/2026 CASH WITHDRAWAL SELF   AT
        01234 SAMPLE  TOWN
        - 15,000.00 - 9,547.00
        04/07/2026 04/07/2026
        WDL TFR
        UPI/DR/618591357245/SAMPLE
        CAFE/SBIN/samplecafe/UP
        0097695162091 AT 01234 SAMPLE
        TOWN
        - 250.00 - 9,297.00
        1Page no.
        Balance
        10/07/2026 10/07/2026
        DEP TFR
        UPI/CR/655702936304/ASHA
        /KLGB/asha12/UPI
        0097736162097 AT 01234 SAMPLE
        TOWN
        - - 100.00 9,397.00
        16/07/2026 16/07/2026
        ATM WDL   ATM CASH
        4091655686   SAMPLE
        ONSITE   TOWN
        - 3,000.00 - 6,397.00
        04/09/2026 04/09/2026
        DEP TFR
        NEFT*HDFC0000240*HDFCH01237722712*SAMPLE CORP
        0099509044300 AT 01234 SAMPLE
        TOWN
        - - 7,880.00 14,277.00
        05/11/2026 05/11/2026
        POS ATM PURCH
        OTHPOS630912179992SAMPLE FUELS TOWN
        - 200.00 - 14,077.00
        08/09/2026 08/09/2026
        CEMTEX DEP
        UPI/DRC/624936680924/0609202
        6/29131
        - - 9.00 14,086.00
        05/12/2026 05/12/2026
        CSH DEP (CDM)    SELF SBI
        S5NW070727621 SAMPLE TOWN
        - - 5,000.00 19,086.00
        Statement Summary : 01-04-2026 To 05-12-2026
    """.trimIndent()

    @Test
    fun `recognises an SBI statement and nothing else`() {
        assertTrue(parser.canHandle(text))
        assertFalse(parser.canHandle("Google Pay statement\n01 Nov 2026 Paid to Sample Cafe ₹250"))
    }

    @Test
    fun `reads every row, its direction and its running balance`() {
        val rows = parser.parse(text)
        assertEquals(9, rows.size)
        assertEquals(listOf("154.00", "15000.00", "250.00", "100.00", "3000.00", "7880.00", "200.00", "9.00", "5000.00"),
            rows.map { it.amount.toPlainString() })
        assertEquals(
            listOf(TransactionType.INCOME, TransactionType.EXPENSE, TransactionType.EXPENSE, TransactionType.INCOME,
                TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.INCOME),
            rows.map { it.type }
        )
        assertEquals(0, BigDecimal("19086.00").compareTo(rows.last().balance))
        assertTrue(rows.all { it.bankName == "State Bank of India" && it.sender == SBI_PDF_SENDER })
    }

    @Test
    fun `account is the second number in the header, after the CIF`() {
        assertTrue(parser.parse(text).all { it.accountLast4 == "5666" })
    }

    @Test
    fun `UPI rows carry the name and the reference the SMS and Google Pay share`() {
        val rows = parser.parse(text)
        val paid = rows[2]
        assertEquals("SAMPLE CAFE", paid.merchant)
        assertEquals("618591357245", paid.reference)
        val received = rows[3]
        assertEquals("ASHA", received.merchant)
        assertEquals("655702936304", received.reference)
    }

    @Test
    fun `other kinds get a plain name`() {
        val rows = parser.parse(text)
        assertEquals("Interest", rows[0].merchant)
        assertEquals("Cash withdrawal", rows[4].merchant)
        assertEquals("SAMPLE CORP", rows[5].merchant)
        assertEquals("HDFCH01237722712", rows[5].reference)
        assertEquals("SAMPLE FUELS TOWN", rows[6].merchant)
        assertEquals("UPI refund", rows[7].merchant)
        assertEquals("Cash deposit", rows[8].merchant)
    }

    @Test
    fun `the branch suffix and page breaks stay out of the description`() {
        val rows = parser.parse(text)
        assertFalse(rows[2].smsBody.contains("0097695162091"))
        assertFalse(rows[3].smsBody.contains("Page no"))
    }

    @Test
    fun `a statement with no account number leaves it unknown`() {
        val noHeader = text.lines().filterNot { it.trim().matches(Regex("""\d{11}""")) }.joinToString("\n")
        assertNull(parser.parse(noHeader).first().accountLast4)
    }
}
