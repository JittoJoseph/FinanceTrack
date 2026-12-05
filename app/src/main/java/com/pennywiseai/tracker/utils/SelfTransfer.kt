package com.pennywiseai.tracker.utils

/**
 * Money the user moves between their own accounts ("UPI/P2A/.../ASHA  MENON",
 * "Deposit by transfer from Ms. ASHAMENON") isn't spending or income. Banks name the
 * payee, so a payee that is the account holder's own name (the profile name) marks it.
 * Rows stay as they are, so balances move, but are left out of totals.
 */
object SelfTransfer {

    private val honorific = Regex("""^(?:mr|mrs|ms|miss|dr|shri|smt)\s+""")

    private fun tokens(s: String?): List<String> =
        s.orEmpty().lowercase()
            .replace(Regex("""[^a-z\s]"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
            .replace(honorific, "")
            .split(' ').filter { it.isNotBlank() }

    /** True when every word of [userName] appears in [payee] (or they match with spaces removed). */
    fun isToSelf(payee: String?, userName: String?): Boolean {
        val name = tokens(userName)
        if (name.isEmpty() || name.joinToString("").length < 4 || name == listOf("user")) return false
        val words = tokens(payee)
        if (words.isEmpty()) return false
        if (words.containsAll(name)) return true
        return words.joinToString("").contains(name.joinToString(""))
    }
}
