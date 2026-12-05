package com.pennywiseai.tracker.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfTransferTest {

    @Test
    fun `payee that is the account holder is a self transfer`() {
        assertTrue(SelfTransfer.isToSelf("ASHA  MENON", "Asha Menon"))
        assertTrue(SelfTransfer.isToSelf("Ms. ASHAMENON", "Asha Menon"))
        assertTrue(SelfTransfer.isToSelf("Asha  Menon", "Asha"))
    }

    @Test
    fun `other payees and placeholder names are not`() {
        assertFalse(SelfTransfer.isToSelf("Sample Person", "Asha Menon"))
        assertFalse(SelfTransfer.isToSelf("Mr MENON  THOMAS", "Asha Menon"))
        assertFalse(SelfTransfer.isToSelf("Anyone", "User"))
        assertFalse(SelfTransfer.isToSelf("Anyone", ""))
    }
}
