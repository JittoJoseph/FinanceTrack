package com.pennywiseai.tracker.localbridge

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.util.Log
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteStatement
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.pennywiseai.tracker.data.database.PennyWiseDatabase
import com.pennywiseai.tracker.data.database.entity.AccountBalanceEntity
import com.pennywiseai.tracker.data.database.withTransaction
import com.pennywiseai.tracker.data.preferences.BankAccountMergeStore
import com.pennywiseai.tracker.data.preferences.IgnoredAccountsStore
import com.pennywiseai.tracker.data.repository.AccountBalanceRepository
import com.pennywiseai.tracker.data.repository.CardRepository
import com.pennywiseai.tracker.data.repository.TransactionRepository
import com.pennywiseai.tracker.worker.OptimizedSmsReaderWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A USB-only line into the app for the desktop MCP server (tools/financetrack-mcp).
 *
 * Listens on the abstract socket [SOCKET_NAME]; the desktop reaches it with
 * `adb forward tcp:<port> localabstract:financetrack_bridge`. Every connection's
 * peer uid is checked, so only adb's shell user (an authorised USB debugging
 * session) or this app itself can talk to it — other apps on the phone can't.
 *
 * Protocol: one JSON object per line, `{"id","name","arguments"}` in,
 * `{"id","result"}` out, where `result` is an MCP tool result. Names are the
 * data tools ([BridgeTools]) plus the bridge tools in [BRIDGE_TOOLS].
 */
