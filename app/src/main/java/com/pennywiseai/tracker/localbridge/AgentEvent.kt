package com.pennywiseai.tracker.localbridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.math.BigDecimal
import java.time.Instant

/** One thing the agent did, as the session page shows it. Amounts stay raw so the page can hide them. */
data class AgentEvent(
    val id: Long,
    val tool: String,
    /** The tool's own title, for tools the page has no wording for. */
    val title: String,
    val kind: Kind,
    val at: Instant,
    val status: Status = Status.RUNNING,
    /** What it was about: a payee, a search, a date range. */
    val subject: String? = null,
    val amount: BigDecimal? = null,
    val currency: String? = null,
    val changes: List<Change> = emptyList(),
    /** Rows found, read, imported or moved. */
    val count: Int? = null,
    val error: String? = null,
) {
    enum class Kind { READ, ADD, EDIT, DELETE }
    enum class Status { RUNNING, DONE, FAILED }
    data class Change(val field: String, val from: String, val to: String)

    companion object {
        private val ADDS = setOf("add_transaction", "statement_import", "create_category", "create_rule", "create_budget", "create_recurring", "record_repayment")
        private val DELETES = setOf("delete_transaction", "delete_account")

        fun started(id: Long, tool: String, title: String, readOnly: Boolean, args: JsonObject, at: Instant): AgentEvent {
            val first = (args["mappings"] ?: args["aliases"]) as? JsonArray
            val pairs = first?.mapNotNull { it as? JsonObject }.orEmpty()
            return AgentEvent(
                id = id, tool = tool, title = title, at = at,
                kind = when {
                    readOnly -> Kind.READ
                    tool in ADDS -> Kind.ADD
                    tool in DELETES -> Kind.DELETE
                    else -> Kind.EDIT
                },
                subject = args.text("merchant") ?: args.text("name") ?: args.text("query") ?: args.text("category")
                    ?: args.text("sender") ?: args.text("account") ?: args.text("bank")
                    ?: listOfNotNull(args.text("from"), args.text("to")).takeIf { it.isNotEmpty() }?.joinToString(" – "),
                amount = args.text("amount")?.toBigDecimalOrNull(),
                currency = args.text("currency"),
                changes = pairs.take(MAX_CHANGES).mapNotNull { p ->
                    val to = p.text("category") ?: p.text("alias") ?: return@mapNotNull null
                    Change("merchant", p.text("merchant") ?: return@mapNotNull null, to)
                },
            )
        }

        fun finished(event: AgentEvent, result: JsonObject): AgentEvent {
            val text = ((result["content"] as? JsonArray)?.firstOrNull() as? JsonObject)?.text("text").orEmpty()
            if ((result["isError"] as? JsonPrimitive)?.booleanOrNull == true) {
                return event.copy(status = Status.FAILED, error = text.lineSequence().first().take(MAX_ERROR))
            }
            val body = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return event.copy(status = Status.DONE)
            val moved = (body["results"] as? JsonArray)?.sumOf { ((it as? JsonObject)?.get("past_transactions_moved") as? JsonPrimitive)?.intOrNull ?: 0 }
            return event.copy(
                status = Status.DONE,
                subject = body.text("merchant") ?: event.subject,
                amount = body.text("amount")?.toBigDecimalOrNull() ?: event.amount,
                currency = body.text("currency") ?: event.currency,
                count = listOf("total_matches", "imported", "rows").firstNotNullOfOrNull { (body[it] as? JsonPrimitive)?.intOrNull }
                    ?: moved?.takeIf { it > 0 },
                changes = (body["changes"] as? JsonArray)?.mapNotNull { c ->
                    (c as? JsonObject)?.let { Change(it.text("field").orEmpty(), it.text("from").orEmpty(), it.text("to").orEmpty()) }
                } ?: event.changes,
            )
        }

        private const val MAX_CHANGES = 6
        private const val MAX_ERROR = 200
        private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
