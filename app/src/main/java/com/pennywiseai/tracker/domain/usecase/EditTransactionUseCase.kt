package com.pennywiseai.tracker.domain.usecase

import com.pennywiseai.tracker.data.database.entity.TransactionEntity
import com.pennywiseai.tracker.data.repository.AccountBalanceRepository
import com.pennywiseai.tracker.data.repository.TransactionRepository
import javax.inject.Inject

/** Saves an edited transaction and moves the balances it touches. Validation is the caller's. */
class EditTransactionUseCase @Inject constructor(
    private val transactions: TransactionRepository,
    private val balances: AccountBalanceRepository,
) {
    /** [original] is the row as it was before the edit; null skips the incremental balance shift. */
    suspend fun save(original: TransactionEntity?, updated: TransactionEntity) {
        // Pin opening anchors from the PRE-update snapshot for the affected
        // manual accounts, so the recompute after the edit reflects the change
        // (amount/date/account). No-op for SMS accounts. Transfer legs too:
        // pinned after the update, a leg's opening would absorb the edit and
        // its balance would never move (#913).
        listOfNotNull(original, updated).forEach { t ->
            for ((bank, acct) in listOf(
                t.bankName to t.accountNumber,
                t.fromBankName to t.fromAccount,
                t.toBankName to t.toAccount
            )) {
                if (bank != null && acct != null) balances.ensureManualOpening(bank, acct)
            }
        }

        transactions.updateTransaction(updated)

        // Reflect the edit on account balances (#636). One repository
        // call owns every shape of change — type or amount edits on the
        // same account, account moves (revert the old account, apply to
        // the new), and TRANSFER conversions in either direction. It
        // skips manual/cash accounts, whose derived balances the
        // recompute below re-derives.
        val oldBank = original?.bankName
        val oldAccount = original?.accountNumber
        val newBank = updated.bankName
        val newAccount = updated.accountNumber
        val accountChanged = oldBank != newBank || oldAccount != newAccount
        if (original != null && (
                accountChanged ||
                    original.transactionType != updated.transactionType ||
                    original.amount.compareTo(updated.amount) != 0 ||
                    original.fromBankName != updated.fromBankName ||
                    original.toBankName != updated.toBankName ||
                    original.fromAccount != updated.fromAccount ||
                    original.toAccount != updated.toAccount
                )
        ) {
            balances.applyTransactionBalanceShift(original = original, updated = updated)
        }

        // Manual/cash accounts derive their balance from their transactions, so
        // recompute the affected account(s) — this also covers amount/date edits
        // that don't change the account. No-op for SMS accounts.
        if (newBank != null && newAccount != null) balances.recomputeManualBalance(newBank, newAccount)
        if (accountChanged && oldBank != null && oldAccount != null) balances.recomputeManualBalance(oldBank, oldAccount)
    }
}
