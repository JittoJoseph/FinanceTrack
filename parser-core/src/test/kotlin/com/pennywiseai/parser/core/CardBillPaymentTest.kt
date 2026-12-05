package com.pennywiseai.parser.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class CardBillPaymentTest {

    private fun txn(merchant: String?, type: TransactionType = TransactionType.EXPENSE, isFromCard: Boolean = false, body: String = "") =
        ParsedTransaction(
            amount = BigDecimal("500"), type = type, merchant = merchant, reference = null,
            accountLast4 = "1234", balance = null, smsBody = body, sender = "AX-BANK-S",
            timestamp = 0L, bankName = "Sample Bank", isFromCard = isFromCard
        )

    @Test
    fun `bank debits paying a card bill are bill payments`() {
        assertTrue(CardBillPayment.isBillPayment(txn("Utkarsh SuperCard R")))
        assertTrue(CardBillPayment.isBillPayment(txn("HDFC Credit Card Bill")))
        assertTrue(CardBillPayment.isBillPayment(txn("CC Payment")))
    }

    @Test
    fun `the card's own payment-received notice is one too`() {
        assertTrue(CardBillPayment.isBillPayment(txn(null, TransactionType.INCOME,
            body = "We have received payment of INR 500.00 for your SuperCard ending 1234.")))
        assertFalse(CardBillPayment.isBillPayment(txn(null, TransactionType.INCOME,
            body = "Refund of INR 500.00 credited to your card ending 1234 from Sample Mart")))
        assertFalse(CardBillPayment.isBillPayment(txn(null, TransactionType.INCOME,
            body = "You have received payment of Rs 500 from Sample Person in A/c XX1234")))
    }

    @Test
    fun `ordinary spends, income and card-side rows are not`() {
        assertFalse(CardBillPayment.isBillPayment(txn("Sample Mart")))
        assertFalse(CardBillPayment.isBillPayment(txn(null)))
        assertFalse(CardBillPayment.isBillPayment(txn("Credit Card Refund", type = TransactionType.INCOME)))
        assertFalse(CardBillPayment.isBillPayment(txn("SuperCard purchase", isFromCard = true)))
    }
}
