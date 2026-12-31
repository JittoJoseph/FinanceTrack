package com.pennywiseai.tracker.data.repository

import android.content.Context
import android.provider.Telephony
import android.util.Log
import com.pennywiseai.parser.core.bank.BankParserFactory
import com.pennywiseai.tracker.utils.BlockedMoney
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Finds the money banks said they blocked, straight from the SMS inbox: nothing about it is stored. */
@Singleton
class BlockedMoneyReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val inbox: SmsInboxReader
) {
    /** Oldest first, those the bank said are over included. */
    suspend fun holds(bankName: String, accountLast4: String, upTo: LocalDateTime): List<BlockedMoney.Hold> =
        withContext(Dispatchers.IO) {
            if (!inbox.canRead()) return@withContext emptyList()
            try {
                read(bankName, accountLast4, upTo)
            } catch (e: Exception) {
                Log.e("BlockedMoneyReader", "Couldn't read blocked money", e)
                emptyList()
            }
        }

    private fun read(bankName: String, accountLast4: String, upTo: LocalDateTime): List<BlockedMoney.Hold> {
        val zone = ZoneId.systemDefault()
        val from = upTo.minusDays(BlockedMoney.MAX_AGE_DAYS).atZone(zone).toInstant().toEpochMilli()
        val found = mutableListOf<BlockedMoney.Hold>()
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} >= ? AND (${Telephony.Sms.BODY} LIKE ? OR ${Telephony.Sms.BODY} LIKE ? OR ${Telephony.Sms.BODY} LIKE ?)",
            arrayOf(from.toString(), "%blocked%", "%mandate%", "%unbl%"),
            "${Telephony.Sms.DATE} ASC"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val sender = cursor.getString(0) ?: continue
                val body = cursor.getString(1) ?: continue
                val hold = BankParserFactory.getParsers(sender)
                    .filter { it.getBankName() == bankName }
                    .firstNotNullOfOrNull { it.parseFundsHold(body) }
                if (hold == null) {
                    found.replaceAll { if (it.funds.isEndedBy(body)) it.copy(ended = true) else it }
                } else if (hold.accountLast4 == accountLast4 && found.none { it.funds == hold && hold.umn != null }) {
                    found += BlockedMoney.Hold(hold, LocalDateTime.ofInstant(Instant.ofEpochMilli(cursor.getLong(2)), zone))
                }
            }
        }
        return found
    }
}
