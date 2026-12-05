package com.pennywiseai.tracker.domain.usecase

import com.pennywiseai.tracker.data.database.PennyWiseDatabase
import com.pennywiseai.tracker.data.database.entity.TransactionEntity
import com.pennywiseai.tracker.data.database.entity.TransactionType
import com.pennywiseai.tracker.data.database.withTransaction
import com.pennywiseai.tracker.data.mapper.BuiltinCategoryNames
import com.pennywiseai.tracker.data.repository.MerchantMappingRepository
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tidies what SMS and app notifications leave behind, after every scan and live message:
 *
 * 1. **Reversals** ([PairReversalsUseCase]): a charge the bank undid leaves totals.
 * 2. **UPI app rows**: a payment the UPI app notified about (Google Pay, super.money) is
 *    usually also texted by the bank. The bank's row wins — it knows the account, so the
 *    balance moves — and takes the app's payee name when it only had a placeholder
 *    ("UPI Payment"). The app's row is soft-deleted, kept so a rebuild can re-apply the name.
 *    With no bank row (some banks don't text every payment) the app's row stands alone.
 * 3. **Split repayments**: a bill the user split in the app ("Split with") makes each
 *    person owe their share as a loan. Money in from that person after the bill repays it
 *    ([LoanRepository.recordRepayment], capped at what's owed), so it's neither income nor
 *    a refund — the split already took their share off the user's spending.
 * 4. **Shares back**: when friends split a bill outside the app, the one who paid gets everyone's share by
 *    UPI. That money isn't income; it makes the bill smaller. Money in from a person is
 *    treated as a share of a larger food or outing spend, or one with no named payee
 *    (a card/UPI "UPI Payment"), made in the
 *    [SHARE_WINDOW] before it, or of
 *    Food & Dining when it comes from someone the user splits food with. It's marked as a
 *    refund (DEDUCT_SPENT) against that category, so spending and budgets net it off.
 */
@Singleton
class ReconcilePaymentsUseCase @Inject constructor(
    private val database: PennyWiseDatabase,
    private val pairReversals: PairReversalsUseCase,
    private val mappings: MerchantMappingRepository,
    private val loans: com.pennywiseai.tracker.data.repository.LoanRepository,
    private val preferences: com.pennywiseai.tracker.data.preferences.UserPreferencesRepository,
    private val subscriptions: com.pennywiseai.tracker.data.repository.SubscriptionRepository,
) {

    suspend fun execute() {
        pairReversals.execute()
        mergeUpiAppRows()
        excludeSelfTransfers()
        applyRememberedCategories()
        linkSplitRepayments()
        linkSplitWaysRepayments()
        tagSharesBack()
        matchRecurringBills()
    }

    /**
     * A recent payment that pays a regular bill but wasn't matched when it arrived — its
     * category was set afterwards, or it came from a statement — marks the bill paid now.
     * A bill only moves forward a cycle per payment, so a row is never counted twice.
     */
    private suspend fun matchRecurringBills() = database.withTransaction {
        val dao = database.transactionDao()
        for (row in dao.getCountedSpendsSince(LocalDateTime.now().minus(BILL_LOOKBACK))) {
            if (row.isRecurring) continue
            val bill = subscriptions.matchTransactionToSubscription(row) ?: continue
            dao.updateTransaction(row.copy(isRecurring = true, updatedAt = LocalDateTime.now()))
            subscriptions.recordCharge(bill, row.dateTime.toLocalDate())
        }
    }

    private suspend fun mergeUpiAppRows() = database.withTransaction {
        val dao = database.transactionDao()
        val now = LocalDateTime.now()
        for (app in dao.getRowsOfBank(UPI_APP_BANK)) {
            val bankRow = dao.getLiveRowsBetweenExcludingBank(
                UPI_APP_BANK, app.dateTime.minus(MERGE_WINDOW), app.dateTime.plus(MERGE_WINDOW)
            ).filter { it.currency == app.currency && it.amount.compareTo(app.amount) == 0 && sameDirection(it, app) }
                .minByOrNull { Duration.between(it.dateTime, app.dateTime).abs() } ?: continue
            if (isPlaceholder(bankRow.merchantName) && !isPlaceholder(app.merchantName)) {
                dao.setMerchantName(bankRow.id, app.merchantName, now)
            }
            if (!app.isDeleted) dao.softDeleteTransaction(app.id)
        }
    }

    /** Money moved between the user's own accounts, from any source (SMS, notification, statement). */
    private suspend fun excludeSelfTransfers() = database.withTransaction {
        val holder = preferences.userPreferences.first().userName
        val dao = database.transactionDao()
        val now = LocalDateTime.now()
        for (row in dao.getCountedRowsSince(now.minus(LOOKBACK))) {
            if (!com.pennywiseai.tracker.utils.SelfTransfer.isToSelf(row.merchantName, holder)) continue
            dao.setExcludedFromAnalytics(row.id, true, now)
            if (row.budgetImpactType != null) dao.clearShareBack(row.id, now)
        }
    }

    /**
     * A row still in Others whose payee the user already filed somewhere — imported from a
     * statement, or spelled a little differently ("Sample K P" / "Sample KP") — goes there.
     */
    private suspend fun applyRememberedCategories() = database.withTransaction {
        val others = BuiltinCategoryNames.current("Others")
        val categoryOf = mappings.getAllMappingsAsMap().mapKeys { personKey(it.key) }.filterKeys { it.length >= 3 }
        if (categoryOf.isEmpty()) return@withTransaction
        val incomeCategories = database.categoryDao().getAllCategoriesList().filter { it.isIncome }.map { it.name }.toSet()
        val dao = database.transactionDao()
        val moves = dao.getCountedRowsSince(LocalDateTime.now().minus(LOOKBACK)).filter { row ->
            row.category == others && row.transactionType != TransactionType.INCOME && row.transactionType != TransactionType.TRANSFER
        }.mapNotNull { row ->
            val target = categoryOf[personKey(row.merchantName)] ?: return@mapNotNull null
            if (target == others || target in incomeCategories) null else row.id to target
        }
        for ((target, ids) in moves.groupBy({ it.second }, { it.first })) {
            dao.moveCategory(ids, others, target)
        }
    }

    private suspend fun linkSplitRepayments() {
        val loanDao = database.loanDao()
        val owedBy = loanDao.getActiveLoans().first()
            .filter { it.direction == com.pennywiseai.tracker.data.database.entity.LoanDirection.LENT && it.remainingAmount.signum() > 0 }
        if (owedBy.isEmpty()) return
        val dao = database.transactionDao()
        // A split share's bill is the shared spend; a plain loan's is its first linked row.
        val billDate = owedBy.associate {
            it.id to (loanDao.getFirstSharedTransactionForLoan(it.id) ?: loanDao.getOriginalTransactionForLoan(it.id))?.dateTime
        }
        // What each share still owes, kept up to date as this pass links money to it, so a
        // share repaid a moment ago doesn't take the next payment too.
        val stillOwed = owedBy.associate { it.id to it.remainingAmount }.toMutableMap()
        for (income in dao.getUnlinkedIncomeSince(LocalDateTime.now().minus(LOOKBACK))) {
            val payer = personKey(income.merchantName)
            if (payer.length < 3 || isPlaceholder(income.merchantName)) continue
            // The oldest open share this person owes for a bill paid before their money came.
            val loan = owedBy.filter { l ->
                l.currency == income.currency && samePerson(personKey(l.personName), payer) &&
                    (stillOwed[l.id]?.signum() ?: 0) > 0 &&
                    (billDate[l.id]?.let { !income.dateTime.isBefore(it) } ?: false)
            }.minByOrNull { it.createdAt } ?: continue
            runCatching {
                loans.recordRepayment(loan.id, income.id)
                dao.clearShareBack(income.id, LocalDateTime.now())
                stillOwed[loan.id] = (stillOwed.getValue(loan.id) - income.amount).max(BigDecimal.ZERO)
            }
        }
        foldSplitsIntoLargerPayments(billDate)
    }

    /**
     * A friend often settles several split bills with one payment (a Google Pay group's
     * total). When a payment repays one share with money to spare, the same person's other
     * unpaid shares from bills before it are folded in, so the one payment settles them all.
     */
    private suspend fun foldSplitsIntoLargerPayments(billDate: Map<Long, LocalDateTime?>) {
        val loanDao = database.loanDao()
        val dao = database.transactionDao()
        for (payment in dao.getCappedRepaymentsSince(LocalDateTime.now().minus(LOOKBACK))) {
            var current = payment
            while (true) {
                val applied = current.loanContribution ?: break
                if (applied >= current.amount) break
                val paidLoanId = current.loanId ?: break
                val payer = personKey(current.merchantName)
                val open = loanDao.getActiveLoans().first().filter { l ->
                    l.id != paidLoanId && l.direction == com.pennywiseai.tracker.data.database.entity.LoanDirection.LENT &&
                        l.currency == current.currency && l.remainingAmount.signum() > 0 &&
                        samePerson(personKey(l.personName), payer) &&
                        (billDate[l.id] ?: loanDao.getFirstSharedTransactionForLoan(l.id)?.dateTime)
                            ?.let { !current.dateTime.isBefore(it) } == true
                }.minByOrNull { it.createdAt } ?: break
                val moved = runCatching { loans.foldIntoPaidLoan(paidLoanId, open.id, current.id) }.getOrDefault(false)
                if (!moved) break
                current = dao.getTransactionById(current.id) ?: break
            }
        }
    }

    /**
     * A bill split "N ways" without names ([com.pennywiseai.tracker.domain.loan.SplitWays]) is
     * repaid by whoever sends a whole number of shares in the weeks after it. The latest
     * such bill before the money wins; a payer the user files elsewhere (family, rent,
     * salary) or the user's own transfer never counts.
     */
    private suspend fun linkSplitWaysRepayments() {
        val loanDao = database.loanDao()
        val pools = loanDao.getActiveLoans().first().filter {
            it.direction == com.pennywiseai.tracker.data.database.entity.LoanDirection.LENT && it.remainingAmount.signum() > 0
        }.mapNotNull { loan ->
            val ways = com.pennywiseai.tracker.domain.loan.SplitWays.waysOf(loan.note) ?: return@mapNotNull null
            loanDao.getFirstSharedTransactionForLoan(loan.id)?.let { Triple(loan, it, ways) }
        }
        if (pools.isEmpty()) return
        val dao = database.transactionDao()
        val holder = preferences.userPreferences.first().userName
        val food = BuiltinCategoryNames.current("Food & Dining")
        val others = BuiltinCategoryNames.current("Others")
        val categoryOf = mappings.getAllMappingsAsMap().mapKeys { personKey(it.key) }
        val stillOwed = pools.associate { it.first.id to it.first.remainingAmount }.toMutableMap()
        for (income in dao.getUnlinkedIncomeSince(LocalDateTime.now().minus(LOOKBACK))) {
            if (isPlaceholder(income.merchantName) || com.pennywiseai.tracker.utils.SelfTransfer.isToSelf(income.merchantName, holder)) continue
            val known = categoryOf[personKey(income.merchantName)]
            if (known != null && known != food && known != others) continue
            val pool = pools.filter { (loan, bill, ways) ->
                bill.currency == income.currency &&
                    !income.dateTime.isBefore(bill.dateTime) && income.dateTime.isBefore(bill.dateTime.plus(WAYS_WINDOW)) &&
                    (stillOwed[loan.id] ?: BigDecimal.ZERO) + BigDecimal.ONE >= income.amount &&
                    com.pennywiseai.tracker.domain.loan.SplitWays.sharesIn(income.amount, bill.amount, ways) != null
            }.maxByOrNull { it.second.dateTime } ?: continue
            runCatching {
                loans.recordRepayment(pool.first.id, income.id)
                dao.clearShareBack(income.id, LocalDateTime.now())
                stillOwed[pool.first.id] = (stillOwed.getValue(pool.first.id) - income.amount).max(BigDecimal.ZERO)
            }
        }
    }

    /** "sample" (typed in the split) is "samplekp" (as the bank prints it). */
    private fun samePerson(a: String, b: String): Boolean =
        a.length >= 3 && b.length >= 3 && (a == b || a.startsWith(b) || b.startsWith(a))

    private suspend fun tagSharesBack() = database.withTransaction {
        val dao = database.transactionDao()
        val now = LocalDateTime.now()
        val since = now.minus(LOOKBACK)
        val food = BuiltinCategoryNames.current("Food & Dining")
        val categoryOf = mappings.getAllMappingsAsMap().mapKeys { personKey(it.key) }
        val spends = dao.getCountedSpendsSince(since.minus(SHARE_WINDOW))
        val splitFriends = spends.filter { it.category == food }.map { personKey(it.merchantName) }.toSet() +
            categoryOf.filterValues { it == food }.keys
        val claimed = HashMap<Long, BigDecimal>()
        // What friends split: eating out, outings, and spends with no named payee (card/UPI).
        val splittable = setOf(food, BuiltinCategoryNames.current("Entertainment"))

        for (income in dao.getUnclassifiedIncomeSince(since)) {
            val person = personKey(income.merchantName)
            if (person.isEmpty() || isPlaceholder(income.merchantName) || income.amount > MAX_SHARE) continue
            // A payee the user files elsewhere (family, rent) isn't splitting a bill.
            val known = categoryOf[person]
            if (known != null && known != food && known != BuiltinCategoryNames.current("Others")) continue

            // The latest larger shared-able spend before it whose shares so far still leave room.
            val bill = spends.lastOrNull { s ->
                (s.category in splittable || isPlaceholder(s.merchantName)) &&
                !s.dateTime.isAfter(income.dateTime) &&
                    s.dateTime.isAfter(income.dateTime.minus(SHARE_WINDOW)) &&
                    s.currency == income.currency &&
                    s.amount > income.amount &&
                    (claimed[s.id] ?: BigDecimal.ZERO) + income.amount < s.amount
            }
            val category = when {
                bill != null -> bill.category.takeUnless { it.isBlank() || it == BuiltinCategoryNames.current("Others") } ?: food
                person in splitFriends -> food
                else -> continue
            }
            bill?.let { claimed[it.id] = (claimed[it.id] ?: BigDecimal.ZERO) + income.amount }
            dao.markAsShareBack(income.id, category, now)
        }
    }

    private fun sameDirection(a: TransactionEntity, b: TransactionEntity): Boolean {
        val outA = a.transactionType == TransactionType.EXPENSE || a.transactionType == TransactionType.CREDIT
        val outB = b.transactionType == TransactionType.EXPENSE || b.transactionType == TransactionType.CREDIT
        return outA == outB && (outA || (a.transactionType == TransactionType.INCOME && b.transactionType == TransactionType.INCOME))
    }

    private fun isPlaceholder(name: String) = LearnCategoryUseCase.isPlaceholderMerchant(name)

    companion object {
        /** Bank name [com.pennywiseai.parser.core.bank.UpiAppNotificationParser] books under. */
        const val UPI_APP_BANK = "UPI app"
        private val MERGE_WINDOW: Duration = Duration.ofMinutes(20)
        private val SHARE_WINDOW: Duration = Duration.ofHours(36)
        private val LOOKBACK: Duration = Duration.ofDays(120)
        private val BILL_LOOKBACK: Duration = Duration.ofDays(40)
        /** How long after a bill split N ways friends' money still counts as their shares. */
        private val WAYS_WINDOW: Duration = Duration.ofDays(30)
        /** Shares of a shared bill are small; a larger credit is something else. */
        private val MAX_SHARE = BigDecimal("3000")

        /** "Sample  K P", "SAMPLE KP", "Mr. Sample Kp" → "samplekp". */
        fun personKey(name: String?): String =
            name.orEmpty().lowercase().replace(Regex("""^(mr|mrs|ms|dr)\.?\s+"""), "").replace(Regex("""[^a-z]"""), "")
    }
}
