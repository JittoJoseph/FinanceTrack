package com.pennywiseai.tracker.localbridge

import com.pennywiseai.tracker.data.database.withTransaction
import com.pennywiseai.tracker.data.database.PennyWiseDatabase
import com.pennywiseai.tracker.data.database.entity.CategoryEntity
import com.pennywiseai.tracker.data.database.entity.TransactionType
import com.pennywiseai.tracker.data.mapper.BuiltinCategoryNames
import com.pennywiseai.tracker.data.repository.AccountBalanceRepository
import com.pennywiseai.tracker.data.repository.CategoryRepository
import com.pennywiseai.tracker.data.repository.MerchantAliasRepository
import com.pennywiseai.tracker.data.repository.MerchantMappingRepository
import com.pennywiseai.tracker.data.repository.SubscriptionRepository
import com.pennywiseai.tracker.data.repository.TransactionRepository
import com.pennywiseai.tracker.data.rules.RuleSharingCodec
import com.pennywiseai.tracker.domain.repository.RuleRepository
import com.pennywiseai.tracker.domain.usecase.ApplyRulesToPastTransactionsUseCase
import com.pennywiseai.tracker.domain.usecase.LearnCategoryUseCase
import com.pennywiseai.tracker.data.database.entity.AccountBalanceEntity
import com.pennywiseai.tracker.data.database.entity.BudgetImpactType
import com.pennywiseai.tracker.data.repository.mappingFits
import com.pennywiseai.tracker.domain.loan.LoanMath
import com.pennywiseai.tracker.domain.usecase.AddTransactionUseCase
import com.pennywiseai.tracker.domain.usecase.DeleteTransactionUseCase
import com.pennywiseai.tracker.domain.usecase.EditTransactionUseCase
import kotlinx.serialization.json.JsonArray
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs a data tool call from the USB bridge ([UsbBridge]) and returns an MCP tool result.
 */
