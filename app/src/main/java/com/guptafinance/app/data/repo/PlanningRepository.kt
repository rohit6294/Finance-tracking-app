package com.guptafinance.app.data.repo

import com.guptafinance.app.data.TransactionRunner
import com.guptafinance.app.data.dao.BudgetDao
import com.guptafinance.app.data.dao.MonthlyPeriodDao
import com.guptafinance.app.data.dao.RecurringDao
import com.guptafinance.app.data.dao.SplitDao
import com.guptafinance.app.data.dao.TxnDao
import com.guptafinance.app.data.entity.BudgetEntity
import com.guptafinance.app.data.entity.MonthlyPeriodEntity
import com.guptafinance.app.data.entity.RecurringExpectedEntity
import com.guptafinance.app.data.entity.SplitBillEntity
import com.guptafinance.app.data.entity.SplitShareEntity
import com.guptafinance.app.domain.model.Cadence
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.MonthEnvelope
import com.guptafinance.app.domain.model.SplitMode
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.domain.time.MonthKey
import kotlinx.coroutines.flow.Flow

/**
 * The forward-looking half of the app: what the month is supposed to look like.
 *
 * Everything here answers a question the ledger alone cannot — how much came in, what the
 * limit for eating out is, whether rent has gone out yet, and who still owes their share of
 * Saturday's dinner.
 */
