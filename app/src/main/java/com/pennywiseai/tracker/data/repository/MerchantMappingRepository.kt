package com.pennywiseai.tracker.data.repository

import com.pennywiseai.tracker.data.database.dao.MerchantMappingDao
import com.pennywiseai.tracker.data.database.entity.MerchantMappingEntity
import com.pennywiseai.tracker.utils.PlaceholderMerchant
import kotlinx.coroutines.flow.Flow
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MerchantMappingRepository @Inject constructor(
    private val merchantMappingDao: MerchantMappingDao
) {
    
    /**
     * The category remembered for [merchantName]. Never for a [PlaceholderMerchant]
     * ("Unknown", "UPI Payment"): one pick there must not file every other unknown.
     */
    suspend fun getCategoryForMerchant(merchantName: String): String? {
        if (PlaceholderMerchant.matches(merchantName)) return null
        return merchantMappingDao.getCategoryForMerchant(merchantName)
    }

    /** Remembers [category] for [merchantName]; does nothing for a [PlaceholderMerchant]. */
    suspend fun setMapping(merchantName: String, category: String, updatedAt: LocalDateTime = LocalDateTime.now()) {
        if (PlaceholderMerchant.matches(merchantName)) return
        merchantMappingDao.insertOrUpdateMapping(
            MerchantMappingEntity(
                merchantName = merchantName,
                category = category,
                updatedAt = updatedAt
            )
        )
    }

    suspend fun getMapping(merchantName: String): MerchantMappingEntity? =
        merchantMappingDao.getMapping(merchantName)
    
    suspend fun removeMapping(merchantName: String) {
        merchantMappingDao.deleteMapping(merchantName)
    }
    
    fun getAllMappings(): Flow<List<MerchantMappingEntity>> {
        return merchantMappingDao.getAllMappings()
    }
    
    suspend fun getMappingCount(): Int {
        return merchantMappingDao.getMappingCount()
    }

    /**
     * Returns all merchant→category mappings for in-memory lookup. Used by the SMS
     * worker to pre-load the cache once per scan instead of hitting the DB once
     * per transaction. Keys match case-insensitively, like [getCategoryForMerchant].
     */
    suspend fun getAllMappingsAsMap(): Map<String, String> =
        merchantMappingDao.getAllMappingsList().toCategoryLookup()
}

/**
 * Case-insensitive merchant→category lookup with the same winner as
 * [MerchantMappingDao.getCategoryForMerchant]: newest `updatedAt`, then the
 * smallest merchant name. An exact-case map let the background scan miss a
 * mapping the live SMS path applied, so a rescan reverted the category (#911).
 */
internal fun List<MerchantMappingEntity>.toCategoryLookup(): Map<String, String> =
    filterNot { PlaceholderMerchant.matches(it.merchantName) }
        .sortedWith(compareBy<MerchantMappingEntity> { it.updatedAt }.thenByDescending { it.merchantName })
        .associateTo(java.util.TreeMap(SQLITE_NOCASE)) { it.merchantName to it.category }

/**
 * A mapping files only transactions of its category's kind, so a person you
 * both pay and get paid by keeps "Food" on payments and "Income" on what they
 * send back. [categoryIsIncome] is null for a category that no longer exists,
 * which still applies as before.
 */
/**
 * Applies a merchant's remembered category to a new row. Normally only when the kinds
 * agree ([mappingFits]). One exception: money *received* from a payee the user files
 * under an expense category — a friend whose dinner splits go to Food & Dining paying
 * back their share — is that share coming back, not income. It's filed in that category
 * as a refund (DEDUCT_SPENT), so it lowers the category's spending and budget instead.
 */
internal fun com.pennywiseai.tracker.data.database.entity.TransactionEntity.withMappedCategory(
    mapped: String?,
    mappedIsIncome: Boolean?
): com.pennywiseai.tracker.data.database.entity.TransactionEntity = when {
    mapped == null -> this
    mappingFits(mappedIsIncome, transactionType) -> copy(category = mapped)
    transactionType == com.pennywiseai.tracker.data.database.entity.TransactionType.INCOME && mappedIsIncome == false ->
        copy(
            category = mapped,
            budgetCategory = mapped,
            budgetImpactType = com.pennywiseai.tracker.data.database.entity.BudgetImpactType.DEDUCT_SPENT
        )
    else -> this
}

internal fun mappingFits(categoryIsIncome: Boolean?, type: com.pennywiseai.tracker.data.database.entity.TransactionType): Boolean =
    categoryIsIncome == null || categoryIsIncome == (type == com.pennywiseai.tracker.data.database.entity.TransactionType.INCOME)

// SQLite's NOCASE folds ASCII letters only: "CAFÉ" and "Café" stay distinct
// merchants there, so they must here too (String.CASE_INSENSITIVE_ORDER folds É).
private fun Char.asciiLower(): Char = if (this in 'A'..'Z') this + 32 else this

private val SQLITE_NOCASE = Comparator<String> { a, b ->
    (a zip b).firstOrNull { (x, y) -> x.asciiLower() != y.asciiLower() }
        ?.let { (x, y) -> x.asciiLower().compareTo(y.asciiLower()) }
        ?: a.length.compareTo(b.length)
}