@Singleton
class UsbBridge @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tools: BridgeTools,
    private val database: PennyWiseDatabase,
    private val ignoredAccounts: IgnoredAccountsStore,
    private val balances: AccountBalanceRepository,
    private val transactions: TransactionRepository,
    private val cards: CardRepository,
    private val preferences: com.pennywiseai.tracker.data.preferences.UserPreferencesRepository,
    private val budgets: com.pennywiseai.tracker.data.repository.BudgetGroupRepository,
    private val subscriptions: com.pennywiseai.tracker.data.repository.SubscriptionRepository,
    private val loans: com.pennywiseai.tracker.data.repository.LoanRepository,
    private val reconcile: com.pennywiseai.tracker.domain.usecase.ReconcilePaymentsUseCase,
    private val statements: com.pennywiseai.tracker.data.statement.ImportStatementUseCase,
) {
    private val merges by lazy { BankAccountMergeStore(context) }
    @Volatile private var started = false

    fun start() {
        if (started) return
        started = true
        Thread({
            val server = try {
                LocalServerSocket(SOCKET_NAME)
            } catch (e: Exception) {
                Log.w(TAG, "Bridge socket unavailable: ${e.message}")
                return@Thread
            }
            while (true) {
                val socket = try { server.accept() } catch (e: Exception) { continue }
                val uid = runCatching { socket.peerCredentials.uid }.getOrDefault(-1)
                if (uid != SHELL_UID && uid != ROOT_UID && uid != Process.myUid()) {
                    Log.w(TAG, "Refused bridge connection from uid $uid")
                    runCatching { socket.close() }
                    continue
                }
                Thread({ serve(socket) }, "UsbBridge-conn").start()
            }
        }, "UsbBridge").apply { isDaemon = true }.start()
    }

    private fun serve(socket: LocalSocket) = socket.use {
        val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
        val writer = OutputStreamWriter(socket.outputStream, Charsets.UTF_8)
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isBlank()) continue
            val call = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull()
            val id = call?.get("id") ?: JsonNull
            val result = if (call == null) {
                text("Send one JSON object per line.", isError = true)
            } else runBlocking {
                handle(
                    call["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    call["arguments"] as? JsonObject ?: JsonObject(emptyMap()),
                )
            }
            writer.write(buildJsonObject { put("id", id); put("result", result) }.toString())
            writer.write("\n")
            writer.flush()
        }
    }

    suspend fun handle(name: String, args: JsonObject): JsonObject = try {
        when (name) {
            "bridge_info" -> json(buildJsonObject {
                put("package", context.packageName)
                put("tools", buildJsonArray { BRIDGE_TOOLS.forEach { add(JsonPrimitive(it)) } })
            })
            "sql_query" -> json(query(args.str("sql") ?: return missing("sql"), args.bindArgs(), args.long("limit")?.toInt() ?: 500))
            "sql_exec" -> json(exec(args.str("sql") ?: return missing("sql"), args.bindArgs()))
            "rescan_sms" -> json(rescan(args))
            "tracking_start_date" -> json(trackingStartDate(args))
            "account_holder_name" -> json(accountHolderName(args))
            "create_budget" -> json(createBudget(args))
            "create_recurring" -> json(createRecurring(args))
            "scan_status" -> json(scanStatus())
            "diagnostics" -> json(buildJsonObject {
                putJsonArray("entries") { Diagnostics.snapshot().forEach { add(JsonPrimitive(it)) } }
            }.also { if (args["clear"]?.jsonPrimitive?.contentOrNull == "true") Diagnostics.clear() })
            "hidden_accounts" -> json(hiddenAccounts(args))
            "merge_accounts" -> json(mergeAccounts(args))
            "delete_account" -> json(deleteAccount(args))
            "link_card" -> json(linkCard(args))
            "set_balance" -> json(setBalance(args))
            "split_transaction" -> json(splitTransaction(args))
            "statement_preview" -> json(statementPreview(args))
            "statement_text" -> json(statementText(args))
            "statement_import" -> json(statementImport(args))
            "record_repayment" -> json(recordRepayment(args))
            else -> tools.call(name, args)
        }
    } catch (e: Throwable) {
        // Errors too (not just exceptions): an uncaught one would kill this connection's
        // thread and the desktop would only see the socket close.
        if (e is kotlinx.coroutines.CancellationException) throw e
        Diagnostics.record("bridge:$name", e)
        text("${e.javaClass.simpleName}: ${e.message} @ ${e.stackTrace.take(3).joinToString(" < ")}", isError = true)
    }

    // --- SQL -------------------------------------------------------------------------------

    private suspend fun query(sql: String, args: List<JsonElement>, limit: Int): JsonObject =
        database.useReaderConnection { conn ->
            conn.usePrepared(sql) { stmt ->
                stmt.bind(args)
                val names = stmt.getColumnNames()
                var count = 0
                val rows = buildJsonArray {
                    while (count < limit && stmt.step()) {
                        add(buildJsonObject { names.forEachIndexed { i, n -> put(n, stmt.value(i)) } })
                        count++
                    }
                }
                buildJsonObject {
                    putJsonArray("columns") { names.forEach { add(JsonPrimitive(it)) } }
                    put("rows", rows)
                    put("truncated", count >= limit && stmt.step())
                }
            }
        }

    private suspend fun exec(sql: String, args: List<JsonElement>): JsonObject {
        database.useWriterConnection { conn ->
            conn.usePrepared(sql) { stmt -> stmt.bind(args); while (stmt.step()) { /* run every row */ } }
        }
        // Raw writes bypass the DAOs; tell Room so open screens refresh.
        database.invalidationTracker.refreshAsync()
        // The driver doesn't report changes() reliably; check with sql_query if it matters.
        return buildJsonObject { put("executed", true) }
    }

    private fun SQLiteStatement.bind(args: List<JsonElement>) = args.forEachIndexed { i, a ->
        val p = a as? JsonPrimitive
        when {
            p == null || a is JsonNull -> bindNull(i + 1)
            p.isString -> bindText(i + 1, p.content)
            p.longOrNull != null -> bindLong(i + 1, p.longOrNull!!)
            p.doubleOrNull != null -> bindDouble(i + 1, p.doubleOrNull!!)
            else -> bindText(i + 1, p.content)
        }
    }

    private fun SQLiteStatement.value(i: Int): JsonElement = when (getColumnType(i)) {
        androidx.sqlite.SQLITE_DATA_NULL -> JsonNull
        androidx.sqlite.SQLITE_DATA_INTEGER -> JsonPrimitive(getLong(i))
        androidx.sqlite.SQLITE_DATA_FLOAT -> JsonPrimitive(getDouble(i))
        androidx.sqlite.SQLITE_DATA_BLOB -> JsonPrimitive("<blob ${getBlob(i).size} bytes>")
        else -> JsonPrimitive(getText(i))
    }

    // --- Scanning ------------------------------------------------------------------------

    private fun scanStatus(): JsonObject {
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(OptimizedSmsReaderWorker.WORK_NAME).get()
        return buildJsonObject {
            putJsonArray("work") {
                infos.forEach { w ->
                    add(buildJsonObject {
                        put("state", w.state.name)
                        put("finished", w.state.isFinished)
                        put("progress", w.progress.keyValueMap.toString())
                        if (w.state == WorkInfo.State.SUCCEEDED || w.state == WorkInfo.State.FAILED) {
                            put("output", w.outputData.keyValueMap.toString())
                        }
                    })
                }
            }
        }
    }

    /** `{"all": true}` re-reads the whole scan window; saved rows are kept as they are. */
    private fun rescan(args: JsonObject): JsonObject {
        val all = args["all"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() == true
        val request = androidx.work.OneTimeWorkRequestBuilder<OptimizedSmsReaderWorker>()
            .setInputData(androidx.work.workDataOf(OptimizedSmsReaderWorker.INPUT_RESCAN_ALL to all))
            .addTag(OptimizedSmsReaderWorker.WORK_NAME)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            OptimizedSmsReaderWorker.WORK_NAME, androidx.work.ExistingWorkPolicy.REPLACE, request
        )
        return buildJsonObject { put("started", true); put("all", all) }
    }

    // --- Settings ------------------------------------------------------------------------

    /**
     * The tracking start date (Settings → SMS scan period → custom date): SMS before it are
     * ignored, and each account's balance is seeded from the last one reported before it.
     * `{}` reads it; `{"date":"YYYY-MM-DD"}` sets it and makes the next scan a full one.
     */
    private suspend fun trackingStartDate(args: JsonObject): JsonObject {
        args.str("date")?.let { value ->
            val date = java.time.LocalDate.parse(value)
            val millis = date.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            preferences.updateSmsScanCustomDate(millis)
            preferences.updateSmsScanAllTime(false)
            preferences.updateSmsScanUseCustomDate(true)
            preferences.setLastScanTimestamp(0L)
        }
        val useCustom = preferences.getSmsScanUseCustomDate()
        val millis = preferences.getSmsScanCustomDate()
        return buildJsonObject {
            put("custom_start_date_on", useCustom)
            put("start_date", millis?.takeIf { useCustom }?.let {
                java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
            })
        }
    }

    /**
     * The profile name. Payments to or from it are transfers between the user's own
     * accounts and stay out of totals ([com.pennywiseai.tracker.utils.SelfTransfer]).
     */
    private suspend fun accountHolderName(args: JsonObject): JsonObject {
        args.str("name")?.let { preferences.updateUserName(it.trim()) }
        return buildJsonObject { put("name", preferences.userPreferences.first().userName) }
    }

    /**
     * A regular payment (rent, mess, money home): shows under Subscriptions/Bills, counts
     * as a bill due in Safe to spend, and is marked paid when a matching charge arrives —
     * by payee, or by category when the payee changes (a new mess).
     * `{"name","amount","next_date":"YYYY-MM-DD","category"?, "cycle"?: Monthly|Weekly|Quarterly|Yearly, "currency"?}`
     */
    private suspend fun createRecurring(args: JsonObject): JsonObject {
        val entity = com.pennywiseai.tracker.data.database.entity.SubscriptionEntity(
            merchantName = args.str("name") ?: throw IllegalArgumentException("Give name: the payee as the bank shows it."),
            amount = java.math.BigDecimal(args.str("amount") ?: throw IllegalArgumentException("Give amount.")),
            nextPaymentDate = java.time.LocalDate.parse(args.str("next_date") ?: throw IllegalArgumentException("Give next_date as YYYY-MM-DD.")),
            category = args.str("category"),
            billingCycle = args.str("cycle") ?: "Monthly",
            currency = args.str("currency") ?: "INR",
        )
        return buildJsonObject { put("subscription_id", subscriptions.insertSubscription(entity)) }
    }

    /**
     * A monthly budget. `{"name","limit"?, "currency"?, "type"?: LIMIT|TARGET|EXPECTED,
     * "categories"?: [{"category","amount"}]}`. Without categories it covers all spending.
     */
    private suspend fun createBudget(args: JsonObject): JsonObject {
        val name = args.str("name") ?: throw IllegalArgumentException("Give the budget a name.")
        val buckets = (args["categories"] as? JsonArray)?.map { item ->
            val o = item as JsonObject
            com.pennywiseai.tracker.data.repository.BudgetBucketInput(
                name = o.str("category") ?: throw IllegalArgumentException("Each category needs a name."),
                amount = java.math.BigDecimal(o.str("amount") ?: throw IllegalArgumentException("Each category needs an amount.")),
            )
        } ?: emptyList()
        val id = budgets.createGroup(
            name = name,
            groupType = com.pennywiseai.tracker.data.database.entity.BudgetGroupType.valueOf(args.str("type") ?: "LIMIT"),
            color = args.str("color") ?: "#4CAF50",
            currency = args.str("currency") ?: "INR",
            buckets = buckets,
            limitAmount = args.str("limit")?.let { java.math.BigDecimal(it) },
        )
        return buildJsonObject { put("budget_id", id); put("categories", buckets.size) }
    }

    // --- Accounts ------------------------------------------------------------------------

    /** `{}` lists hidden keys; `{"bank","last4","hidden":true|false}` changes one. */
    private fun hiddenAccounts(args: JsonObject): JsonObject {
        val bank = args.str("bank")
        val last4 = args.str("last4")
        val hidden = args["hidden"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
        if (bank != null && last4 != null && hidden != null) {
            val key = IgnoredAccountsStore.keyFor(bank, last4)
            val keys = ignoredAccounts.keys().toMutableSet()
            if (hidden) keys.add(key) else keys.remove(key)
            ignoredAccounts.replaceAll(keys)
        }
        return buildJsonObject { putJsonArray("hidden") { ignoredAccounts.keys().sorted().forEach { add(JsonPrimitive(it)) } } }
    }

    private suspend fun account(bank: String?, last4: String?): AccountBalanceEntity {
        require(bank != null && last4 != null) { "Give bank and last4." }
        return balances.getAllLatestBalances().first()
            .firstOrNull { it.bankName.equals(bank, ignoreCase = true) && it.accountLast4 == last4 }
            ?: throw IllegalArgumentException("No account $bank ••$last4. Use list_accounts.")
    }

    /** Same steps as Manage accounts → Merge: move transactions, re-link cards, drop the source. */
    private suspend fun mergeAccounts(args: JsonObject): JsonObject {
        val source = account(args.str("source_bank"), args.str("source_last4"))
        val target = account(args.str("target_bank"), args.str("target_last4"))
        require(!(source.bankName == target.bankName && source.accountLast4 == target.accountLast4)) { "That's the same account." }
        require(source.currency.equals(target.currency, ignoreCase = true)) { "Currencies differ." }
        require(source.isCreditCard == target.isCreditCard && source.isLoan == target.isLoan) { "Can't merge a card or loan with a bank account." }
        val moved = BankAccountMergeStore.mutationMutex.withLock {
            database.withTransaction {
                transactions.retargetTransferLegRefs(source.bankName, source.accountLast4, target.accountLast4, target.bankName)
                val rows = transactions.mergeAccountTransactions(source.bankName, source.accountLast4, target.bankName, target.accountLast4)
                cards.getCardsForAccount(source.accountLast4)
                    .filter { it.bankName == source.bankName && it.currency == source.currency }
                    .forEach { cards.linkCardToAccount(it.id, target.accountLast4) }
                balances.deleteAccount(source.bankName, source.accountLast4)
                rows
            }.also { merges.onMerge(source, target) }
        }
        ignoredAccounts.replaceAll(ignoredAccounts.keys() - IgnoredAccountsStore.keyFor(source.bankName, source.accountLast4))
        return buildJsonObject { put("merged_into", target.displayLabel); put("transactions_moved", moved) }
    }

    /** Drops an account's balance history (its transactions stay). */
    private suspend fun deleteAccount(args: JsonObject): JsonObject {
        val acct = account(args.str("bank"), args.str("last4"))
        cards.getCardsForAccount(acct.accountLast4).filter { it.bankName == acct.bankName }.forEach { cards.unlinkCard(it.id) }
        val deleted = BankAccountMergeStore.mutationMutex.withLock {
            balances.deleteAccount(acct.bankName, acct.accountLast4).also { merges.forgetAccount(acct.bankName, acct.accountLast4) }
        }
        ignoredAccounts.replaceAll(ignoredAccounts.keys() - IgnoredAccountsStore.keyFor(acct.bankName, acct.accountLast4))
        return buildJsonObject { put("balance_records_deleted", deleted) }
    }

    /**
     * The balance the user reads off their bank app, as of now: a manual anchor that later
     * SMS transactions move from (a bank that skips some texts drifts until the next one).
     */
    private suspend fun setBalance(args: JsonObject): JsonObject {
        val acct = account(args.str("bank"), args.str("last4"))
        val amount = java.math.BigDecimal(args.str("balance") ?: throw IllegalArgumentException("Give balance."))
        balances.insertBalanceUpdate(
            bankName = acct.bankName, accountLast4 = acct.accountLast4, balance = amount,
            timestamp = java.time.LocalDateTime.now(), sourceType = "MANUAL", currency = acct.currency
        )
        return buildJsonObject { put("account", acct.displayLabel); put("balance", amount.toPlainString()) }
    }

    /**
     * Same as "Split with" on the transaction screen: each person's share becomes money they
     * owe (a loan), and only the user's part counts as spending.
     * `{"transaction_id", "shares":[{"name","amount"}]}`; an empty list removes the split.
     */
    private suspend fun splitTransaction(args: JsonObject): JsonObject {
        val id = args.long("transaction_id") ?: throw IllegalArgumentException("Give transaction_id.")
        val shares = (args["shares"] as? JsonArray ?: JsonArray(emptyList())).map { item ->
            val o = item as JsonObject
            com.pennywiseai.tracker.domain.loan.SplitShare(
                o.str("name") ?: throw IllegalArgumentException("Each share needs a name."),
                java.math.BigDecimal(o.str("amount") ?: throw IllegalArgumentException("Each share needs an amount.")),
            )
        }
        loans.saveSplit(id, shares)
        runCatching { reconcile.execute() } // a share already received repays it now
        return buildJsonObject { put("transaction_id", id); put("shares", shares.size) }
    }

    /**
     * Money back from someone who owes the user (a split share or a loan).
     * `{"name", "transaction_id"}` links an existing money-in row; `{"name", "amount"}`
     * records one the bank never texted about.
     */
    private suspend fun recordRepayment(args: JsonObject): JsonObject {
        val name = args.str("name") ?: throw IllegalArgumentException("Give name: who paid.")
        val loan = database.loanDao().getActiveLoans().first()
            .filter { it.direction == com.pennywiseai.tracker.data.database.entity.LoanDirection.LENT }
            .firstOrNull { it.personName.equals(name, ignoreCase = true) }
            ?: throw IllegalArgumentException("$name doesn't owe anything right now.")
        val txId = args.long("transaction_id")
        val id = if (txId != null) {
            loans.recordRepayment(loan.id, txId); txId
        } else {
            val amount = java.math.BigDecimal(args.str("amount") ?: throw IllegalArgumentException("Give amount or transaction_id."))
            loans.recordManualRepayment(loan.id, amount, loan.personName, loan.currency)
        }
        val after = database.loanDao().getLoanById(loan.id)
        return buildJsonObject { put("transaction_id", id); put("still_owed", after?.remainingAmount?.toPlainString()) }
    }

    private fun pdfBytes(args: JsonObject): ByteArray =
        java.util.Base64.getDecoder().decode(args.str("pdf_base64") ?: throw IllegalArgumentException("Give pdf_base64."))

    /** Reads a statement PDF sent as base64 (`pdf_base64`, optional `password`) in memory, with the app's own parsers. */
    private suspend fun readStatement(args: JsonObject): List<com.pennywiseai.parser.core.ParsedTransaction> =
        when (val read = statements.readPdf(pdfBytes(args), args.str("password"))) {
            is com.pennywiseai.tracker.data.statement.ImportStatementUseCase.PdfRead.Parsed -> read.transactions
            is com.pennywiseai.tracker.data.statement.ImportStatementUseCase.PdfRead.PasswordRequired ->
                throw IllegalArgumentException("The PDF is password-protected; give password.")
            is com.pennywiseai.tracker.data.statement.ImportStatementUseCase.PdfRead.Error ->
                throw IllegalArgumentException("The app couldn't read this statement.")
        }

    /** The text the app reads out of a statement PDF — for writing or fixing a statement parser. */
    private fun statementText(args: JsonObject): JsonObject {
        val text = com.pennywiseai.tracker.data.statement.PdfTextExtractor.extractText(
            context, java.io.ByteArrayInputStream(pdfBytes(args)), args.str("password")
        )
        return buildJsonObject {
            put("parser", com.pennywiseai.tracker.data.statement.PdfParserFactory.getParser(text)?.javaClass?.simpleName)
            put("text", text)
        }
    }

    /** Every row of the statement with whether the app already has it, writing nothing. */
    private suspend fun statementPreview(args: JsonObject): JsonObject {
        val plan = statements.preview(readStatement(args))
        return buildJsonObject {
            put("rows", plan.rows.size)
            put("already_in_app", plan.matchedCount)
            putJsonArray("transactions") {
                plan.rows.forEachIndexed { i, row ->
                    val p = row.parsed
                    add(buildJsonObject {
                        put("index", i)
                        put("date", java.time.Instant.ofEpochMilli(p.timestamp).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().toString())
                        put("type", p.type.name)
                        put("amount", p.amount.toPlainString())
                        put("party", p.merchant)
                        put("account", "${p.bankName} ${p.accountLast4.orEmpty()}".trim())
                        put("new", row.decision is com.pennywiseai.tracker.data.statement.StatementRowDecision.Insert)
                        if (args["debug"]?.jsonPrimitive?.contentOrNull == "true") put("text", p.smsBody)
                    })
                }
            }
        }
    }

    /** Adds the statement rows at `keep` (indices from statement_preview; default every new row). */
    private suspend fun statementImport(args: JsonObject): JsonObject {
        val parsed = readStatement(args)
        val keep = (args["keep"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.longOrNull?.toInt() }?.toSet()
            ?: statements.preview(parsed).newIndices.toSet()
        val result = statements.commit(parsed, keep)
        runCatching { reconcile.execute() }
        return buildJsonObject {
            put("imported", result.imported)
            put("enriched", result.enriched)
            put("skipped_duplicates", result.skippedDuplicates)
        }
    }

    /** `{"card_id", "account_last4"}`; an empty account_last4 unlinks. */
    private suspend fun linkCard(args: JsonObject): JsonObject {
        val id = args.long("card_id") ?: throw IllegalArgumentException("Give card_id (sql_query: SELECT * FROM cards).")
        val last4 = args.str("account_last4")
        if (last4 == null) cards.unlinkCard(id) else cards.linkCardToAccount(id, last4)
        return buildJsonObject { put("card_id", id); put("account_last4", last4) }
    }

    // --- Helpers -------------------------------------------------------------------------

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.bindArgs(): List<JsonElement> = (this["args"] as? JsonArray)?.toList() ?: emptyList()

    private fun missing(key: String) = text("Give $key.", isError = true)
    private fun json(body: JsonElement) = text(body.toString(), isError = false)
    private fun text(s: String, isError: Boolean) = buildJsonObject {
        putJsonArray("content") { add(buildJsonObject { put("type", "text"); put("text", s) }) }
        put("isError", isError)
    }

    companion object {
        private const val TAG = "UsbBridge"
        const val SOCKET_NAME = "financetrack_bridge"
        private const val SHELL_UID = 2000
        private const val ROOT_UID = 0
        val BRIDGE_TOOLS = listOf(
            "bridge_info", "sql_query", "sql_exec", "rescan_sms", "scan_status",
            "tracking_start_date", "account_holder_name", "create_budget", "create_recurring", "diagnostics",
            "hidden_accounts", "merge_accounts", "delete_account", "link_card", "set_balance",
            "split_transaction", "record_repayment", "statement_preview", "statement_import", "statement_text",
        )
    }
}
