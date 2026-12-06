package com.pennywiseai.tracker.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceholderMerchantTest {

    @Test
    fun `names that say nothing about the payee are placeholders`() {
        listOf(
            "Unknown", "unknown", " UNKNOWN ", "Unknown Merchant", "Unknown Subscription", "Merchant",
            "N/A", "-", "", "  ", "123456789012", "Manual Entry", "Transaction Alert", "Transfer",
            "UPI Payment", "UPI Transaction", "NEFT Transfer", "IMPS Credit", "ATM Withdrawal",
            "ATM - MG Road", "Cash Withdrawal", "Card Transaction", "Debit Card Transaction",
            "Online Purchase", "Online Payment", "POS Transaction", "PoS Purchase", "Bill Payment",
            "Electronic Transfer", "Account Debit", "Cheque Credit", "JioPay Transaction",
            "Transfer via IMPS",
        ).forEach { assertTrue("\"$it\" should be a placeholder", PlaceholderMerchant.matches(it)) }
        assertTrue(PlaceholderMerchant.matches(null))
    }

    @Test
    fun `real payees are not placeholders`() {
        listOf(
            "Swiggy", "Amazon", "Google Pay", "Asha K", "Sample Stores", "Netflix", "Uber India",
            "Unknownland Cafe", "Bank of Sample Canteen", "Cards and Gifts", "merchant.sample@upi",
        ).forEach { assertFalse("\"$it\" should be a real payee", PlaceholderMerchant.matches(it)) }
    }
}
