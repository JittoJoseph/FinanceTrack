package com.pennywiseai.tracker.localbridge

import java.security.SecureRandom

/**
 * Lets one agent in, by number matching: the agent shows the user one number, the phone shows
 * three, and the user taps the one they were told. The number that opens the door is chosen on
 * the phone's screen, so nothing on the network can approve itself.
 */
class AgentPairing(private val now: () -> Long = System::currentTimeMillis) {
    class Request internal constructor(
        /** Secret: only whoever asked can collect the token. */
        val id: String,
        val name: String,
        val address: String,
        val number: Int,
        val options: List<Int>,
        internal val at: Long,
    )

    enum class Outcome { WAITING, APPROVED, DENIED, UNKNOWN }

    var pending: Request? = null
        @Synchronized get() = field?.takeIf { now() - it.at < ASK_TTL_MS }
        private set
    private var approved: Request? = null
    private var token: String? = null
    private val denied = LinkedHashSet<String>()

    val client: Request? @Synchronized get() = approved

    /** Null while someone else is asking or connected. */
    @Synchronized
    fun ask(name: String, address: String): Request? {
        if (pending != null || approved != null) return null
        val numbers = (10..99).shuffled(random).take(3)
        val shown = name.filter { it.isLetterOrDigit() || it in " .-_()" }.trim().take(MAX_NAME).ifEmpty { "AI agent" }
        return Request(randomHex(16), shown, address, numbers[random.nextInt(3)], numbers, now()).also { pending = it }
    }

    /** The user's tap; null is "Not me". One wrong tap ends the request. True when the agent is in. */
    @Synchronized
    fun answer(number: Int?): Boolean {
        val request = pending ?: return false
        pending = null
        if (number != request.number) {
            denied += request.id
            return false
        }
        approved = request
        token = randomHex(32)
        return true
    }

    @Synchronized
    fun outcome(id: String): Pair<Outcome, String?> = when {
        same(approved?.id, id) -> Outcome.APPROVED to token
        same(pending?.id, id) -> Outcome.WAITING to null
        id in denied -> Outcome.DENIED to null
        else -> Outcome.UNKNOWN to null
    }

    @Synchronized
    fun allows(given: String?): Boolean = given != null && same(token, given)

    /** Whoever was in, or asking, no longer is. */
    @Synchronized
    fun end() {
        pending = null
        approved = null
        token = null
        denied.clear()
    }

    companion object {
        const val ASK_TTL_MS = 120_000L
        private const val MAX_NAME = 32
        private val random = SecureRandom()

        internal fun randomHex(bytes: Int): String =
            ByteArray(bytes).also { random.nextBytes(it) }.joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }

        private fun same(a: String?, b: String) = a != null && java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    }
}
