package com.guptafinance.app.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.data.query.CategoryTotalRow
import com.guptafinance.app.data.query.DailySpendRow
import com.guptafinance.app.data.query.MonthTotalsRow
import com.guptafinance.app.data.query.PersonDueRow
import kotlinx.coroutines.flow.Flow

/**
 * Ledger access.
 *
 * Two predicates repeat in nearly every query and are load-bearing:
 *   status = 'CONFIRMED'    — unreviewed captures must never reach a total
 *   mergedIntoId IS NULL    — a row folded into a duplicate must not be counted twice
 *
 * Omitting either is the most likely way for this app to report a wrong number, so
 * they are spelled out in each query rather than hidden behind a view.
 */
@Dao
interface TxnDao {

    @Insert
    suspend fun insert(txn: TxnEntity): Long

    @Insert
    suspend fun insertAll(txns: List<TxnEntity>): List<Long>

    @Update
    suspend fun update(txn: TxnEntity)

    @Delete
    suspend fun delete(txn: TxnEntity)

    @Query("DELETE FROM txn WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM txn WHERE id = :id")
    suspend fun findById(id: Long): TxnEntity?

    @Query("SELECT * FROM txn WHERE id = :id")
    fun observeById(id: Long): Flow<TxnEntity?>

    // ---------------------------------------------------------------- listings

    @Query(
        """
        SELECT * FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL
        ORDER BY occurredAt DESC, id DESC
        LIMIT :limit
        """,
    )
    fun observeRecent(limit: Int): Flow<List<TxnEntity>>

    @Query(
        """
        SELECT * FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL
          AND occurredAt BETWEEN :startInclusive AND :endExclusive
        ORDER BY occurredAt DESC, id DESC
        """,
    )
    fun observeBetween(startInclusive: Long, endExclusive: Long): Flow<List<TxnEntity>>

    @Query(
        """
        SELECT * FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL AND personId = :personId
        ORDER BY occurredAt DESC, id DESC
        """,
    )
    fun observeForPerson(personId: Long): Flow<List<TxnEntity>>

    @Query(
        """
        SELECT * FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL AND categoryId = :categoryId
          AND occurredAt BETWEEN :startInclusive AND :endExclusive
        ORDER BY occurredAt DESC, id DESC
        """,
    )
    fun observeForCategory(
        categoryId: Long,
        startInclusive: Long,
        endExclusive: Long,
    ): Flow<List<TxnEntity>>

    // ------------------------------------------------------------- review inbox

    /** Pending captures, oldest first so the user works through them in order. */
    @Query(
        """
        SELECT * FROM txn
        WHERE status = 'PENDING' AND mergedIntoId IS NULL
        ORDER BY occurredAt ASC, id ASC
        """,
    )
    fun observePending(): Flow<List<TxnEntity>>

    @Query("SELECT COUNT(*) FROM txn WHERE status = 'PENDING' AND mergedIntoId IS NULL")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM txn WHERE status = 'PENDING' AND mergedIntoId IS NULL")
    suspend fun pendingCount(): Int

    /**
     * Rows folded into [primaryId] as duplicates. Shown under the surviving row so
     * the user can see both original sources and unmerge if the merge was wrong.
     */
    @Query("SELECT * FROM txn WHERE mergedIntoId = :primaryId ORDER BY occurredAt ASC")
    suspend fun findMergedInto(primaryId: Long): List<TxnEntity>

    @Query("SELECT * FROM txn WHERE mergedIntoId = :primaryId ORDER BY occurredAt ASC")
    fun observeMergedInto(primaryId: Long): Flow<List<TxnEntity>>

    /**
     * Candidates for duplicate detection: the same rupee amount within a time
     * window, excluding the row being checked.
     *
     * Amount is matched exactly rather than fuzzily — a bank SMS and a UPI app
     * notification for one payment always agree on the amount, and matching
     * loosely would merge two genuinely different payments.
     */
    @Query(
        """
        SELECT * FROM txn
        WHERE amountPaise = :amountPaise
          AND id != :excludeTxnId
          AND mergedIntoId IS NULL
          AND status != 'IGNORED'
          AND occurredAt BETWEEN :windowStart AND :windowEnd
        ORDER BY occurredAt ASC
        """,
    )
    suspend fun findDuplicateCandidates(
        amountPaise: Long,
        excludeTxnId: Long,
        windowStart: Long,
        windowEnd: Long,
    ): List<TxnEntity>

    /** Exact-reference match — the strongest possible duplicate signal. */
    @Query(
        """
        SELECT * FROM txn
        WHERE refNumber = :refNumber AND refNumber IS NOT NULL
          AND id != :excludeTxnId AND mergedIntoId IS NULL
        LIMIT 1
        """,
    )
    suspend fun findByRefNumber(refNumber: String, excludeTxnId: Long): TxnEntity?

    @Query("UPDATE txn SET mergedIntoId = :primaryId, status = 'MERGED', updatedAt = :now WHERE id = :duplicateId")
    suspend fun markMerged(duplicateId: Long, primaryId: Long, now: Long)

