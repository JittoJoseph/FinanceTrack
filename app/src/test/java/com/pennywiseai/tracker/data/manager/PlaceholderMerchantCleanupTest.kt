package com.pennywiseai.tracker.data.manager

import android.content.Context
import android.content.SharedPreferences
import com.pennywiseai.tracker.data.database.PennyWiseDatabase
import com.pennywiseai.tracker.data.database.dao.CategoryDao
import com.pennywiseai.tracker.data.database.dao.MerchantAliasDao
import com.pennywiseai.tracker.data.database.dao.MerchantMappingDao
import com.pennywiseai.tracker.data.database.dao.RuleDao
import com.pennywiseai.tracker.data.database.dao.TransactionDao
import com.pennywiseai.tracker.data.database.entity.CategoryEntity
import com.pennywiseai.tracker.data.database.entity.MerchantAliasEntity
import com.pennywiseai.tracker.data.database.entity.MerchantMappingEntity
import com.pennywiseai.tracker.data.database.entity.RuleEntity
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

class PlaceholderMerchantCleanupTest {

    private val transactions = mockk<TransactionDao>(relaxed = true)
    private val mappings = mockk<MerchantMappingDao>(relaxed = true)
    private val aliases = mockk<MerchantAliasDao>(relaxed = true)
    private val rules = mockk<RuleDao>(relaxed = true)
    private val categories = mockk<CategoryDao>()
    private val database = mockk<PennyWiseDatabase> {
        every { transactionDao() } returns transactions
        every { merchantMappingDao() } returns mappings
        every { merchantAliasDao() } returns aliases
        every { ruleDao() } returns rules
        every { categoryDao() } returns categories
    }
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private val context = mockk<Context> { every { getSharedPreferences(any(), any()) } returns prefs }

    private fun rule(id: String) = mockk<RuleEntity> { every { this@mockk.id } returns id }

    @Before
    fun setUp() {
        mockkStatic("com.pennywiseai.tracker.data.database.RoomCompatKt")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        every { prefs.getBoolean(any(), any()) } returns false
        coEvery { categories.getAllCategoriesList() } returns listOf(
            CategoryEntity(name = "Others", color = "#000000", isSystem = true),
            CategoryEntity(name = "Food & Dining", color = "#000000", isSystem = true),
        )
        coEvery { mappings.getAllMappingsList() } returns listOf(
            MerchantMappingEntity(merchantName = "Unknown", category = "Food & Dining"),
            MerchantMappingEntity(merchantName = "Swiggy", category = "Food & Dining"),
        )
        coEvery { aliases.getAllAliasesList() } returns listOf(
            MerchantAliasEntity(merchantName = "UPI Payment", alias = "Corner Shop"),
            MerchantAliasEntity(merchantName = "Sample Stores", alias = "Sample"),
        )
        every { rules.getAllRules() } returns flowOf(listOf(rule("merchant-tags:unknown"), rule("merchant-tags:swiggy")))
        coEvery { transactions.getMovableMerchantRowIds("Unknown", "Food & Dining", listOf("EXPENSE")) } returns listOf(1L, 2L)
    }

    @After
    fun tearDown() = unmockkStatic("com.pennywiseai.tracker.data.database.RoomCompatKt")

    @Test
    fun `what an unknown merchant spread is put back, and real merchants are left alone`() = runTest {
        PlaceholderMerchantCleanup(context, database).runOnce()

        coVerify { transactions.moveCategory(listOf(1L, 2L), from = "Food & Dining", to = "Others") }
        coVerify { mappings.deleteMapping("Unknown") }
        coVerify(exactly = 0) { mappings.deleteMapping("Swiggy") }
        coVerify(exactly = 0) { transactions.getMovableMerchantRowIds("Swiggy", any(), any()) }
        coVerify { aliases.deleteAlias("UPI Payment") }
        coVerify(exactly = 0) { aliases.deleteAlias("Sample Stores") }
        coVerify { rules.deleteRuleById("merchant-tags:unknown") }
        coVerify(exactly = 0) { rules.deleteRuleById("merchant-tags:swiggy") }
    }

    @Test
    fun `it runs only once`() = runTest {
        every { prefs.getBoolean(any(), any()) } returns true
        PlaceholderMerchantCleanup(context, database).runOnce()
        coVerify(exactly = 0) { mappings.getAllMappingsList() }
    }
}
