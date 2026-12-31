package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.*
import java.math.BigDecimal

class AxisBankParserTest {
    @TestFactory
    fun `test Axis Bank Parser comprehensive test suite`(): List<DynamicTest> {
        val parser = AxisBankParser()

        ParserTestUtils.printTestHeader(
            parserName = "Axis Bank",
            bankName = parser.getBankName(),
            currency = parser.getCurrency()
        )

        val testCases = listOf(
            // Credit card "Spent" transactions
            ParserTestCase(
                name = "Credit Card Spent - Swiggy",
                message = """Spent INR 131
Axis Bank Card no. XX0818
05-10-25 09:43:27 IST
Swiggy Limi
Avl Limit: INR 217162.72
Not you? SMS BLOCK 0818 to 919951860002""",
                sender = "AX-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("131"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.CREDIT,
                    merchant = "Swiggy",
                    accountLast4 = "0818",
                    isFromCard = true,
                    creditLimit = BigDecimal("217162.72")
                )
            ),

            ParserTestCase(
                name = "Credit Card Spent - Amazon",
                message = """Spent INR 1299.00
Axis Bank Card no. XX5678
12-10-25 14:30:15 IST
Amazon Pay
Avl Limit: INR 50000.00
Not you? SMS BLOCK 5678 to 919951860002""",
                sender = "AX-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1299.00"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.CREDIT,
                    merchant = "Amazon",
                    accountLast4 = "5678",
                    isFromCard = true,
                    creditLimit = BigDecimal("50000.00")
                )
            ),

