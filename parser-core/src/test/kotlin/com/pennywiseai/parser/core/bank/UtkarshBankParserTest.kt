package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class UtkarshBankParserTest {

    private val parser = UtkarshBankParser()

    @TestFactory
    fun `utkarsh supercard purchases and bill payments`(): List<DynamicTest> {
        val cases = listOf(
            ParserTestCase(
                name = "UPI purchase on SuperCard",
                message = "Dear Customer, your SuperCard 1234 debited for INR 54.00 on 07 Nov 06:29 PM for UPI - 667767717843. To dispute call 18000000000 - Utkarsh SFBL",
                sender = "TX-UTKSPR-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("54.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    accountLast4 = "1234"
                )
            ),
            ParserTestCase(
                name = "Bill payment lowers what the card owes",
                message = "We have received payment of INR 567.85 for your SuperCard ending 1234. Your available limit is now INR 1,834.80 -Utkarsh SFBL",
                sender = "TX-UTKSPR-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("567.85"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    accountLast4 = "1234",
                    isFromCard = false
                )
            ),
            ParserTestCase(
                name = "Older bill payment notice without the card number",
                message = "Dear Customer, we've received your payment of INR 1,000.00 for your SuperCard. Your available limit is now INR 1,132.40 Happy spending! - Utkarsh SFBL",
                sender = "TX-UTKSPR-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1000.00"),
                    currency = "INR",
                    type = TransactionType.INCOME
                )
            )
        )
        return ParserTestUtils.runTestSuite(parser, cases)
    }
}
