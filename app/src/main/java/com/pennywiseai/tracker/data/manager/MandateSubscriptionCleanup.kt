package com.pennywiseai.tracker.data.manager

import android.content.Context
import com.pennywiseai.parser.core.bank.SBIBankParser
import com.pennywiseai.tracker.data.database.PennyWiseDatabase
import com.pennywiseai.tracker.data.database.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Removes the subscriptions versions before 2.28.2 made from SBI messages that don't announce one:
 * a mandate still waiting for approval, a cancelled one, or a one-time one such as a share
 * application. Only rows never paid go, and only when the message they came from no longer reads as
 * a subscription. Runs once.
 */
@Singleton
class MandateSubscriptionCleanup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: PennyWiseDatabase,
) {
    suspend fun runOnce() {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONE, false)) return
        val sbi = SBIBankParser()
        database.withTransaction {
            val subscriptions = database.subscriptionDao()
            subscriptions.getAllSubscriptions().first()
                .filter { it.bankName == sbi.getBankName() && it.lastPaidAt == null }
                .filter { row -> row.smsBody?.let { sbi.isUPIMandateNotification(it) && sbi.parseUPIMandateSubscription(it) == null } == true }
                .forEach { subscriptions.deleteSubscriptionById(it.id) }
        }
        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }

    private companion object {
        const val PREFS = "one_time_fixes"
        const val KEY_DONE = "mandate_subscriptions_cleaned"
    }
}