            ParserTestCase(
                name = "Credit Card Spent - Avenue Supermarts (format 2)",
                message = """Spent
Card no. XX7441
INR 562
01-09-25 12:04:18
AVENUE SUPE
Avl Lmt INR 5120.87
SMS BLOCK 7441 to 919951860002, if not you - Axis Bank""",
                sender = "CP-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("562"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.CREDIT,
                    merchant = "AVENUE",  // cleanMerchantName converts ALL_CAPS -> Proper Case, but single words stay uppercase
                    accountLast4 = "7441",
                    isFromCard = true,
                    creditLimit = BigDecimal("5120.87")
                )
            ),

            ParserTestCase(
                name = "Credit Card Spent - Blinkit (Format 1 with IST)",
                message = """Spent INR 174
Axis Bank Card no. XX7441
13-09-25 21:35:56 IST
Blinkit
Avl Limit: INR 6652.78
Not you? SMS BLOCK 7441 to 919951860002""",
                sender = "JX-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("174"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.CREDIT,
                    merchant = "Blinkit",
                    accountLast4 = "7441",
                    isFromCard = true,
                    creditLimit = BigDecimal("6652.78")
                )
            ),

            ParserTestCase(
                name = "Credit Card Spent - Blinkit (Format 2 without IST)",
                message = """Spent
Card no. XX7441
INR 207
01-09-25 14:10:35
Blinkit
Avl Lmt INR 4632.87
SMS BLOCK 7441 to 919951860002, if not you - Axis Bank""",
                sender = "AX-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("207"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.CREDIT,
                    merchant = "Blinkit",
                    accountLast4 = "7441",
                    isFromCard = true,
                    creditLimit = BigDecimal("4632.87")
                )
            ),

            // Format 3: merchant follows "IST at" and ends with a period
            ParserTestCase(
                name = "Credit Card Spent - Swiggy (Format 3 with IST at)",
                message = "Spent INR 623 \nusing Axis Bank Credit Card no. XX1234 on 24-10-26 17:31:29 IST at \nSWIGGY FOOD. \nAvl limit: INR 50376.49. Not you? SMS BLOCK 1234 to +919951860002.",
                sender = "AX-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("623"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.CREDIT,
                    merchant = "SWIGGY FOOD",
                    accountLast4 = "1234",
                    isFromCard = true,
                    creditLimit = BigDecimal("50376.49")
                )
            ),

            ParserTestCase(
                name = "Credit Card Spent - Blinkit (Format 3 single line)",
                message = "Spent INR 1568 using Axis Bank Credit Card no. XX1234 on 24-10-26 11:07:10 IST at BLINKIT. Avl limit: INR 50999.49. Not you? SMS BLOCK 1234 to +919951860002.",
                sender = "AX-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1568"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.CREDIT,
                    merchant = "BLINKIT",
                    accountLast4 = "1234",
                    isFromCard = true,
                    creditLimit = BigDecimal("50999.49")
                )
            ),

            ParserTestCase(
                name = "Credit Card Spent - BPCL Petrol",
                message = """Spent INR 500
Axis Bank Card no. XX6018
22-09-25 09:03:41 IST
BPCL ARUNAA
Avl Limit: INR 17131.47
Not you? SMS BLOCK 6018 to 919951860002""",
                sender = "CP-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("500"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.CREDIT,
                    merchant = "BPCL ARUNAA",
                    accountLast4 = "6018",
                    isFromCard = true,
                    creditLimit = BigDecimal("17131.47")
                )
            ),

            ParserTestCase(
                name = "Credit Card Spent - JSK Fuel Station",
                message = """Spent INR 500
Axis Bank Card no. XX6018
13-09-25 13:08:07 IST
JSK FUEL ST
Avl Limit: INR 6826.78
Not you? SMS BLOCK 6018 to 919951860002""",
                sender = "JX-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("500"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.CREDIT,
                    merchant = "JSK FUEL ST",
                    accountLast4 = "6018",
                    isFromCard = true,
                    creditLimit = BigDecimal("6826.78")
                )
            ),

            // ATM withdrawals
            ParserTestCase(
                name = "ATM Withdrawal - Axis Bank Location",
                message = "INR 2000.00 debited from A/c no. XX589034 on AXIS BANK L 04-11-2025 16:06:39 IST. Avl bal: INR 98919.81. Not you? SMS BLOCKCARD XX0192 to +919951860002 - Axis Bank",
                sender = "JD-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("2000.00"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.EXPENSE,
                    merchant = "ATM",
                    accountLast4 = "9034",
                    balance = BigDecimal("98919.81")
                )
            ),

            // Debit card transactions - Issue #120
            ParserTestCase(
                name = "Debit Card - BURGRILL",
                message = "INR 209.00 debited from A/c no. XXxxxxy on BURGRILL 04-12-2025 13:13:27 IST. Avl bal: INR xxxxxxx. Not you? SMS BLOCKCARD XX0023 to +919951860002 - Axis Bank",
                sender = "JD-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("209.00"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.EXPENSE,
                    merchant = "BURGRILL",
                    accountLast4 = null
                )
            ),

            ParserTestCase(
                name = "Debit Card - Restaurant",
                message = "INR 1028.00 debited from A/c no. XXxxxxy on RESTAURANT XY 02-12-2025 20:38:23 IST. Avl bal: INR xxxxxxx. Not you? SMS BLOCKCARD XX0023 to +919951860002 - Axis Bank",
                sender = "JD-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1028.00"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.EXPENSE,
                    merchant = "RESTAURANT XY",
                    accountLast4 = null
                )
            ),

            ParserTestCase(
                name = "Debit Card - Numeric Account Pattern",
                message = "INR 500.00 debited from A/c no. XX312225 on MERCHANT ABC 02-12-2025 20:38:23 IST. Avl bal: INR 10000.00. Not you? SMS BLOCKCARD XX0023 to +919951860002 - Axis Bank",
                sender = "JD-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("500.00"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.EXPENSE,
                    merchant = "MERCHANT ABC",
                    accountLast4 = "2225",
                    balance = BigDecimal("10000.00")
                )
            )
        )

        val handleCases: List<Pair<String, Boolean>> = listOf(
            "AX-AXISBK-S" to true,
            "JD-AXISBK-S" to true,
            "CP-AXISBK-S" to true,
            "JX-AXISBK-S" to true,
            "AX-AXISBANK-S" to true,
            "AX-AXIS-S" to true,
            "AXISBK" to true,
            "AXISBANK" to true,
            "AXIS" to true,
            "HDFC" to false,
            "SBI" to false,
            "" to false
        )

        val result =
            return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "Axis Bank Parser Tests")

    }

    @TestFactory
    fun `axis parser skips account-opening funding notice`(): List<DynamicTest> {
        val cases = listOf(
            ParserTestCase(
                name = "Initial funding (money not moved yet)",
                message = "Initial funding for Axis Bank Easy Access Savings A/c application has been successful. On A/c activation, INR 10000.00 will be credited to your A/c.",
                sender = "AX-AXISBK-S",
                shouldParse = false
            )
        )
        return ParserTestUtils.runTestSuite(AxisBankParser(), cases)
    }

    @TestFactory
    fun `axis parser reads card purchase reversals as money back`(): List<DynamicTest> {
        val cases = listOf(
            ParserTestCase(
                name = "Verification hold reversed",
                message = "INR 108.25 was reversed in Axis Bank A/c no. XX123456 on 30-09-2026 12:36:25. Info- PUR/SAMPLE STORE  SINGAPORE/SINGAPORE/SINGAPORE/Seq No 627312231708.",
                sender = "VK-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("108.25"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.INCOME,
                    merchant = "SAMPLE STORE  SINGAPORE",
                    accountLast4 = "3456"
                )
            )
        )
        return ParserTestUtils.runTestSuite(AxisBankParser(), cases)
    }

    @TestFactory
    fun `axis debit card merchant with a store code`(): List<DynamicTest> {
        val cases = listOf(
            ParserTestCase(
                name = "Descriptor with asterisk and digits",
                message = "INR 1906.06 debited from A/c no. XX123456 on SAMPLESHOP* 59 03-10-2026 06:23:26 IST. Avl bal: INR 13935.58. Not you? SMS BLOCKCARD XX1111 to +910000000000 - Axis Bank",
                sender = "VM-AXISBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1906.06"),
                    currency = "INR",
                    type = com.pennywiseai.parser.core.TransactionType.EXPENSE,
                    merchant = "SAMPLESHOP",
                    accountLast4 = "3456"
                )
            )
        )
        return ParserTestUtils.runTestSuite(AxisBankParser(), cases)
    }

    @TestFactory
    fun `blocked funds are not a transaction`(): List<DynamicTest> = ParserTestUtils.runTestSuite(
        AxisBankParser(),
        listOf(ParserTestCase(name = "UPI mandate hold", message = HOLD, sender = "VM-AXISBK-S", shouldParse = false))
    )

    @Test
    fun `blocked funds are read as a hold`() {
        val hold = AxisBankParser().parseFundsHold(HOLD)!!
        Assertions.assertEquals(BigDecimal("2500.00"), hold.amount)
        Assertions.assertEquals("INR", hold.currency)
        Assertions.assertEquals("1234", hold.accountLast4)
        Assertions.assertEquals("SAMPLE STORE", hold.merchant)
        Assertions.assertEquals("abc0123456789@sampleupi", hold.umn)
        Assertions.assertTrue(hold.isEndedBy("UPI mandate abc0123456789@sampleupi has been revoked - Axis Bank"))
        Assertions.assertFalse(hold.isEndedBy("UPI mandate other@sampleupi has been revoked - Axis Bank"))
        val registrar = "Informed your Bnk. to unblk Rs. 2500.00 for SAMPLE IPO applno TEST0000 due to non-allotment."
        Assertions.assertTrue(hold.isEndedBy(registrar))
        Assertions.assertFalse(hold.isEndedBy(registrar.replace("2500", "2600")))
        Assertions.assertFalse(hold.isEndedBy(registrar.replace("SAMPLE", "OTHER")))
        Assertions.assertNull(AxisBankParser().parseFundsHold("Your Axis Bank Card no. XX1234 has been blocked."))
    }

    private companion object {
        const val HOLD = "UPI mandate has been successfully created towards SAMPLE STORE for INR 2,500.00. " +
            "Funds blocked from A/c no. XX1234. abc0123456789@sampleupi - Axis Bank"
    }
}