    @Query("UPDATE txn SET mergedIntoId = NULL, status = 'PENDING', updatedAt = :now WHERE id = :txnId")
    suspend fun unmerge(txnId: Long, now: Long)

    // ----------------------------------------------------------------- rollups

    /**
     * Every person's outstanding position in one pass.
     *
     * The CASE arithmetic is the whole dues engine: lending adds to a receivable,
     * being repaid subtracts from it, and the mirror applies to borrowing.
     */
    @Query(
        """
        SELECT
            personId AS personId,
            IFNULL(SUM(CASE
                WHEN type = 'LENT' THEN amountPaise
                WHEN type = 'REPAYMENT_IN' THEN -amountPaise
                ELSE 0 END), 0) AS receivablePaise,
            IFNULL(SUM(CASE
                WHEN type = 'BORROWED' THEN amountPaise
                WHEN type = 'REPAYMENT_OUT' THEN -amountPaise
                ELSE 0 END), 0) AS payablePaise,
            IFNULL(MAX(occurredAt), 0) AS lastActivityAt
        FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL AND personId IS NOT NULL
          AND type IN ('LENT', 'BORROWED', 'REPAYMENT_IN', 'REPAYMENT_OUT')
        GROUP BY personId
        """,
    )
    fun observeAllDues(): Flow<List<PersonDueRow>>

    @Query(
        """
        SELECT
            personId AS personId,
            IFNULL(SUM(CASE
                WHEN type = 'LENT' THEN amountPaise
                WHEN type = 'REPAYMENT_IN' THEN -amountPaise
                ELSE 0 END), 0) AS receivablePaise,
            IFNULL(SUM(CASE
                WHEN type = 'BORROWED' THEN amountPaise
                WHEN type = 'REPAYMENT_OUT' THEN -amountPaise
                ELSE 0 END), 0) AS payablePaise,
            IFNULL(MAX(occurredAt), 0) AS lastActivityAt
        FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL AND personId = :personId
          AND type IN ('LENT', 'BORROWED', 'REPAYMENT_IN', 'REPAYMENT_OUT')
        """,
    )
    suspend fun duesForPerson(personId: Long): PersonDueRow?

    /** True when this person has an open receivable — gates the "is this a repayment?" prompt. */
    @Query(
        """
        SELECT IFNULL(SUM(CASE
            WHEN type = 'LENT' THEN amountPaise
            WHEN type = 'REPAYMENT_IN' THEN -amountPaise
            ELSE 0 END), 0)
        FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL AND personId = :personId
        """,
    )
    suspend fun openReceivableFor(personId: Long): Long

    @Query(
        """
        SELECT IFNULL(SUM(CASE
            WHEN type = 'BORROWED' THEN amountPaise
            WHEN type = 'REPAYMENT_OUT' THEN -amountPaise
            ELSE 0 END), 0)
        FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL AND personId = :personId
        """,
    )
    suspend fun openPayableFor(personId: Long): Long

    /** The whole month in one row, split by meaning rather than direction. */
    @Query(
        """
        SELECT
            IFNULL(SUM(CASE WHEN type = 'EXPENSE'       THEN amountPaise ELSE 0 END), 0) AS spentPaise,
            IFNULL(SUM(CASE WHEN type = 'INVESTMENT'    THEN amountPaise ELSE 0 END), 0) AS investedPaise,
            IFNULL(SUM(CASE WHEN type = 'INCOME'        THEN amountPaise ELSE 0 END), 0) AS incomePaise,
            IFNULL(SUM(CASE WHEN type = 'LENT'          THEN amountPaise ELSE 0 END), 0) AS lentPaise,
            IFNULL(SUM(CASE WHEN type = 'BORROWED'      THEN amountPaise ELSE 0 END), 0) AS borrowedPaise,
            IFNULL(SUM(CASE WHEN type = 'REPAYMENT_IN'  THEN amountPaise ELSE 0 END), 0) AS repaidToMePaise,
            IFNULL(SUM(CASE WHEN type = 'REPAYMENT_OUT' THEN amountPaise ELSE 0 END), 0) AS repaidByMePaise,
            IFNULL(SUM(CASE WHEN type = 'DIVESTMENT'    THEN amountPaise ELSE 0 END), 0) AS divestedPaise
        FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL
          AND occurredAt BETWEEN :startInclusive AND :endExclusive
        """,
    )
    fun observeMonthTotals(startInclusive: Long, endExclusive: Long): Flow<MonthTotalsRow?>

