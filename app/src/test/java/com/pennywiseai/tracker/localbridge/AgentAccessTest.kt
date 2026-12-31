package com.pennywiseai.tracker.localbridge

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.util.Base64

class AgentAccessTest {
    private val catalog = File("src/main/assets/agent_tools.json").readText()
    private val calls = mutableListOf<Pair<String, JsonObject>>()
    private val events = mutableListOf<AgentEvent>()
    private var grant = AgentGrant(canEdit = true, canReadMessages = true)
    private var clock = 0L
    private var reply: (String) -> JsonObject = { AgentMcp.toolText("ok", false) }
    private val pairing = AgentPairing { clock }
    private val mcp = AgentMcp(catalog, pairing, { grant }, { n, a -> calls += n to a; reply(n) }, onEvent = { events += it }, now = { clock })
    private val token: String by lazy {
        val asked = pairing.ask("Test agent", "192.168.1.5")!!
        assertTrue(pairing.answer(asked.number))
        pairing.outcome(asked.id).second!!
    }

    private fun send(
        path: String, body: ByteArray = ByteArray(0), method: String = "POST",
        headers: Map<String, String> = mapOf("authorization" to "Bearer $token"),
    ) = runBlocking { mcp.respond(AgentRequest(method, path, headers) { body }) }

    private fun rpc(method: String, params: String = "{}") =
        send("/mcp", """{"jsonrpc":"2.0","id":7,"method":"$method","params":$params}""".toByteArray())

