package com.pennywiseai.tracker.data.manager

import android.content.Context
import android.content.SharedPreferences
import com.pennywiseai.tracker.data.database.PennyWiseDatabase
import com.pennywiseai.tracker.data.database.dao.SubscriptionDao
import com.pennywiseai.tracker.data.database.entity.SubscriptionEntity
import com.pennywiseai.tracker.data.database.withTransaction
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class MandateSubscriptionCleanupTest {

    private val subscriptions = mockk<SubscriptionDao>(relaxed = true)
    private val database = mockk<PennyWiseDatabase> { every { subscriptionDao() } returns subscriptions }
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private val context = mockk<Context> { every { getSharedPreferences(any(), any()) } returns prefs }

    private fun row(id: Long, body: String?, bank: String? = "State Bank of India", paid: LocalDate? = null) =
        SubscriptionEntity(
            id = id, merchantName = "Sample", amount = BigDecimal("14500"), nextPaymentDate = null,
            bankName = bank, smsBody = body, lastPaidAt = paid,
        )

    @Before
    fun setUp() {
        mockkStatic("com.pennywiseai.tracker.data.database.RoomCompatKt")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        every { prefs.getBoolean(any(), any()) } returns false
    }

    @After
    fun tearDown() = unmockkStatic("com.pennywiseai.tracker.data.database.RoomCompatKt")

    @Test
    fun `only never-paid rows from messages that announce no subscription go`() = runTest {
        val oneTime = "UPI-Mandate successfully created towards Sample Limited for Rs14500.00 -SBI"
        every { subscriptions.getAllSubscriptions() } returns flowOf(
            listOf(
                row(1, oneTime),
                row(2, "Dear Customer, You have received a UPI-Mandate collect request from Sample Limited for Rs.14500.00. Login into Google Pay application to authorize. -SBI"),
                row(3, "Your UPI-Mandate for Rs.149.00 is successfully created towards Sample Music from A/c No: XXXXXX1234. UMN:abc123@oksbi. -SBI"),
                row(4, null, bank = null),
                row(5, oneTime, paid = LocalDate.of(2026, 12, 1)),
                row(6, oneTime, bank = "HDFC Bank"),
            )
        )
        MandateSubscriptionCleanup(context, database).runOnce()

        coVerify(exactly = 1) { subscriptions.deleteSubscriptionById(1) }
        coVerify(exactly = 1) { subscriptions.deleteSubscriptionById(2) }
        coVerify(exactly = 2) { subscriptions.deleteSubscriptionById(any()) }
    }

    @Test
    fun `it runs only once`() = runTest {
        every { prefs.getBoolean(any(), any()) } returns true
        MandateSubscriptionCleanup(context, database).runOnce()
        coVerify(exactly = 0) { subscriptions.getAllSubscriptions() }
    }
}
