package com.pennywiseai.tracker.domain.usecase

import com.pennywiseai.tracker.data.database.PennyWiseDatabase
import com.pennywiseai.tracker.data.database.withTransaction
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A charge the bank undoes ("INR 108.25 was reversed in A/c ...": card verification holds,
 * failed payments) is neither spending nor income. Both SMS still arrive, so each reversal
 * is paired with the charge it cancels — same bank and account, same amount, the latest
 * counted spend in the [WINDOW] before it (or up to [LEAD] after, when the bank's
 * texts arrive out of order) — and both are left out of totals. The rows
 * stay, so the account balance moves out and back in.
 */
@Singleton
class PairReversalsUseCase @Inject constructor(private val database: PennyWiseDatabase) {

    /** @return how many reversal/charge pairs were made. */
    suspend fun execute(): Int = database.withTransaction {
        val dao = database.transactionDao()
        val now = LocalDateTime.now()
        val used = HashSet<Long>()
        var paired = 0
        for (reversal in dao.getUnpairedReversals().sortedBy { it.dateTime }) {
            val bank = reversal.bankName ?: continue
            val charge = dao.getCountedSpendsBetween(
                // Banks sometimes text the reversal a moment before the charge.
                bank, reversal.accountNumber, reversal.dateTime.minus(WINDOW), reversal.dateTime.plus(LEAD)
            ).firstOrNull { it.id !in used && it.currency == reversal.currency && it.amount.compareTo(reversal.amount) == 0 }
                ?: continue
            used += charge.id
            dao.setExcludedFromAnalytics(charge.id, true, now)
            dao.setExcludedFromAnalytics(reversal.id, true, now)
            paired++
        }
        paired
    }

    private companion object {
        val WINDOW: java.time.Duration = java.time.Duration.ofDays(7)
        val LEAD: java.time.Duration = java.time.Duration.ofHours(1)
    }
}
