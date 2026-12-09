package com.pennywiseai.tracker.data.repository

import com.pennywiseai.tracker.data.database.dao.BudgetDao
import com.pennywiseai.tracker.data.database.dao.CategoryDao
import com.pennywiseai.tracker.data.database.dao.TransactionSplitDao
import com.pennywiseai.tracker.data.database.entity.BudgetEntity
import com.pennywiseai.tracker.data.database.entity.BudgetImpactType
import com.pennywiseai.tracker.data.database.entity.BudgetPeriodType
import com.pennywiseai.tracker.data.database.entity.BudgetWithCategories
import com.pennywiseai.tracker.data.database.entity.CategoryEntity
import com.pennywiseai.tracker.data.database.entity.TransactionEntity
import com.pennywiseai.tracker.data.database.entity.TransactionType
import com.pennywiseai.tracker.data.database.entity.TransactionWithSplits
import com.pennywiseai.tracker.data.preferences.UserPreferencesRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

/** A "track all expenses" budget's spent figure matches Home's "Spent this month". */
class BudgetTrackAllTotalTest {

    private val today = LocalDate.now()
    private var counter = 0L

    private fun tx(
        amount: String,
        category: String,
        type: TransactionType = TransactionType.EXPENSE,
        excluded: Boolean = false,
        impact: BudgetImpactType? = null,
    ) = TransactionWithSplits(
        TransactionEntity(
            id = ++counter,
            amount = BigDecimal(amount),
            merchantName = "Sample $counter",
            category = category,
            transactionType = type,
            dateTime = today.atTime(10, 0),
            transactionHash = "synthetic-$counter",
            excludedFromAnalytics = excluded,
            budgetImpactType = impact,
        ),
        emptyList(),
    )

    private fun spent(rows: List<TransactionWithSplits>, cardsAsExpense: Boolean = false): BigDecimal = runBlocking {
        val budget = BudgetEntity(
            id = 1,
            name = "Monthly Budget",
            limitAmount = BigDecimal("5000"),
            periodType = BudgetPeriodType.MONTHLY,
            startDate = today.withDayOfMonth(1),
            endDate = today.withDayOfMonth(today.lengthOfMonth()),
            currency = "INR",
        )
        val budgets = mockk<BudgetDao> {
            every { getActiveBudgetsWithCategories() } returns flowOf(listOf(BudgetWithCategories(budget, emptyList())))
        }
        val splits = mockk<TransactionSplitDao> {
            every { getTransactionsWithSplitsFiltered(any(), any(), any()) } returns flowOf(rows)
        }
        val prefs = mockk<UserPreferencesRepository> {
            every { budgetCycleStartDay } returns flowOf(1)
            every { countCreditCardAsExpense } returns flowOf(cardsAsExpense)
        }
        val categories = mockk<CategoryDao> {
            coEvery { getAllCategoriesList() } returns listOf(
                CategoryEntity(id = 1, name = "Education", color = "#000000"),
                CategoryEntity(id = 2, name = "College fund", color = "#000000", parentId = 1),
                CategoryEntity(id = 3, name = "Food & Dining", color = "#000000"),
            )
        }
        BudgetGroupRepository(budgets, splits, prefs, categories)
            .getGroupSpending(today.year, today.monthValue, "INR")
            .first().groups.single().totalActual
    }

    @Test
    fun `a sub-category's spend counts once, not again in its parent`() {
        val total = spent(listOf(tx("1300", "College fund"), tx("630", "Food & Dining")))
        assertEquals(0, BigDecimal("1930").compareTo(total))
    }

    @Test
    fun `excluded rows and refunds come off, as on Home`() {
        val total = spent(
            listOf(
                tx("630", "Food & Dining"),
                tx("500", "Food & Dining", excluded = true),
                tx("100", "Food & Dining", type = TransactionType.INCOME, impact = BudgetImpactType.DEDUCT_SPENT),
            )
        )
        assertEquals(0, BigDecimal("530").compareTo(total))
    }

    @Test
    fun `card spend and investments count as Home counts them`() {
        val rows = listOf(
            tx("630", "Food & Dining"),
            tx("400", "Shopping", type = TransactionType.CREDIT),
            tx("1000", "Investments", type = TransactionType.INVESTMENT),
        )
        assertEquals(0, BigDecimal("630").compareTo(spent(rows)))
        assertEquals(0, BigDecimal("1030").compareTo(spent(rows, cardsAsExpense = true)))
    }

    @Test
    fun `the shared total leaves out excluded refunds too`() = runBlocking {
        val rows = listOf(
            tx("630", "Food & Dining"),
            tx("100", "Others", type = TransactionType.INCOME, impact = BudgetImpactType.DEDUCT_SPENT, excluded = true),
        )
        assertEquals(0, BigDecimal("630").compareTo(trackAllSpent(rows, countCreditAsExpense = false)))
    }
}
