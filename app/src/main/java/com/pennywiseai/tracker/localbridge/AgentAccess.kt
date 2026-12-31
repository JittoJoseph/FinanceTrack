package com.pennywiseai.tracker.localbridge

import android.content.Context
import android.provider.Telephony
import android.util.Log
import com.pennywiseai.tracker.data.repository.SmsInboxReader
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A live session with an AI agent on the same network. The user starts it on the AI agent page and
 * it runs, in the background too ([AgentAccessService]), until they stop it there or from the
 * notification. Then the port is shut and the agent's token is worthless. Nothing listens at any
 * other time, and it doesn't come back by itself after the phone restarts.
 */
@Singleton
class AgentAccess @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bridge: UsbBridge,
    private val inbox: SmsInboxReader,
) {
    data class State(
        val listening: Boolean = false,
        val failed: Boolean = false,
        /** `192.168.1.20:8765`; null without a local network. */
        val address: String? = null,
        val asking: AgentPairing.Request? = null,
        val client: AgentPairing.Request? = null,
        /** Newest first. */
        val events: List<AgentEvent> = emptyList(),
        val canEdit: Boolean = true,
        val canReadMessages: Boolean = false,
        /** The AI agent page is on screen, so it needs no notification to ask there. */
        val pageShown: Boolean = false,
    ) {
        /** What the agent is doing right now. */
        val working: AgentEvent? get() = events.firstOrNull { it.status == AgentEvent.Status.RUNNING }
    }

    private val prefs by lazy { context.getSharedPreferences("agent_access", Context.MODE_PRIVATE) }
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watcher: Job? = null
    private val pairing = AgentPairing()
    private val mcp by lazy {
        AgentMcp(
            catalogJson = context.assets.open("agent_tools.json").bufferedReader().use { it.readText() },
            pairing = pairing,
            grant = { state.value.let { AgentGrant(it.canEdit, it.canReadMessages) } },
            call = { tool, args -> if (tool == "read_sms") readSms(args) else bridge.handle(tool, args) },
            onPairing = ::showPairing,
            onEvent = ::record,
        )
    }
    private val http = AgentHttp { request -> runBlocking { mcp.respond(request) } }

    init {
        _state.update { it.copy(canEdit = prefs.getBoolean(CAN_EDIT, true), canReadMessages = prefs.getBoolean(CAN_READ_MESSAGES, false)) }
    }

    fun setCanEdit(on: Boolean) {
        prefs.edit().putBoolean(CAN_EDIT, on).apply()
        _state.update { it.copy(canEdit = on) }
    }

    fun setCanReadMessages(on: Boolean) {
        prefs.edit().putBoolean(CAN_READ_MESSAGES, on).apply()
        _state.update { it.copy(canReadMessages = on) }
    }

    @Synchronized
    fun open() {
        if (http.port != null) return
        pairing.end() // nothing carries over from the last session
        val port = try {
            http.start((AgentMcp.PORT..AgentMcp.PORT + 9).toList())
        } catch (_: java.io.IOException) {
            _state.update { it.copy(failed = true) }
            return
        }
        _state.update { it.copy(listening = true, failed = false, events = emptyList()) }
        try {
            AgentAccessService.start(context)
        } catch (e: Exception) {
            Log.e("AgentAccess", "Couldn't start the session's service", e)
            close()
            _state.update { it.copy(failed = true) }
            return
        }
        watcher = scope.launch {
            // Polled: turning a hotspot on doesn't reach ConnectivityManager's callbacks.
            while (true) {
                val ip = AgentHttp.lanAddresses().firstOrNull()?.hostAddress
                _state.update { if (it.listening) it.copy(address = ip?.let { a -> "$a:$port" }) else it }
                showPairing() // a request nobody answered runs out
                delay(NETWORK_POLL_MS)
            }
        }
    }

    @Synchronized
    fun close() {
        watcher?.cancel()
        watcher = null
        pairing.end()
        http.stop()
        if (state.value.listening) mcp.clearUploads()
        // What it did stays on the page until the next session.
        _state.update {
            State(
                canEdit = it.canEdit, canReadMessages = it.canReadMessages, pageShown = it.pageShown,
                events = it.events.filter { e -> e.status != AgentEvent.Status.RUNNING }
            )
        }
    }

    /** The number the user tapped; null is "Not me". */
    fun answer(number: Int?): Boolean = pairing.answer(number).also { showPairing() }

    fun setPageShown(shown: Boolean) = _state.update { it.copy(pageShown = shown) }

    private fun showPairing() = _state.update {
        if (it.listening) it.copy(asking = pairing.pending, client = pairing.client) else it
    }

    private fun record(event: AgentEvent) = _state.update { s ->
        if (!s.listening) return@update s
        val known = s.events.any { it.id == event.id }
        s.copy(events = if (known) s.events.map { if (it.id == event.id) event else it } else (listOf(event) + s.events).take(MAX_EVENTS))
    }

    // --- SMS -------------------------------------------------------------------------------

    private fun readSms(args: JsonObject): JsonObject {
        fun text(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        fun day(key: String, plus: Long) = text(key)?.let {
            LocalDate.parse(it).plusDays(plus).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
        if (!inbox.canRead()) return AgentMcp.toolText("FinanceTrack doesn't have the SMS permission on this phone.", isError = true)
        val where = mutableListOf<String>()
        val values = mutableListOf<String>()
        try {
            day("from", 0)?.let { where += "${Telephony.Sms.DATE} >= ?"; values += it.toString() }
            day("to", 1)?.let { where += "${Telephony.Sms.DATE} < ?"; values += it.toString() }
        } catch (_: java.time.format.DateTimeParseException) {
            return AgentMcp.toolText("Give from and to as YYYY-MM-DD.", isError = true)
        }
        val sender = text("sender")
        val query = text("query")
        val limit = ((args["limit"] as? JsonPrimitive)?.intOrNull ?: 50).coerceIn(1, 500)
        var matches = 0
        val body = buildJsonObject {
            putJsonArray("messages") {
                context.contentResolver.query(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                    where.joinToString(" AND ").ifEmpty { null },
                    values.toTypedArray(),
                    "${Telephony.Sms.DATE} DESC"
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val from = cursor.getString(0).orEmpty()
                        val message = cursor.getString(1).orEmpty()
                        if (sender != null && !from.contains(sender, ignoreCase = true)) continue
                        if (query != null && !message.contains(query, ignoreCase = true)) continue
                        if (matches++ >= limit) continue
                        add(buildJsonObject {
                            put("sender", from)
                            put("date", Instant.ofEpochMilli(cursor.getLong(2)).atZone(ZoneId.systemDefault()).toLocalDateTime().toString())
                            put("body", message)
                        })
                    }
                }
            }
            put("total_matches", matches)
        }
        return AgentMcp.toolText(body.toString(), isError = false)
    }

    private companion object {
        const val CAN_EDIT = "can_edit"
        const val CAN_READ_MESSAGES = "can_read_messages"
        const val NETWORK_POLL_MS = 3_000L
        const val MAX_EVENTS = 200
    }
}
