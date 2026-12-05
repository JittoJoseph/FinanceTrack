package com.pennywiseai.tracker.localbridge

import java.time.LocalDateTime

/**
 * In-memory ring of recent problems from background work (the SMS scan's balance
 * updates and the like), read through the USB bridge's `diagnostics` tool. Release
 * builds strip android.util.Log, so without this a silent failure leaves no trace.
 * Nothing is persisted and no money figures are recorded — only what failed and why.
 */
object Diagnostics {
    private const val MAX = 200
    private val entries = ArrayDeque<String>(MAX)

    fun record(source: String, message: String) = synchronized(entries) {
        if (entries.size == MAX) entries.removeFirst()
        entries.addLast("${LocalDateTime.now()} [$source] $message")
    }

    fun record(source: String, e: Throwable) =
        record(source, "${e.javaClass.simpleName}: ${e.message} @ ${e.stackTrace.take(4).joinToString(" < ")}")

    fun snapshot(): List<String> = synchronized(entries) { entries.toList() }

    fun clear() = synchronized(entries) { entries.clear() }
}