class PlanningRepository(
    private val periods: MonthlyPeriodDao,
    private val budgets: BudgetDao,
    private val recurring: RecurringDao,
    private val splits: SplitDao,
    private val txns: TxnDao,
    private val ledger: LedgerRepository,
    private val transactions: TransactionRunner,
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    // ------------------------------------------------------------------- the month

    fun observePeriod(month: MonthKey): Flow<MonthlyPeriodEntity?> =
        periods.observe(month.year, month.month)

    suspend fun period(month: MonthKey): MonthlyPeriodEntity? = periods.find(month.year, month.month)

    /**
     * Ensures a row exists for [month], carrying forward last month's leftover.
     *
     * Called when the app opens rather than by a scheduled job. A background task that has
     * to fire on the 1st is a task that silently does not fire when the phone is off, and
     * the correct carry-over would then be missing from the one screen the user looks at
     * first. Deriving it on demand cannot be missed.
     *
     * The carry-over is computed from the previous month's *declared* envelope, so a month
     * the user never filled in contributes zero rather than a number invented from partial
     * captures.
     */
    suspend fun openMonth(month: MonthKey): MonthlyPeriodEntity = transactions.inTransaction {
        periods.find(month.year, month.month)?.let { return@inTransaction it }

        val previous = month.previous()
        val carryOver = carryOverFrom(previous)

        periods.insertIfNew(
            MonthlyPeriodEntity(
                year = month.year,
                month = month.month,
                // Deliberately not pre-filled from last month's salary. A guessed income
                // figure the user never typed would flow straight into the headline "left to
                // spend", and a wrong headline is worse than an empty one that asks to be
                // filled.
                declaredIncomePaise = 0,
                openingCarryOverPaise = carryOver,
            ),
        )
        periods.find(month.year, month.month)
            ?: error("monthly_period row for $month vanished after insert")
    }

    /**
     * Whatever was left over at the end of [month], or zero.
     *
     * Only a positive remainder is carried. Carrying a *negative* balance forward would mean
     * an overspent March permanently reduces April's budget, which is arithmetically tidy and
     * behaviourally wrong: the user's April salary really did arrive in full, and starting
     * the month already in the red just makes the number useless.
     */
    private suspend fun carryOverFrom(month: MonthKey): Long {
        val previous = periods.find(month.year, month.month) ?: return 0L
        if (previous.declaredIncomePaise <= 0L) return 0L

        val totals = txns.monthTotals(month.startInclusive, month.queryEnd) ?: return 0L
        val envelope = MonthEnvelope(
            declaredIncomePaise = previous.declaredIncomePaise,
            carryOverPaise = previous.openingCarryOverPaise,
            totals = totals,
        )
        return envelope.leftPaise.coerceAtLeast(0L)
    }

    suspend fun setDeclaredIncome(month: MonthKey, amountPaise: Long) {
        val existing = openMonth(month)
        periods.update(existing.copy(declaredIncomePaise = amountPaise.coerceAtLeast(0L)))
    }

    suspend fun setCarryOver(month: MonthKey, amountPaise: Long) {
        val existing = openMonth(month)
        periods.update(existing.copy(openingCarryOverPaise = amountPaise))
    }

    suspend fun setPeriodNote(month: MonthKey, note: String?) {
        val existing = openMonth(month)
        periods.update(existing.copy(notes = note?.trim()?.takeIf { it.isNotEmpty() }))
    }

    fun observeAllPeriods(): Flow<List<MonthlyPeriodEntity>> = periods.observeAll()

    suspend fun recentPeriods(limit: Int): List<MonthlyPeriodEntity> = periods.recent(limit)

    // --------------------------------------------------------------------- budgets

    fun observeBudgets(): Flow<List<BudgetEntity>> = budgets.observeActive()

    suspend fun activeBudgets(): List<BudgetEntity> = budgets.activeBudgets()

    suspend fun budgetFor(categoryId: Long): BudgetEntity? = budgets.findForCategory(categoryId)

    suspend fun setBudget(categoryId: Long, monthlyLimitPaise: Long) {
        if (monthlyLimitPaise <= 0L) {
            budgets.deleteForCategory(categoryId)
            return
        }
        val existing = budgets.findForCategory(categoryId)
        budgets.upsert(
            BudgetEntity(
                id = existing?.id ?: 0,
                categoryId = categoryId,
                monthlyLimitPaise = monthlyLimitPaise,
                isActive = true,
                // Cleared on purpose. A raised limit is a new limit, and the alert for
                // crossing it should be allowed to fire again this month.
                lastAlertedPeriod = null,
            ),
        )
    }

    suspend fun removeBudget(categoryId: Long) = budgets.deleteForCategory(categoryId)

    suspend fun markBudgetAlerted(budgetId: Long, month: MonthKey) =
        budgets.markAlerted(budgetId, month.periodCode)

    // ------------------------------------------------------------------- recurring

    fun observeRecurring(): Flow<List<RecurringExpectedEntity>> = recurring.observeActive()

    suspend fun activeRecurring(): List<RecurringExpectedEntity> = recurring.activeItems()

    suspend fun recurringItem(id: Long): RecurringExpectedEntity? = recurring.findById(id)

    suspend fun addRecurring(
        label: String,
        expectedAmountPaise: Long,
        dueDayOfMonth: Int,
        categoryId: Long? = null,
        personId: Long? = null,
        accountId: Long? = null,
        cadence: Cadence = Cadence.MONTHLY,
        tolerancePaise: Long = defaultTolerance(expectedAmountPaise),
        graceDays: Int = 3,
        wasAutoDetected: Boolean = false,
    ): Long = recurring.insert(
        RecurringExpectedEntity(
            label = label.trim(),
            expectedAmountPaise = expectedAmountPaise,
            tolerancePaise = tolerancePaise,
            categoryId = categoryId,
            personId = personId,
            accountId = accountId,
            cadence = cadence,
            dueDayOfMonth = dueDayOfMonth.coerceIn(1, 31),
            graceDays = graceDays.coerceAtLeast(0),
            wasAutoDetected = wasAutoDetected,
            createdAt = now(),
        ),
    )

    suspend fun updateRecurring(item: RecurringExpectedEntity) = recurring.update(item)

    suspend fun deleteRecurring(id: Long) = recurring.deleteById(id)

    /**
     * A default matching tolerance of 5%, floored at ₹10.
     *
     * An electricity bill is never the same twice, so zero tolerance would report every
     * month's bill as unpaid while the payment sat in the ledger. The floor matters for
     * small bills: 5% of ₹200 is ₹10 either way, which is the right window, whereas a pure
     * percentage would demand a match within ₹10 on a ₹200 bill and within ₹1,500 on a
     * ₹30,000 rent — too tight at the bottom and far too loose at the top, hence the cap.
     */
    private fun defaultTolerance(expectedPaise: Long): Long =
        (expectedPaise / 20).coerceIn(1_000L, 200_000L)

    /**
     * Looks for this month's instance of [item] in the ledger.
     *
     * @return the matching transaction id, or null when nothing in the window fits
     */
    suspend fun findRecurringPayment(item: RecurringExpectedEntity, month: MonthKey): Long? {
        val match = ledger.findRecurringMatch(
            categoryId = item.categoryId,
            minPaise = item.expectedAmountPaise - item.tolerancePaise,
            maxPaise = item.expectedAmountPaise + item.tolerancePaise,
            startInclusive = month.startInclusive,
            endInclusive = month.queryEnd,
        ) ?: return null
        recurring.markMatched(item.id, match.id, now())
        return match.id
    }

    /**
     * Whether [item] should be considered overdue in [month] as of [nowMillis].
     *
     * The grace period is applied to the due date, not to the end of the month, so rent due
     * on the 1st is flagged on the 4th rather than in September.
     */
    fun isOverdue(
        item: RecurringExpectedEntity,
        month: MonthKey,
        nowMillis: Long = now(),
    ): Boolean {
        val due = Days.dueDateMillis(item.dueDayOfMonth, month)
        return nowMillis > due + item.graceDays * Days.MILLIS_PER_DAY
    }

    /**
     * Expenses that repeated at the same amount often enough to look like a bill.
     *
     * Only *proposed* — nothing is created from this. An auto-created recurring item the
     * user never asked for would start reporting "missed" for a subscription they cancelled,
     * and they would have no idea where the reminder came from.
     */
    suspend fun proposeRecurring(sinceMonths: Int = 3, minOccurrences: Int = 3) =
        ledger.findRepeatingAmounts(
            since = now() - sinceMonths * 30L * Days.MILLIS_PER_DAY,
            minOccurrences = minOccurrences,
        )

    // ---------------------------------------------------------------------- splits

    fun observeOpenSplits(): Flow<List<SplitBillEntity>> = splits.observeOpenBills()

    suspend fun splitBill(id: Long): SplitBillEntity? = splits.findBill(id)

    suspend fun sharesFor(billId: Long): List<SplitShareEntity> = splits.sharesFor(billId)

    fun observeSharesFor(billId: Long): Flow<List<SplitShareEntity>> = splits.observeSharesFor(billId)

    suspend fun billForTxn(txnId: Long): SplitBillEntity? = splits.findBillForTxn(txnId)

    /**
     * Records a bill the user paid and split with other people.
     *
     * Three things are written, and they only make sense together:
     *
     *  1. **One EXPENSE row for the whole amount** — that is what actually left the account,
     *     and understating it would make the month's spending wrong.
     *  2. **A LENT row per participant** — so their share appears in Dues alongside ordinary
     *     lending, instead of in a parallel list the user has to remember to check.
     *  3. **The split records themselves**, tying the two together so settling a share can
     *     find the right receivable.
     *
     * The user's own share is not a separate row: it is the part of the expense that stays
     * an expense. Netting it out would be double-counting.
     *
     * @param shares person id to share in paise. Must sum with [ownSharePaise] to [totalPaise].
     */
    suspend fun recordSplit(
        totalPaise: Long,
        ownSharePaise: Long,
        shares: Map<Long, Long>,
        mode: SplitMode,
        categoryId: Long?,
        accountId: Long?,
        occurredAt: Long,
        note: String?,
    ): Long {
        val sum = ownSharePaise + shares.values.sum()
        require(sum == totalPaise) {
            "split shares sum to ${Money.format(sum)} but the bill is ${Money.format(totalPaise)}"
        }
        require(shares.isNotEmpty()) { "a split needs at least one other person" }

        return transactions.inTransaction {
            val timestamp = now()

            val expenseTxnId = ledger.addManual(
                amountPaise = totalPaise,
                type = TxnType.EXPENSE,
                occurredAt = occurredAt,
                categoryId = categoryId,
                accountId = accountId,
                note = note ?: "Split bill",
            )

            val billId = splits.insertBill(
                SplitBillEntity(
                    txnId = expenseTxnId,
                    totalPaise = totalPaise,
                    ownSharePaise = ownSharePaise,
                    mode = mode,
                    note = note?.trim()?.takeIf { it.isNotEmpty() },
                    createdAt = timestamp,
                ),
            )

            val shareRows = shares.map { (personId, sharePaise) ->
                val receivableId = ledger.addManual(
                    amountPaise = sharePaise,
                    type = TxnType.LENT,
                    occurredAt = occurredAt,
                    personId = personId,
                    accountId = accountId,
                    note = note?.let { "Share of $it" } ?: "Share of split bill",
                    splitBillId = billId,
                )
                SplitShareEntity(
                    splitBillId = billId,
                    personId = personId,
                    sharePaise = sharePaise,
                    receivableTxnId = receivableId,
                )
            }
            splits.insertShares(shareRows)
            billId
        }
    }

    /**
     * Marks one participant's share as settled.
     *
     * Writes a REPAYMENT_IN pointing at the LENT row it cancels, which is what makes the
     * dues arithmetic come out at zero for that person rather than leaving a stale
     * receivable next to a "paid" flag that only the split screen knows about.
     */
    suspend fun settleShare(shareId: Long, billId: Long, occurredAt: Long = now()) {
        transactions.inTransaction {
            val share = splits.sharesFor(billId).firstOrNull { it.id == shareId } ?: return@inTransaction
            if (share.isPaid) return@inTransaction

            ledger.addManual(
                amountPaise = share.sharePaise,
                type = TxnType.REPAYMENT_IN,
                occurredAt = occurredAt,
                personId = share.personId,
                note = "Settled split share",
                settlesTxnId = share.receivableTxnId,
                splitBillId = billId,
            )
            splits.updateShare(share.copy(isPaid = true, paidAt = now()))

            if (splits.unpaidShareCount(billId) == 0) {
                splits.findBill(billId)?.let { bill ->
                    splits.updateBill(bill.copy(settledAt = now()))
                }
            }
        }
    }

    /** Even division that sums back to the exact total. See [Money.splitEvenly]. */
    fun evenShares(totalPaise: Long, participantCount: Int): List<Long> =
        Money.splitEvenly(totalPaise, participantCount)
}
