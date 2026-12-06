package com.pennywiseai.tracker.data.manager

import android.content.Context
import com.pennywiseai.tracker.data.database.PennyWiseDatabase
import com.pennywiseai.tracker.data.database.entity.TransactionType
import com.pennywiseai.tracker.data.database.entity.nameForBuiltin
import com.pennywiseai.tracker.data.database.withTransaction
import com.pennywiseai.tracker.domain.mapping.SharedCategoryMapping
import com.pennywiseai.tracker.utils.PlaceholderMerchant
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Undoes what versions before 2.26.4 did with a placeholder merchant ("Unknown",
 * "UPI Payment"): a category picked for one such transaction was remembered for the
 * name and spread to every other transaction carrying it, and to new ones as they
 * arrived. Nobody names a payee "Unknown" on purpose, so those categories weren't
 * chosen for the rows they landed on.
 *
 * For each category remembered for a placeholder, the rows of that name still in
 * that category go back to what the app files them under on arrival. Then the
 * remembered category, any display name and any "tags for this merchant" rule for
 * the placeholder are deleted. Runs once.
 */
@Singleton
class PlaceholderMerchantCleanup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: PennyWiseDatabase,
) {
    suspend fun runOnce() {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONE, false)) return
        database.withTransaction {
            val categories = database.categoryDao().getAllCategoriesList()
            val transactions = database.transactionDao()
            val mappings = database.merchantMappingDao()
            mappings.getAllMappingsList()
                .filter { PlaceholderMerchant.matches(it.merchantName) }
                .forEach { mapping ->
                    TransactionType.entries.forEach { type ->
                        val onArrival = categories.nameForBuiltin(
                            SharedCategoryMapping.determineCategory(mapping.merchantName, type.name)
                        )
                        if (onArrival != mapping.category) {
                            transactions.getMovableMerchantRowIds(mapping.merchantName, mapping.category, listOf(type.name))
                                .chunked(500)
                                .forEach { transactions.moveCategory(it, from = mapping.category, to = onArrival) }
                        }
                    }
                    mappings.deleteMapping(mapping.merchantName)
                }

            val aliases = database.merchantAliasDao()
            aliases.getAllAliasesList()
                .filter { PlaceholderMerchant.matches(it.merchantName) }
                .forEach { aliases.deleteAlias(it.merchantName) }

            val rules = database.ruleDao()
            rules.getAllRules().first()
                .filter { it.id.startsWith(TAG_RULE_PREFIX) && PlaceholderMerchant.matches(it.id.removePrefix(TAG_RULE_PREFIX)) }
                .forEach { rules.deleteRuleById(it.id) }
        }
        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }

    private companion object {
        const val PREFS = "one_time_fixes"
        const val KEY_DONE = "placeholder_merchants_cleaned"
        // TransactionDetailViewModel.upsertMerchantTagRule's ids.
        const val TAG_RULE_PREFIX = "merchant-tags:"
    }
}
