package com.guptafinance.app.data.repo

import com.guptafinance.app.data.TransactionRunner
import com.guptafinance.app.data.dao.DedupSuppressionDao
import com.guptafinance.app.data.dao.TxnDao
import com.guptafinance.app.data.entity.DedupSuppressionEntity
import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.data.query.CategoryTotalRow
import com.guptafinance.app.data.query.DailySpendRow
import com.guptafinance.app.data.query.MonthTotalsRow
import com.guptafinance.app.data.query.PersonDueRow
import com.guptafinance.app.domain.capture.DuplicateFinder
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.TxnStatus
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.domain.time.MonthKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Reads and writes of the ledger.
 *
 * The repository exists mainly to keep the `startInclusive`/`queryEnd` conversion in one
 * place: every DAO rollup takes a millisecond range, every screen thinks in months, and
 * doing that translation per ViewModel is how a month total quietly starts excluding the
 * 31st. Screens ask for a [MonthKey] here and never see a timestamp.
 *
 * It deliberately does *not* handle rule learning — that is [com.guptafinance.app.domain
 * .review.ReviewCoordinator], because learning has to happen in the same transaction as
 * the confirmation and involves tables that have nothing to do with the ledger.
 */
class LedgerRepository(
    private val txns: TxnDao,
    private val suppressions: DedupSuppressionDao,
    private val transactions: TransactionRunner,
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    // ------------------------------------------------------------------- reading

    fun observeRecent(limit: Int = 30): Flow<List<TxnEntity>> = txns.observeRecent(limit)

    fun observeMonth(month: MonthKey): Flow<List<TxnEntity>> =
        txns.observeBetween(month.startInclusive, month.queryEnd)

    fun observeMonthTotals(month: MonthKey): Flow<MonthTotalsRow> =
        txns.observeMonthTotals(month.startInclusive, month.queryEnd)
            // The query returns a single aggregate row, but SQLite gives back NULL columns
            // for an empty table and Room maps that to a null row. A month with nothing in
            // it should read as zeros, not as absent data every caller has to handle.
            .map { it ?: MonthTotalsRow.EMPTY }

    fun observeCategoryTotals(type: TxnType, month: MonthKey): Flow<List<CategoryTotalRow>> =
        txns.observeCategoryTotals(type.name, month.startInclusive, month.queryEnd)

    fun observeDailySpend(month: MonthKey): Flow<List<DailySpendRow>> =
        txns.observeDailySpend(month.startInclusive, month.queryEnd)

    fun observeForPerson(personId: Long): Flow<List<TxnEntity>> = txns.observeForPerson(personId)

    fun observeForCategory(categoryId: Long, month: MonthKey): Flow<List<TxnEntity>> =
        txns.observeForCategory(categoryId, month.startInclusive, month.queryEnd)

    fun observeAllDues(): Flow<List<PersonDueRow>> = txns.observeAllDues()

    fun observePending(): Flow<List<TxnEntity>> = txns.observePending()

    fun observePendingCount(): Flow<Int> = txns.observePendingCount()

    suspend fun pendingCount(): Int = txns.pendingCount()

    fun observeById(id: Long): Flow<TxnEntity?> = txns.observeById(id)

    suspend fun findById(id: Long): TxnEntity? = txns.findById(id)

    suspend fun duesForPerson(personId: Long): PersonDueRow? = txns.duesForPerson(personId)

    suspend fun spentInCategory(categoryId: Long, month: MonthKey): Long =
        txns.spentInCategory(categoryId, month.startInclusive, month.queryEnd)

    fun observeMergedInto(primaryId: Long): Flow<List<TxnEntity>> = txns.observeMergedInto(primaryId)

    suspend fun mergedInto(primaryId: Long): List<TxnEntity> = txns.findMergedInto(primaryId)

    // ------------------------------------------------------------------- writing

    /**
     * Records a transaction the user typed in.
     *
     * Manual rows are [TxnStatus.CONFIRMED] immediately. There is nothing to review — the
     * user is the source, and putting their own entry in a queue to be re-approved would
     * be absurd.
     */
    suspend fun addManual(
        amountPaise: Long,
        type: TxnType,
        occurredAt: Long,
        categoryId: Long? = null,
        personId: Long? = null,
        accountId: Long? = null,
        note: String? = null,
        settlesTxnId: Long? = null,
        splitBillId: Long? = null,
    ): Long {
        val timestamp = now()
        return txns.insert(
            TxnEntity(
                amountPaise = amountPaise,
                type = type,
                accountId = accountId,
                categoryId = categoryId,
                personId = personId,
                occurredAt = occurredAt,
                note = note?.takeIf { it.isNotBlank() },
                status = TxnStatus.CONFIRMED,
                sourceKind = SourceKind.MANUAL,
                settlesTxnId = settlesTxnId,
                splitBillId = splitBillId,
                createdAt = timestamp,
                updatedAt = timestamp,
            ),
        )
    }

    /** Edits an existing row, whatever its status. Used by the edit sheet. */
    suspend fun save(txn: TxnEntity) {
        txns.update(txn.copy(updatedAt = now()))
    }

    /**
     * Marks a pending capture as "not a transaction".
     *
     * The row is kept rather than deleted. It is the evidence that this message shape was
     * rejected, and Settings lists these so a systematically mis-captured pattern is
     * visible instead of just quietly ignored one row at a time.
     */
    suspend fun ignore(txnId: Long) {
        val row = txns.findById(txnId) ?: return
        txns.update(row.copy(status = TxnStatus.IGNORED, updatedAt = now()))
    }

    suspend fun delete(txnId: Long) {
        transactions.inTransaction {
            // Anything folded into this row has to come back out first, or unmerging it
            // later would point at a row that no longer exists — and the amount would be
            // silently absent from every total in the meantime.
            txns.findMergedInto(txnId).forEach { merged ->
                txns.unmerge(merged.id, now())
            }
            txns.deleteById(txnId)
        }
    }

    // ------------------------------------------------------------------- merging

    /**
     * Duplicate candidates for one row, with the suppressed pairs removed.
     *
     * Called by the review screen for each pending row. The auto-mergeable tiers were
     * already folded in at capture time, so what surfaces here is exactly the set the app
     * was not certain enough about to act on alone.
     */
    suspend fun duplicateSuggestion(txn: TxnEntity): DuplicateFinder.Match? {
        val refMatch = txn.refNumber?.let { txns.findByRefNumber(it, txn.id) }
        val candidates = txns.findDuplicateCandidates(
            amountPaise = txn.amountPaise,
            excludeTxnId = txn.id,
            windowStart = txn.occurredAt - DuplicateFinder.NEARBY_WINDOW_MS,
            windowEnd = txn.occurredAt + DuplicateFinder.NEARBY_WINDOW_MS,
        )
        val allowed = candidates.filterNot { candidate ->
            suppressions.isSuppressed(DedupSuppressionEntity.keyFor(txn.id, candidate.id))
        }
        val allowedRef = refMatch?.takeUnless {
            suppressions.isSuppressed(DedupSuppressionEntity.keyFor(txn.id, it.id))
        }
        return DuplicateFinder.bestMatch(txn, allowedRef, allowed)
    }

    /**
     * Folds [duplicateId] into [primaryId] at the user's request.
     *
     * Unlike the automatic path this copies nothing across, because the user is looking at
     * both rows and can edit the survivor directly. Guessing which fields to merge would
     * only produce a row that matches neither of the two they saw.
     */
    suspend fun merge(duplicateId: Long, primaryId: Long) {
        if (duplicateId == primaryId) return
        txns.markMerged(duplicateId = duplicateId, primaryId = primaryId, now = now())
    }

    suspend fun unmerge(txnId: Long) {
        txns.unmerge(txnId, now())
    }

    /**
     * Records that these two rows are genuinely different payments.
     *
     * Without this the review screen would offer the same merge every time it recomputed
     * candidates, and two identical ₹100 transfers a minute apart — which happens whenever
     * a bill is split — would be re-questioned forever.
     */
    suspend fun keepBoth(txnIdA: Long, txnIdB: Long) {
        suppressions.insert(
            DedupSuppressionEntity(
                pairKey = DedupSuppressionEntity.keyFor(txnIdA, txnIdB),
                createdAt = now(),
            ),
        )
    }

    // --------------------------------------------------------------- maintenance

    suspend fun allForExport(): List<TxnEntity> = txns.allForExport()

    suspend fun reassignCategory(categoryId: Long, replacementId: Long?) {
        txns.reassignCategory(categoryId, replacementId, now())
    }

    suspend fun findRecurringMatch(
        categoryId: Long?,
        minPaise: Long,
        maxPaise: Long,
        startInclusive: Long,
        endInclusive: Long,
    ): TxnEntity? = txns.findRecurringMatch(categoryId, minPaise, maxPaise, startInclusive, endInclusive)

    suspend fun findRepeatingAmounts(since: Long, minOccurrences: Int): List<CategoryTotalRow> =
        txns.findRepeatingAmounts(since, minOccurrences)
}