    private fun toolNames() = Json.parseToJsonElement(rpc("tools/list").body).jsonObject["result"]!!.jsonObject["tools"]!!
        .jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }

    private fun call(name: String, args: String = "{}") = rpc("tools/call", """{"name":"$name","arguments":$args}""")

    @Test
    fun `without a token no tool runs and the body is never read`() = runBlocking {
        token // someone else is connected
        for (header in listOf(null, "Bearer ", "Bearer nope", "Basic $token", "Bearer ${token}0")) {
            for (path in listOf("/mcp", "/upload")) {
                val headers = header?.let { mapOf("authorization" to it) } ?: emptyMap()
                assertEquals("$path $header", 401, mcp.respond(AgentRequest("POST", path, headers) { error("read the body") }).status)
            }
        }
        assertEquals(404, send("/other").status)
    }

    @Test
    fun `a request still arriving when the user leaves does nothing`() = runBlocking {
        val body = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"list_accounts","arguments":{}}}""".toByteArray()
        val late = AgentRequest("POST", "/mcp", mapOf("authorization" to "Bearer $token")) { pairing.end(); body }
        assertEquals(401, mcp.respond(late).status)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `web pages are refused`() {
        for (path in listOf("/", "/connect", "/mcp")) {
            assertEquals(403, send(path, headers = mapOf("origin" to "https://example.com")).status)
        }
        assertNull(pairing.pending)
    }

    private fun connect() = Json.parseToJsonElement(
        send("/connect", """{"name":"Claude Code"}""".toByteArray(), headers = emptyMap()).body
    ).jsonObject.mapValues { it.value.jsonPrimitive.content }

    @Test
    fun `the right number lets the agent in and only it gets the token`() {
        val asked = connect()
        val shown = pairing.pending!!
        assertEquals("Claude Code", shown.name)
        assertEquals(3, shown.options.toSet().size)
        assertTrue(asked.getValue("number").toInt() in shown.options)
        // The other numbers never leave the phone.
        assertFalse(shown.options.filter { it != shown.number }.any { o -> asked.filterKeys { it != "connect_id" && it != "then" }.values.any { o.toString() in it } })
        assertEquals("a second agent can't ask meanwhile", 409, send("/connect", headers = emptyMap()).status)
        assertTrue(pairing.answer(shown.number))
        assertEquals(404, send("/connect/guess", method = "GET", headers = emptyMap()).status)
        val outcome = send("/connect/${asked["connect_id"]}", method = "GET", headers = emptyMap()).body
        val given = Json.parseToJsonElement(outcome).jsonObject["token"]!!.jsonPrimitive.content
        assertTrue(pairing.allows(given))
        pairing.end()
        assertFalse("leaving the page ends it", pairing.allows(given))
        assertEquals(404, send("/connect/${asked["connect_id"]}", method = "GET", headers = emptyMap()).status)
    }

    @Test
    fun `one wrong number, Not me or two minutes ends the request`() {
        for (tap in listOf<(AgentPairing.Request) -> Unit>(
            { r -> assertFalse(pairing.answer(r.options.first { it != r.number })) },
            { assertFalse(pairing.answer(null)) },
        )) {
            val asked = connect()
            val request = pairing.pending!!
            tap(request)
            assertFalse("no second try", pairing.answer(request.number))
            val body = send("/connect/${asked["connect_id"]}", method = "GET", headers = emptyMap()).body
            assertTrue(body.contains("denied") && !body.contains("\"token\""))
        }
        connect()
        val late = pairing.pending!!
        clock += AgentPairing.ASK_TTL_MS
        assertFalse(pairing.answer(late.number))
        assertNull(pairing.client)
    }

    @Test
    fun `initialize, notifications and unknown methods follow MCP`() {
        val hello = rpc("initialize", """{"protocolVersion":"2025-06-18"}""")
        assertTrue(hello.body.contains("\"protocolVersion\":\"2025-06-18\"") && hello.body.contains("\"id\":7"))
        val note = send("/mcp", """{"jsonrpc":"2.0","method":"notifications/initialized"}""".toByteArray())
        assertEquals(202, note.status)
        assertTrue(rpc("nope").body.contains("-32601"))
        assertEquals(400, send("/mcp", "not json".toByteArray()).status)
        assertEquals(405, send("/mcp", method = "GET").status)
    }

    @Test
    fun `each permission decides both what is listed and what runs`() {
        grant = grant.copy(canEdit = false, canReadMessages = false)
        val names = toolNames()
        assertTrue("search_transactions" in names)
        for (tool in listOf("add_transaction", "delete_transaction", "statement_import", "read_sms", "sql_query", "sql_exec")) {
            assertFalse(tool, tool in names)
            call(tool, """{"sql":"SELECT 1"}""")
        }
        assertTrue(calls.isEmpty())
        grant = grant.copy(canEdit = true, canReadMessages = true)
        assertTrue(toolNames().containsAll(listOf("add_transaction", "read_sms", "sql_query")))
        assertFalse("raw writes stay on USB", "sql_exec" in toolNames())
        call("add_transaction", """{"amount":"250"}""")
        assertEquals("add_transaction", calls.single().first)
    }

    @Test
    fun `sql is for reading`() {
        assertTrue(AgentMcp.isRead(" select * from transactions"))
        assertTrue(AgentMcp.isRead("WITH t AS (SELECT 1) SELECT * FROM t"))
        for (sql in listOf("DELETE FROM transactions", "PRAGMA query_only=0", "ATTACH 'x' AS y", "WITH t AS (SELECT 1) DELETE FROM transactions", "")) {
            assertFalse(sql, AgentMcp.isRead(sql))
        }
    }

    @Test
    fun `an uploaded statement reaches the importer and expires`() {
        val pdf = "%PDF-1.7 made up".toByteArray()
        assertEquals(400, send("/upload", "hello".toByteArray()).status)
        val id = Json.parseToJsonElement(send("/upload", pdf).body).jsonObject["upload_id"]!!.jsonPrimitive.content
        call("statement_preview", """{"upload_id":"$id","password":"p"}""")
        val args = calls.single().second
        assertArrayEquals(pdf, Base64.getDecoder().decode(args["pdf_base64"]!!.jsonPrimitive.content))
        assertEquals(JsonPrimitive("p"), args["password"])
        clock += AgentMcp.UPLOAD_TTL_MS + 1
        assertTrue(call("statement_preview", """{"upload_id":"$id"}""").body.contains("isn't there"))
        assertEquals(1, calls.size)
    }

    @Test
    fun `the first page explains itself without giving anything away`() {
        val page = send("/", method = "GET", headers = mapOf("host" to "192.168.1.20:8765")).body
        assertTrue(page.startsWith("FinanceTrack on the user's phone"))
        assertTrue(page.contains("http://192.168.1.20:8765/connect"))
    }

    @Test
    fun `what the agent does becomes events the page can show`() {
        reply = { AgentMcp.toolText("""{"merchant":"Corner Cafe","amount":"120","currency":"INR","changes":[{"field":"category","from":"Others","to":"Food"}]}""", false) }
        call("edit_transaction", """{"transaction_id":4,"category":"Food"}""")
        assertEquals(listOf(AgentEvent.Status.RUNNING, AgentEvent.Status.DONE), events.map { it.status })
        assertEquals(events[0].id, events[1].id)
        with(events[1]) {
            assertEquals(AgentEvent.Kind.EDIT, kind)
            assertEquals("Corner Cafe", subject)
            assertEquals(AgentEvent.Change("category", "Others", "Food"), changes.single())
        }
        reply = { AgentMcp.toolText("No transaction 9.", true) }
        call("delete_transaction", """{"transaction_id":9}""")
        assertEquals(AgentEvent.Status.FAILED, events.last().status)
        assertEquals("No transaction 9.", events.last().error)
    }

    @Test
    fun `works over a real socket, chunked bodies included`() {
        val http = AgentHttp { request -> runBlocking { mcp.respond(request) } }
        val port = http.start(listOf(0))
        try {
            for (chunked in listOf(false, true)) {
                val c = URI("http://127.0.0.1:$port/mcp").toURL().openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer $token")
                if (chunked) c.setChunkedStreamingMode(16)
                c.outputStream.use { it.write("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""".toByteArray()) }
                assertEquals(200, c.responseCode)
                assertTrue(c.inputStream.bufferedReader().readText().contains("₹").not())
            }
            // Oversized is refused from its header, without sending it.
            Socket("127.0.0.1", port).use { s ->
                s.getOutputStream().write("POST /upload HTTP/1.1\r\nAuthorization: Bearer $token\r\nContent-Length: 999999999\r\n\r\n".toByteArray())
                assertTrue(s.getInputStream().bufferedReader().readLine().contains("413"))
            }
        } finally {
            http.stop()
        }
        assertNull(http.port)
    }

    @Test
    fun `only callers on the phone's own network get in`() {
        fun ip(s: String) = InetAddress.getByName(s)
        val own = listOf(ip("192.168.1.20"))
        assertTrue(AgentHttp.isLocalCaller(ip("192.168.1.5"), own[0], own))
        assertFalse("public caller", AgentHttp.isLocalCaller(ip("8.8.8.8"), own[0], own))
        assertFalse("over mobile data", AgentHttp.isLocalCaller(ip("10.1.2.3"), ip("10.9.9.9"), own))
        assertFalse("ipv6", AgentHttp.isLocalCaller(ip("2001:db8::1"), ip("2001:db8::2"), own))
    }

    @Test
    fun `every listed tool has a handler`() {
        val handled = Regex("\"([a-z_]+)\" ->").findAll(
            listOf("BridgeTools", "UsbBridge").joinToString { File("src/main/java/com/pennywiseai/tracker/localbridge/$it.kt").readText() }
        ).map { it.groupValues[1] }.toSet() + "read_sms"
        assertEquals(emptyList<String>(), toolNames() - handled)
    }
}
