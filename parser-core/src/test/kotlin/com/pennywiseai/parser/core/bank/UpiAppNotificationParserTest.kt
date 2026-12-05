package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class UpiAppNotificationParserTest {

    private val parser = UpiAppNotificationParser()

    private fun money(amount: String, type: TransactionType, merchant: String) = ExpectedTransaction(
        amount = BigDecimal(amount), currency = "INR", type = type, merchant = merchant
    )

    @TestFactory
    fun `upi app payment notifications`(): List<DynamicTest> {
        val cases = listOf(
            ParserTestCase("Paid you", "Sample Person paid you ₹112", "GPay",
                money("112", TransactionType.INCOME, "Sample Person")),
            ParserTestCase("Has paid you, under a title", "You've received a payment\nSample Person has paid you ₹51.00\nSample Person has paid you ₹51.00", "GPay",
                money("51.00", TransactionType.INCOME, "Sample Person")),
            ParserTestCase("Has paid you with a note", "You've received a payment\nSAMPLE PERSON A has paid you ₹25.84 for dinner\nSAMPLE PERSON A has paid you ₹25.84 for dinner", "GPay",
                money("25.84", TransactionType.INCOME, "SAMPLE PERSON A")),
            ParserTestCase("Group payment", "New payment in 'trip split'\nSample Person paid you ₹374.33!\nSample Person paid you ₹374.33!", "GPay",
                money("374.33", TransactionType.INCOME, "Sample Person")),
            ParserTestCase("Received from", "You received ₹112.50 from Sample Person", "GPay",
                money("112.50", TransactionType.INCOME, "Sample Person")),
            ParserTestCase("Amount received from", "₹1,000 received from Sample Person\nTap to view", "SuperMoney",
                money("1000", TransactionType.INCOME, "Sample Person")),
            ParserTestCase("You paid", "You paid ₹225 to Sample Cafe", "GPay",
                money("225", TransactionType.EXPENSE, "Sample Cafe")),
            ParserTestCase("Paid to", "₹74 paid to Sample Kitchen using Axis Bank", "SuperMoney",
                money("74", TransactionType.EXPENSE, "Sample Kitchen")),
            ParserTestCase("Payment successful", "Payment of ₹53 to Sample Person was successful", "GPay",
                money("53", TransactionType.EXPENSE, "Sample Person")),
            ParserTestCase("Split request is not a payment", "Sample Person requested ₹53 for Snacks", "GPay", shouldParse = false),
            ParserTestCase("Split bill is not a payment", "Sample Person split a bill of ₹225 with you", "GPay", shouldParse = false),
            ParserTestCase("Group split request", "New split request in 'trip split'\nPay Sample Person ₹45.00\nPay Sample Person ₹45.00", "GPay", shouldParse = false),
            ParserTestCase("Reward", "You earned a reward!\nTap to reveal", "GPay", shouldParse = false),
            ParserTestCase("Failed payment", "Payment of ₹53 to Sample Person failed", "GPay", shouldParse = false),
            ParserTestCase("Cashback", "You won ₹5 cashback", "GPay", shouldParse = false),
        )
        return ParserTestUtils.runTestSuite(parser, cases, handleCases = listOf("GPay" to true, "SuperMoney" to true, "AX-AXISBK-S" to false))
    }
}