    /**
     * The same rollup as a one-shot read.
     *
     * Needed by the month-rollover path, which computes last month's leftover once while
     * opening this month. Collecting a Flow for a single value there would mean subscribing
     * to a query whose result is used once and then discarded — and doing it inside a
     * database transaction, where a suspended collector waiting on the same connection is
     * how a deadlock is written.
     */
    @Query(
        """
        SELECT
            IFNULL(SUM(CASE WHEN type = 'EXPENSE'       THEN amountPaise ELSE 0 END), 0) AS spentPaise,
            IFNULL(SUM(CASE WHEN type = 'INVESTMENT'    THEN amountPaise ELSE 0 END), 0) AS investedPaise,
            IFNULL(SUM(CASE WHEN type = 'INCOME'        THEN amountPaise ELSE 0 END), 0) AS incomePaise,
            IFNULL(SUM(CASE WHEN type = 'LENT'          THEN amountPaise ELSE 0 END), 0) AS lentPaise,
            IFNULL(SUM(CASE WHEN type = 'BORROWED'      THEN amountPaise ELSE 0 END), 0) AS borrowedPaise,
            IFNULL(SUM(CASE WHEN type = 'REPAYMENT_IN'  THEN amountPaise ELSE 0 END), 0) AS repaidToMePaise,
            IFNULL(SUM(CASE WHEN type = 'REPAYMENT_OUT' THEN amountPaise ELSE 0 END), 0) AS repaidByMePaise,
            IFNULL(SUM(CASE WHEN type = 'DIVESTMENT'    THEN amountPaise ELSE 0 END), 0) AS divestedPaise
        FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL
          AND occurredAt BETWEEN :startInclusive AND :endExclusive
        """,
    )
    suspend fun monthTotals(startInclusive: Long, endExclusive: Long): MonthTotalsRow?

    @Query(
        """
        SELECT categoryId AS categoryId,
               IFNULL(SUM(amountPaise), 0) AS totalPaise,
               COUNT(*) AS txnCount
        FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL
          AND categoryId IS NOT NULL AND type = :type
          AND occurredAt BETWEEN :startInclusive AND :endExclusive
        GROUP BY categoryId
        ORDER BY totalPaise DESC
        """,
    )
    fun observeCategoryTotals(
        type: String,
        startInclusive: Long,
        endExclusive: Long,
    ): Flow<List<CategoryTotalRow>>

    /** Spend for one category in one month — drives budget progress bars. */
    @Query(
        """
        SELECT IFNULL(SUM(amountPaise), 0) FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL
          AND categoryId = :categoryId AND type = 'EXPENSE'
          AND occurredAt BETWEEN :startInclusive AND :endExclusive
        """,
    )
    suspend fun spentInCategory(
        categoryId: Long,
        startInclusive: Long,
        endExclusive: Long,
    ): Long

    @Query(
        """
        SELECT (occurredAt / 86400000) AS dayEpoch,
               IFNULL(SUM(amountPaise), 0) AS totalPaise
        FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL AND type = 'EXPENSE'
          AND occurredAt BETWEEN :startInclusive AND :endExclusive
        GROUP BY dayEpoch
        ORDER BY dayEpoch ASC
        """,
    )
    fun observeDailySpend(startInclusive: Long, endExclusive: Long): Flow<List<DailySpendRow>>

    // -------------------------------------------------------- recurring matching

    /**
     * Finds a confirmed transaction that could be this month's instance of a
     * recurring bill. Used to mark rent/SIP as paid, and to surface it as missed
     * when nothing matches.
     */
    @Query(
        """
        SELECT * FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL
          AND (:categoryId IS NULL OR categoryId = :categoryId)
          AND amountPaise BETWEEN :minPaise AND :maxPaise
          AND occurredAt BETWEEN :startInclusive AND :endExclusive
        ORDER BY occurredAt DESC
        LIMIT 1
        """,
    )
    suspend fun findRecurringMatch(
        categoryId: Long?,
        minPaise: Long,
        maxPaise: Long,
        startInclusive: Long,
        endExclusive: Long,
    ): TxnEntity?

    /** Backing query for recurring auto-detection: repeated similar amounts per category. */
    @Query(
        """
        SELECT categoryId AS categoryId,
               IFNULL(SUM(amountPaise), 0) AS totalPaise,
               COUNT(*) AS txnCount
        FROM txn
        WHERE status = 'CONFIRMED' AND mergedIntoId IS NULL AND type = 'EXPENSE'
          AND categoryId IS NOT NULL AND occurredAt >= :since
        GROUP BY categoryId, amountPaise
        HAVING txnCount >= :minOccurrences
        """,
    )
    suspend fun findRepeatingAmounts(since: Long, minOccurrences: Int): List<CategoryTotalRow>

    // --------------------------------------------------------------- maintenance

    /** Used by restore and by "clear all data" in Settings. */
    @Query("DELETE FROM txn")
    suspend fun deleteAll()

    @Query("SELECT * FROM txn ORDER BY id ASC")
    suspend fun allForExport(): List<TxnEntity>

    /**
     * Reassigns transactions off a category the user is deleting, rather than
     * orphaning them. Called inside the same transaction as the category delete.
     */
    @Query("UPDATE txn SET categoryId = :replacementId, updatedAt = :now WHERE categoryId = :categoryId")
    suspend fun reassignCategory(categoryId: Long, replacementId: Long?, now: Long)

    @Transaction
    suspend fun confirmWithLearning(txn: TxnEntity) {
        update(txn)
    }
}
