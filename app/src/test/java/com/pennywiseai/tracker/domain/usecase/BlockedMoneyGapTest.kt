package com.pennywiseai.tracker.domain.usecase

import com.pennywiseai.parser.core.FundsHold
import com.pennywiseai.tracker.data.database.entity.AccountBalanceEntity
import com.pennywiseai.tracker.data.database.entity.TransactionEntity
import com.pennywiseai.tracker.data.database.entity.TransactionType
import com.pennywiseai.tracker.data.repository.AccountBalanceRepository
import com.pennywiseai.tracker.data.repository.BlockedMoneyReader
import com.pennywiseai.tracker.data.repository.TransactionRepository
import com.pennywiseai.tracker.utils.BlockedMoney
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDateTime

/** 10000 stated, 3000 blocked, a 100 purchase leaves 6900; it's let go, and a 50 purchase leaves 9850. */
class BlockedMoneyGapTest {
    private val start = LocalDateTime.of(2026, 1, 1, 12, 0)

    private fun purchase(id: Long, day: Long, amount: String, after: String) = TransactionEntity(
        id = id, amount = BigDecimal(amount), merchantName = "Synthetic", category = "Others",
        transactionType = TransactionType.EXPENSE, dateTime = start.plusDays(day), transactionHash = "h$id",
        bankName = "Sample Bank", accountNumber = "1234", currency = "INR", balanceAfter = BigDecimal(after)
    )

    private fun stated(id: Long, tx: TransactionEntity?, balance: String) = AccountBalanceEntity(
        id = id, bankName = "Sample Bank", accountLast4 = "1234", balance = BigDecimal(balance),
        timestamp = tx?.dateTime ?: start, transactionId = tx?.id, sourceType = tx?.let { "TRANSACTION" }, currency = "INR"
    )

    private val blockedIn = purchase(1, 2, "100", "6900")
    private val releasedIn = purchase(2, 9, "50", "9850")
    private val hold = BlockedMoney.Hold(FundsHold(BigDecimal("3000"), "INR", "1234", "Sample Store", null), start.plusDays(1))

    private fun useCase(rows: List<TransactionEntity>, holds: List<BlockedMoney.Hold>): DetectBalanceDiscrepancyUseCase {
        val history = rows.map { stated(it.id + 1, it, it.balanceAfter!!.toPlainString()) }.reversed() + stated(1, null, "10000")
        val balances = mockk<AccountBalanceRepository> {
            coEvery { getBalanceHistoryForAccount(any(), any()) } returns history
            coEvery { getAllLatestBalancesOnce() } returns history.take(1)
        }
        val transactions = mockk<TransactionRepository> {
            coEvery { getTransactionById(any()) } answers { rows.find { it.id == firstArg<Long>() } }
            every { getTransactionsBetweenDates(any<LocalDateTime>(), any<LocalDateTime>()) } returns flowOf(rows)
            every { getTransactionsByAccountAndDateRange(any(), any(), any(), any()) } answers {
                flowOf(rows.filter { it.dateTime >= arg<LocalDateTime>(2) && it.dateTime <= arg<LocalDateTime>(3) })
            }
        }
        val reader = mockk<BlockedMoneyReader> { coEvery { holds(any(), any(), any()) } returns holds }
        return DetectBalanceDiscrepancyUseCase(balances, transactions, reader)
    }

    @Test
    fun `blocked and released money is no gap`() = runBlocking {
        val check = useCase(listOf(blockedIn, releasedIn), listOf(hold))
        assertNull(check.execute(blockedIn))
        assertNull(check.execute(releasedIn))
    }

    @Test
    fun `without a hold both are gaps`() = runBlocking {
        val check = useCase(listOf(blockedIn, releasedIn), emptyList())
        assertEquals(0, BigDecimal("-3000").compareTo(check.execute(blockedIn)!!.delta))
        assertEquals(0, BigDecimal("3000").compareTo(check.execute(releasedIn)!!.delta))
    }

    @Test
    fun `it shows as blocked until it comes back or is paid`() = runBlocking {
        val now = start.plusDays(10)
        assertEquals(listOf(hold), useCase(listOf(blockedIn), listOf(hold)).blockedNow("Sample Bank", "1234", now))
        assertEquals(emptyList<BlockedMoney.Hold>(), useCase(listOf(blockedIn, releasedIn), listOf(hold)).blockedNow("Sample Bank", "1234", now))
        val paid = purchase(3, 5, "3000", "6900")
        assertEquals(emptyList<BlockedMoney.Hold>(), useCase(listOf(blockedIn, paid), listOf(hold)).blockedNow("Sample Bank", "1234", now))
        assertNull(useCase(listOf(blockedIn, paid), listOf(hold)).execute(paid))
    }
}
