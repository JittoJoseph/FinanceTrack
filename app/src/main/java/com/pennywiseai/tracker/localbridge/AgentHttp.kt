package com.pennywiseai.tracker.localbridge

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class AgentRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val caller: String = "",
    val limit: Limit = Limit(),
    private val readBody: () -> ByteArray,
) {
    /** Most bytes the body may have; the handler lowers it for callers it doesn't know. */
    class Limit(var bytes: Int = AgentHttp.MAX_BODY)

    /** Read only when asked for, so a caller without a token can't make the phone buffer much. */
    val body: ByteArray by lazy(LazyThreadSafetyMode.NONE) { readBody() }
}

class AgentResponse(val status: Int, val body: String = "", val type: String = "application/json", val headers: Map<String, String> = emptyMap())

/**
 * Just enough HTTP/1.1 for MCP clients and curl on the local network: one request per
 * connection, bodies by Content-Length or chunked. Answers only callers on a private
 * address reaching the phone over Wi-Fi, a hotspot or a cable, never over mobile data.
 */
class AgentHttp(private val handle: (AgentRequest) -> AgentResponse) {
    @Volatile private var server: ServerSocket? = null
    private var pool: ThreadPoolExecutor? = null

    val port: Int? get() = server?.takeIf { !it.isClosed }?.localPort

    /** Listens on the first free port of [ports]. */
    fun start(ports: List<Int>): Int {
        port?.let { return it }
        val socket = ports.firstNotNullOfOrNull { p ->
            val s = ServerSocket()
            try {
                s.reuseAddress = true
                s.bind(InetSocketAddress("0.0.0.0", p), 16)
                s
            } catch (_: IOException) {
                s.close()
                null
            }
        } ?: throw IOException("No free port")
        val workers = ThreadPoolExecutor(0, MAX_CONNECTIONS, 30, TimeUnit.SECONDS, SynchronousQueue()) { r ->
            Thread(r, "AgentHttp-conn").apply { isDaemon = true }
        }
        server = socket
        pool = workers
        Thread({
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: IOException) { continue }
                try { workers.execute { serve(client) } } catch (_: RejectedExecutionException) { client.close() }
            }
        }, "AgentHttp").apply { isDaemon = true }.start()
        return socket.localPort
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        pool?.shutdown() // not interrupted: a change that's being written finishes
        pool = null
    }

    private fun serve(client: Socket): Unit = client.use {
        try {
            if (!isLocalCaller(client.inetAddress, client.localAddress)) return
            client.soTimeout = READ_TIMEOUT_MS
            val out = client.getOutputStream()
            val response = try {
                val request = read(BufferedInputStream(client.getInputStream()), out, client.inetAddress.hostAddress.orEmpty()) ?: return
                handle(request)
            } catch (e: BadRequest) {
                AgentResponse(e.status, e.message.orEmpty(), "text/plain")
            }
            write(out, response)
        } catch (_: IOException) {
            // The caller hung up.
        }
    }

    class BadRequest(val status: Int, message: String) : Exception(message)

    companion object {
        const val MAX_BODY = 30 * 1024 * 1024
        private const val MAX_CONNECTIONS = 8
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_LINE = 8 * 1024
        private const val MAX_HEADERS = 100

        /** Mobile data and VPN interfaces: the phone must never answer on these. */
        private val NOT_LOCAL = Regex("^(rmnet|r_rmnet|rev_rmnet|ccmni|pdp|ppp|wwan|tun|tap|clat|v4-|dummy|ipsec|lo).*")

        /** The phone's own addresses on Wi-Fi, a hotspot or a cable, Wi-Fi first. */
        fun lanAddresses(): List<Inet4Address> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !NOT_LOCAL.matches(it.name) }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { it.isSiteLocalAddress }
        }.getOrDefault(emptyList())

        fun isLocalCaller(remote: InetAddress, local: InetAddress, own: List<InetAddress> = lanAddresses()): Boolean =
            remote.isLoopbackAddress || (remote is Inet4Address && remote.isSiteLocalAddress && local in own)

        /** Null when the connection closed without sending anything. */
        internal fun read(input: InputStream, out: OutputStream, caller: String): AgentRequest? {
            val first = line(input) ?: return null
            val parts = first.split(' ')
            if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) throw BadRequest(400, "Bad request")
            val headers = HashMap<String, String>()
            while (true) {
                val h = line(input) ?: throw BadRequest(400, "Bad request")
                if (h.isEmpty()) break
                if (headers.size >= MAX_HEADERS) throw BadRequest(431, "Too many headers")
                val colon = h.indexOf(':')
                if (colon <= 0) throw BadRequest(400, "Bad header")
                headers[h.substring(0, colon).trim().lowercase()] = h.substring(colon + 1).trim()
            }
            val limit = AgentRequest.Limit()
            return AgentRequest(parts[0], parts[1].substringBefore('?'), headers, caller, limit) {
                if (headers["expect"].equals("100-continue", ignoreCase = true)) {
                    out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
                    out.flush()
                }
                body(input, headers, limit.bytes)
            }
        }

        private fun body(input: InputStream, headers: Map<String, String>, max: Int): ByteArray {
            if (headers["transfer-encoding"].equals("chunked", ignoreCase = true)) {
                val all = ByteArrayOutputStream()
                while (true) {
                    val size = line(input)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: throw BadRequest(400, "Bad chunk")
                    if (size < 0 || size > max - all.size()) throw BadRequest(413, "Too large")
                    if (size == 0) break
                    all.write(exactly(input, size))
                    line(input)
                }
                return all.toByteArray()
            }
            val length = (headers["content-length"] ?: return ByteArray(0)).toLongOrNull()?.takeIf { it >= 0 } ?: throw BadRequest(400, "Bad length")
            if (length > max) throw BadRequest(413, "Too large")
            return exactly(input, length.toInt())
        }

        private fun exactly(input: InputStream, size: Int): ByteArray {
            val bytes = ByteArray(size)
            var at = 0
            while (at < size) {
                val n = input.read(bytes, at, size - at)
                if (n < 0) throw BadRequest(400, "Body ended early")
                at += n
            }
            return bytes
        }

        private fun line(input: InputStream): String? {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return if (bytes.size() == 0) null else throw BadRequest(400, "Bad request")
                if (b == '\n'.code) return bytes.toString("UTF-8").removeSuffix("\r")
                if (bytes.size() >= MAX_LINE) throw BadRequest(431, "Line too long")
                bytes.write(b)
            }
        }

        internal fun write(out: OutputStream, response: AgentResponse) {
            val body = response.body.toByteArray()
            val head = buildString {
                append("HTTP/1.1 ${response.status} ${REASONS[response.status] ?: "Status"}\r\n")
                if (body.isNotEmpty()) append("Content-Type: ${response.type}; charset=utf-8\r\n")
                append("Content-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n")
                response.headers.forEach { (k, v) -> append("$k: $v\r\n") }
                append("\r\n")
            }
            out.write(head.toByteArray())
            out.write(body)
            out.flush()
        }

        private val REASONS = mapOf(
            200 to "OK", 202 to "Accepted", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found",
            405 to "Method Not Allowed", 409 to "Conflict", 413 to "Content Too Large", 431 to "Request Header Fields Too Large", 500 to "Internal Server Error",
        )
    }
}
