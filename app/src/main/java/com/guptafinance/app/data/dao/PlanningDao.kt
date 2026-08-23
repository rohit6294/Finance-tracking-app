package com.guptafinance.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.guptafinance.app.data.entity.BudgetEntity
import com.guptafinance.app.data.entity.MonthlyPeriodEntity
import com.guptafinance.app.data.entity.RecurringExpectedEntity
import com.guptafinance.app.data.entity.SplitBillEntity
import com.guptafinance.app.data.entity.SplitShareEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MonthlyPeriodDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfNew(period: MonthlyPeriodEntity): Long

    @Update
    suspend fun update(period: MonthlyPeriodEntity)

    @Query("SELECT * FROM monthly_period WHERE year = :year AND month = :month LIMIT 1")
    suspend fun find(year: Int, month: Int): MonthlyPeriodEntity?

    @Query("SELECT * FROM monthly_period WHERE year = :year AND month = :month LIMIT 1")
    fun observe(year: Int, month: Int): Flow<MonthlyPeriodEntity?>

    /** Previous months, newest first — used to pre-fill this month's income. */
    @Query("SELECT * FROM monthly_period ORDER BY year DESC, month DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<MonthlyPeriodEntity>

    @Query("SELECT * FROM monthly_period ORDER BY year DESC, month DESC")
    fun observeAll(): Flow<List<MonthlyPeriodEntity>>

    @Query("SELECT * FROM monthly_period ORDER BY id ASC")
    suspend fun allForExport(): List<MonthlyPeriodEntity>

    @Query("DELETE FROM monthly_period")
    suspend fun deleteAll()
}

@Dao
interface BudgetDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: BudgetEntity): Long

    @Update
    suspend fun update(budget: BudgetEntity)

    @Query("SELECT * FROM budget WHERE isActive = 1")
    fun observeActive(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budget WHERE isActive = 1")
    suspend fun activeBudgets(): List<BudgetEntity>

    @Query("SELECT * FROM budget WHERE categoryId = :categoryId LIMIT 1")
    suspend fun findForCategory(categoryId: Long): BudgetEntity?

    @Query("SELECT * FROM budget ORDER BY id ASC")
    suspend fun allForExport(): List<BudgetEntity>

    /** Marks the once-per-month alert as sent, so crossing a limit does not spam. */
    @Query("UPDATE budget SET lastAlertedPeriod = :period WHERE id = :id")
    suspend fun markAlerted(id: Long, period: Int)

    @Query("DELETE FROM budget WHERE categoryId = :categoryId")
    suspend fun deleteForCategory(categoryId: Long)

    @Query("DELETE FROM budget")
    suspend fun deleteAll()
}

@Dao
interface RecurringDao {

    @Insert
    suspend fun insert(item: RecurringExpectedEntity): Long

    @Update
    suspend fun update(item: RecurringExpectedEntity)

    @Query("SELECT * FROM recurring_expected WHERE isActive = 1 ORDER BY dueDayOfMonth ASC")
    fun observeActive(): Flow<List<RecurringExpectedEntity>>

    @Query("SELECT * FROM recurring_expected WHERE isActive = 1")
    suspend fun activeItems(): List<RecurringExpectedEntity>

    @Query("SELECT * FROM recurring_expected WHERE id = :id")
    suspend fun findById(id: Long): RecurringExpectedEntity?

    @Query("SELECT * FROM recurring_expected ORDER BY id ASC")
    suspend fun allForExport(): List<RecurringExpectedEntity>

    @Query("UPDATE recurring_expected SET lastMatchedTxnId = :txnId, lastMatchedAt = :at WHERE id = :id")
    suspend fun markMatched(id: Long, txnId: Long, at: Long)

    @Query("DELETE FROM recurring_expected WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM recurring_expected")
    suspend fun deleteAll()
}

@Dao
interface SplitDao {

    @Insert
    suspend fun insertBill(bill: SplitBillEntity): Long

    @Insert
    suspend fun insertShares(shares: List<SplitShareEntity>)

    @Update
    suspend fun updateBill(bill: SplitBillEntity)

    @Update
    suspend fun updateShare(share: SplitShareEntity)

    @Query("SELECT * FROM split_bill WHERE id = :id")
    suspend fun findBill(id: Long): SplitBillEntity?

    @Query("SELECT * FROM split_bill WHERE txnId = :txnId LIMIT 1")
    suspend fun findBillForTxn(txnId: Long): SplitBillEntity?

    @Query("SELECT * FROM split_bill WHERE settledAt IS NULL ORDER BY createdAt DESC")
    fun observeOpenBills(): Flow<List<SplitBillEntity>>

    @Query("SELECT * FROM split_share WHERE splitBillId = :billId")
    suspend fun sharesFor(billId: Long): List<SplitShareEntity>

    @Query("SELECT * FROM split_share WHERE splitBillId = :billId")
    fun observeSharesFor(billId: Long): Flow<List<SplitShareEntity>>

    @Query("SELECT * FROM split_share WHERE personId = :personId AND isPaid = 0")
    suspend fun openSharesForPerson(personId: Long): List<SplitShareEntity>

    @Query("SELECT * FROM split_bill ORDER BY id ASC")
    suspend fun allBillsForExport(): List<SplitBillEntity>

    @Query("SELECT * FROM split_share ORDER BY id ASC")
    suspend fun allSharesForExport(): List<SplitShareEntity>

    @Query("SELECT COUNT(*) FROM split_share WHERE splitBillId = :billId AND isPaid = 0")
    suspend fun unpaidShareCount(billId: Long): Int

    @Query("DELETE FROM split_bill")
    suspend fun deleteAllBills()

    @Query("DELETE FROM split_share")
    suspend fun deleteAllShares()
}