@Singleton
class BridgeTools @Inject constructor(
    private val transactions: TransactionRepository,
    private val balances: AccountBalanceRepository,
    private val subscriptions: SubscriptionRepository,
    private val categories: CategoryRepository,
    private val mappings: MerchantMappingRepository,
    private val aliases: MerchantAliasRepository,
    private val rules: RuleRepository,
    private val applyRulesToPast: ApplyRulesToPastTransactionsUseCase,
    private val database: PennyWiseDatabase,
    private val addTransaction: AddTransactionUseCase,
    private val saveEdit: EditTransactionUseCase,
    private val removeTransaction: DeleteTransactionUseCase,
    private val preferences: com.pennywiseai.tracker.data.preferences.UserPreferencesRepository,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) {
    private val ruleLock = Mutex()

    suspend fun call(name: String, args: JsonObject): JsonObject {
        return try {
            val body = when (name) {
                "search_transactions" -> BridgeToolLogic.searchTransactions(
                    all = inRange(args) ?: return error("Give from and to as YYYY-MM-DD."),
                    query = args.string("query"),
                    category = args.string("category"),
                    type = args.string("type"),
                    limit = args["limit"]?.jsonPrimitive?.intOrNull ?: 50,
                    account = args.string("account"),
                    offset = args["offset"]?.jsonPrimitive?.intOrNull ?: 0,
                    sort = args.string("sort"),
                    aliases = aliases.getAllAliasesAsMap(),
                )
                "spending_summary" -> BridgeToolLogic.spendingSummary(
                    all = inRange(args) ?: return error("Give from and to as YYYY-MM-DD."),
                    groupBy = args.string("group_by") ?: "category",
                    type = args.string("type") ?: "EXPENSE",
                    account = args.string("account"),
                    limit = args["limit"]?.jsonPrimitive?.intOrNull,
                )
                "list_accounts" -> BridgeToolLogic.accounts(balances.getAllLatestBalances().first())
                "list_subscriptions" -> BridgeToolLogic.subscriptions(subscriptions.getActiveSubscriptions().first())
                "list_categories" -> BridgeToolLogic.categories(categories.getVisibleCategories().first())
                "list_rules" -> return text(RuleSharingCodec.encode(BridgeToolLogic.shareableRules(rules.getAllRules().first())), isError = false)
                "categorize_merchants" -> categorizeMerchants(args["mappings"] as? JsonArray ?: return error("Give mappings as a list of {merchant, category}."))
                "set_merchant_aliases" -> setAliases(args["aliases"] as? JsonArray ?: return error("Give aliases as a list of {merchant, alias}."))
                "create_category" -> createCategory(
                    name = args.string("name")?.trim() ?: return error("Give the category a name."),
                    isIncome = args["is_income"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
                "create_rule" -> createRule(args)
                "add_transaction" -> add(args).also { transactionsChanged() }
                "edit_transaction" -> edit(args).also { transactionsChanged() }
                "delete_transaction" -> delete(args).also { transactionsChanged() }
                else -> return error("Unknown tool $name.")
            }
            text(body.toString(), isError = false)
        } catch (e: Refused) {
            error(e.message!!)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private suspend fun findCategory(name: String?): CategoryEntity? =
        name?.trim()?.let { n -> categories.getAllCategories().first().firstOrNull { it.name.equals(n, ignoreCase = true) } }

    /**
     * Remembers each merchant's category for future SMS and moves its past transactions out of
     * `from_category` (default "Others"), so rows the user filed elsewhere stay put. Same rules as
     * learning a category in the app: only rows of the category's kind, never split or loan rows,
     * never a placeholder merchant like "UPI Payment".
     */
    private suspend fun categorizeMerchants(items: JsonArray): JsonObject {
        if (items.size > MAX_BATCH) throw Refused("Send at most $MAX_BATCH at a time.")
        val others = BuiltinCategoryNames.current("Others")
        val results = items.map { item ->
            val o = item as? JsonObject ?: JsonObject(emptyMap())
            val merchant = o.string("merchant")?.trim()
            val category = findCategory(o.string("category"))
            val fromName = o.string("from_category")
            val from = if (fromName == null) others else findCategory(fromName)?.name
            val problem = when {
                merchant == null -> "merchant is missing"
                LearnCategoryUseCase.isPlaceholderMerchant(merchant) -> "\"$merchant\" names a payment channel, not a payee, so it can't be remembered"
                category == null -> "No category named \"${o.string("category")}\". Use list_categories, or create_category first."
                from == null -> "No category named \"$fromName\" to move past transactions out of. Nothing was changed for this merchant."
                else -> null
            }
            if (problem != null || merchant == null || category == null || from == null) {
                return@map buildJsonObject { put("merchant", merchant); put("error", problem) }
            }
            val kinds = if (category.isIncome) listOf(TransactionType.INCOME) else listOf(TransactionType.EXPENSE, TransactionType.CREDIT)
            val moved = database.withTransaction {
                mappings.setMapping(merchant, category.name)
                transactions.moveCategory(transactions.getMovableMerchantRowIds(merchant, from, kinds), from, category.name)
            }
            buildJsonObject { put("merchant", merchant); put("category", category.name); put("past_transactions_moved", moved) }
        }
        return buildJsonObject { put("results", JsonArray(results)) }
    }

    /** An empty alias removes the merchant's alias. */
    private suspend fun setAliases(items: JsonArray): JsonObject {
        if (items.size > MAX_BATCH) throw Refused("Send at most $MAX_BATCH at a time.")
        val results = items.map { item ->
            val o = item as? JsonObject ?: JsonObject(emptyMap())
            val merchant = o.string("merchant")?.trim()
            // Only an explicit "" removes an alias; a missing or non-string one must not.
            val alias = (o["alias"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            when {
                merchant == null -> buildJsonObject { put("error", "merchant is missing") }
                alias == null -> buildJsonObject { put("merchant", merchant); put("error", "alias must be a string; use \"\" to remove it") }
                alias.isEmpty() -> { aliases.removeAlias(merchant); buildJsonObject { put("merchant", merchant); put("alias", null as String?) } }
                else -> { aliases.setAlias(merchant, alias); buildJsonObject { put("merchant", merchant); put("alias", alias) } }
            }
        }
        return buildJsonObject { put("results", JsonArray(results)) }
    }

    private suspend fun createCategory(name: String, isIncome: Boolean): JsonObject {
        if (name.isEmpty()) throw Refused("Give the category a name.")
        findCategory(name)?.let { throw Refused("A category named \"${it.name}\" already exists.") }
        val color = com.pennywiseai.tracker.domain.category.CategoryPalette.nextFree(
            categories.getAllCategories().first().map { it.color }
        )
        categories.createCategory(name, color, isIncome)
        return buildJsonObject { put("created", name); put("kind", if (isIncome) "income" else "expense") }
    }

    private suspend fun createRule(args: JsonObject): JsonObject {
        val rule = try {
            BridgeToolLogic.ruleFrom(args)
        } catch (e: IllegalArgumentException) {
            throw Refused(e.message ?: "That rule isn't valid.")
        }
        // Calls run side by side: one at a time, or two of the same rule both pass the name check.
        ruleLock.withLock {
            val existing = rules.getAllRules().first()
            if (existing.any { it.name.equals(rule.name, ignoreCase = true) }) throw Refused("A rule named \"${rule.name}\" already exists.")
            rules.insertRule(rule)
        }
        val applied = if (args["apply_to_past"]?.jsonPrimitive?.booleanOrNull == true) {
            applyRulesToPast.applyRuleToUncategorizedTransactions(rule)
        } else null
        return buildJsonObject {
            put("created", rule.name)
            applied?.let { r ->
                put("past_uncategorized_transactions_updated", r.totalUpdated)
                // Per-row failures don't stop the run; say which rows stayed as they were.
                if (r.errors.isNotEmpty()) putJsonArray("past_errors") { r.errors.take(20).forEach { add(it) } }
            }
        }
    }

    private fun transactionsChanged() {
        com.pennywiseai.tracker.widget.WidgetRefresher.refreshTransactionWidgets(context)
        com.pennywiseai.tracker.worker.MoneyAlertWorker.enqueue(context)
    }

    private suspend fun add(args: JsonObject): JsonObject {
        val amount = args.amount() ?: throw Refused("Give amount.")
        val type = args.type() ?: TransactionType.EXPENSE
        val date = args.string("date")?.let { BridgeToolLogic.dateTime(it) ?: throw Refused(BAD_DATE) } ?: LocalDateTime.now()
        val account = args.string("account")?.let { findAccount(it) }
        val currency = (args.string("currency") ?: account?.currency ?: preferences.baseCurrency.first()).trim().uppercase()
        if (!Regex("[A-Z]{3}").matches(currency)) throw Refused("currency is a three-letter code like INR.")
        val tags = (args["tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }

        if (type == TransactionType.TRANSFER) {
            val to = args.string("to_account")?.let { findAccount(it) }
            if (account == null || to == null) throw Refused("A TRANSFER needs account and to_account.")
            if (account.bankName == to.bankName && account.accountLast4 == to.accountLast4) throw Refused("Those are the same account.")
            if (account.currency != to.currency || currency != account.currency) throw Refused("Both accounts and the transfer must be in one currency.")
            addTransaction.executeTransfer(
                amount = amount, date = date, notes = args.string("notes"), tags = tags, currency = currency,
                fromBankName = account.bankName, fromLast4 = account.accountLast4,
                toBankName = to.bankName, toLast4 = to.accountLast4,
            )
            return buildJsonObject {
                put("added", true); put("type", type.name); put("date", date.toString())
                put("amount", amount.toPlainString()); put("currency", currency)
            }
        }

        val merchant = args.string("merchant")?.trim() ?: throw Refused("Give merchant.")
        val category = args.string("category")?.let { categoryFor(it, type).name }
            ?: mappings.getCategoryForMerchant(merchant)?.takeIf { mappingFits(findCategory(it)?.isIncome, type) }
            ?: BuiltinCategoryNames.current("Others")
        val id = addTransaction.execute(
            amount = amount, merchant = merchant, category = category, type = type, date = date,
            notes = args.string("notes"), tags = tags,
            bankName = account?.bankName, accountLast4 = account?.accountLast4, currency = currency,
        )
        if (id == -1L) throw Refused("The same amount, merchant and time is already in the app. If this is another one, give a different time.")
        return buildJsonObject {
            put("transaction_id", id); put("merchant", merchant); put("category", category); put("type", type.name)
            put("amount", amount.toPlainString()); put("currency", currency); put("date", date.toString())
        }
    }

    /** The edit screen's checks, on the row as it is now. */
    private suspend fun edit(args: JsonObject): JsonObject = database.withTransaction {
        val old = existing(args)
        val type = args.type() ?: old.transactionType
        if (type == TransactionType.TRANSFER && old.transactionType != type) throw Refused("Mark it as a transfer in the app.")
        val amount = args.amount() ?: old.amount
        val category = args.string("category")?.let { categoryFor(it, type).name } ?: old.category
        val refund = args["refund"]?.jsonPrimitive?.booleanOrNull
        if (refund == true && type != TransactionType.INCOME) throw Refused("Only money received can be a refund.")
        if (LoanMath.blocksTypeChange(old.loanId, old.transactionType, type)) throw Refused("It's linked to a loan; unlink it in the app first.")
        old.lentSharesTotal?.let { shares ->
            if (type != TransactionType.EXPENSE) throw Refused("A split bill has to stay an expense.")
            if (amount < shares) throw Refused("The amount can't be below what others owe on it ($shares).")
        }
        if (amount.compareTo(old.amount) != 0 && transactions.hasSplits(old.id)) {
            throw Refused("It's divided between categories; change its amount in the app.")
        }
        val updated = old.copy(
            amount = amount,
            merchantName = args.string("merchant")?.trim() ?: old.merchantName,
            category = category,
            transactionType = type,
            dateTime = args.string("date")?.let { BridgeToolLogic.dateTime(it, old.dateTime.toLocalTime()) ?: throw Refused(BAD_DATE) } ?: old.dateTime,
            description = if ("notes" in args) args.string("notes") else old.description,
            excludedFromAnalytics = args["excluded"]?.jsonPrimitive?.booleanOrNull ?: old.excludedFromAnalytics,
            budgetImpactType = when {
                type != TransactionType.INCOME || refund == false -> null
                refund == true -> BudgetImpactType.DEDUCT_SPENT
                else -> old.budgetImpactType
            },
            budgetCategory = when {
                type != TransactionType.INCOME || refund == false -> null
                refund == true -> old.budgetCategory ?: category
                else -> old.budgetCategory
            },
        )
        if (updated == old) throw Refused("Nothing to change.")
        saveEdit.save(old, updated)
        val changes = listOf(
            Triple("amount", old.amount.toPlainString(), updated.amount.toPlainString()),
            Triple("merchant", old.merchantName, updated.merchantName),
            Triple("category", old.category, updated.category),
            Triple("type", old.transactionType.name, updated.transactionType.name),
            Triple("date", old.dateTime.toString(), updated.dateTime.toString()),
            Triple("notes", old.description.orEmpty(), updated.description.orEmpty()),
            Triple("excluded", old.excludedFromAnalytics.toString(), updated.excludedFromAnalytics.toString()),
            Triple("refund", (old.budgetImpactType == BudgetImpactType.DEDUCT_SPENT).toString(), (updated.budgetImpactType == BudgetImpactType.DEDUCT_SPENT).toString()),
        ).filter { it.second != it.third }
        buildJsonObject {
            put("transaction_id", old.id); put("merchant", updated.merchantName)
            put("amount", updated.amount.toPlainString()); put("currency", updated.currency)
            putJsonArray("changes") {
                changes.forEach { (field, from, to) -> add(buildJsonObject { put("field", field); put("from", from); put("to", to) }) }
            }
        }
    }

    private suspend fun delete(args: JsonObject): JsonObject {
        val old = existing(args)
        removeTransaction(old.id)
        return buildJsonObject {
            put("deleted", old.id); put("merchant", old.merchantName)
            put("amount", old.amount.toPlainString()); put("currency", old.currency)
        }
    }

    private suspend fun existing(args: JsonObject): com.pennywiseai.tracker.data.database.entity.TransactionEntity {
        val id = (args["transaction_id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: throw Refused("Give transaction_id.")
        return transactions.getTransactionById(id)?.takeIf { !it.isDeleted } ?: throw Refused("No transaction $id. Use search_transactions.")
    }

    private suspend fun findAccount(label: String): AccountBalanceEntity {
        val matches = balances.getAllLatestBalances().first()
            .filter { BridgeToolLogic.accountLabel(it).equals(label.trim(), ignoreCase = true) }
        return matches.singleOrNull() ?: throw Refused("No single account called \"$label\". Use the exact name from list_accounts.")
    }

    private suspend fun categoryFor(name: String, type: TransactionType): CategoryEntity {
        val category = findCategory(name) ?: throw Refused("No category named \"$name\". Use list_categories, or create_category first.")
        // Money back from a payee may sit in an expense category (a refund); spending never in an income one.
        if (category.isIncome && type != TransactionType.INCOME) throw Refused("\"${category.name}\" is a category for money received.")
        return category
    }

    private fun JsonObject.amount(): BigDecimal? = string("amount")?.let {
        it.toBigDecimalOrNull()?.takeIf { n -> n.signum() > 0 && n.scale() <= 8 && n.precision() <= 18 }
            ?: throw Refused("amount must be a positive number, like 250 or 99.50.")
    }

    private fun JsonObject.type(): TransactionType? = string("type")?.let { t ->
        TransactionType.entries.firstOrNull { it.name.equals(t, ignoreCase = true) } ?: throw Refused("Unknown type $t.")
    }

    private suspend fun inRange(args: JsonObject): List<com.pennywiseai.tracker.data.database.entity.TransactionEntity>? {
        val from = args.date("from") ?: return null
        val to = args.date("to") ?: return null
        return if (to.isBefore(from)) null else transactions.getTransactionsBetweenDates(from, to).first()
    }

    private fun JsonObject.date(key: String): LocalDate? =
        string(key)?.let { try { LocalDate.parse(it) } catch (_: DateTimeParseException) { null } }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun error(message: String) = text(message, isError = true)

    /** A refusal to report as a tool error (isError: true), not as data. */
    private class Refused(message: String) : Exception(message)

    private companion object {
        const val MAX_BATCH = 100
        const val BAD_DATE = "Give date as YYYY-MM-DD or YYYY-MM-DDTHH:MM."
    }

    private fun text(s: String, isError: Boolean) = buildJsonObject {
        putJsonArray("content") { add(buildJsonObject { put("type", "text"); put("text", s) }) }
        put("isError", isError)
    }
}
