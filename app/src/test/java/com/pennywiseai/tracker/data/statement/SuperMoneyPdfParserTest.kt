package com.pennywiseai.tracker.data.statement

import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class SuperMoneyPdfParserTest {

    private val parser = SuperMoneyPdfParser()

    private val text = """
        Transaction History
        1 September 2026 to 4 November 2026
        Name Bank Amount Date Status
        Sample Cafe Utkarsh XX95 -225.00 8 November 2026 SUCCESS
        Utkarsh SuperCard Repayment Axis 1234 -1000.00 1 November 2026 SUCCESS
        Sample Cloud SBI XXXXXX5678 +2.00 3 October 2026 SUCCESS
        Sample Bus Utkarsh XX95 327.00 24 October 2026 FAILED
        A Very Long Shop
        Name Utkarsh XX95 -48.00 30 October 2026 SUCCESS
    """.trimIndent()

    @Test
    fun `claims super money statements`() {
        assertTrue(parser.canHandle(text))
    }

    @Test
    fun `reads rows, skips failed ones, joins split rows`() {
        val rows = parser.parse(text)
        assertEquals(4, rows.size)
        with(rows[0]) {
            assertEquals("Sample Cafe", merchant)
            assertEquals(TransactionType.CREDIT, type)
            assertEquals(BigDecimal("225.00"), amount)
            assertEquals("Utkarsh Bank", bankName)
            assertEquals("95", accountLast4)
        }
        with(rows[1]) {
            assertEquals(TransactionType.EXPENSE, type)
            assertEquals("Axis Bank", bankName)
            assertEquals("1234", accountLast4)
        }
        with(rows[2]) {
            assertEquals(TransactionType.INCOME, type)
            assertEquals("State Bank of India", bankName)
            assertEquals("5678", accountLast4)
        }
        assertEquals("A Very Long Shop Name", rows[3].merchant)
    }
}
