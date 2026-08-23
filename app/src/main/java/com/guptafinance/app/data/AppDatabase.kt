package com.guptafinance.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.guptafinance.app.data.dao.AccountDao
import com.guptafinance.app.data.dao.BudgetDao
import com.guptafinance.app.data.dao.CapturedMessageDao
import com.guptafinance.app.data.dao.CategoryDao
import com.guptafinance.app.data.dao.DedupSuppressionDao
import com.guptafinance.app.data.dao.MonthlyPeriodDao
import com.guptafinance.app.data.dao.PersonAliasDao
import com.guptafinance.app.data.dao.PersonDao
import com.guptafinance.app.data.dao.RecurringDao
import com.guptafinance.app.data.dao.RuleDao
import com.guptafinance.app.data.dao.SplitDao
import com.guptafinance.app.data.dao.TxnDao
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.BudgetEntity
import com.guptafinance.app.data.entity.CapturedMessageEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.DedupSuppressionEntity
import com.guptafinance.app.data.entity.MonthlyPeriodEntity
import com.guptafinance.app.data.entity.PersonAliasEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.entity.RecurringExpectedEntity
import com.guptafinance.app.data.entity.RuleEntity
import com.guptafinance.app.data.entity.SplitBillEntity
import com.guptafinance.app.data.entity.SplitShareEntity
import com.guptafinance.app.data.entity.TxnEntity

@Database(
    entities = [
        PersonEntity::class,
        PersonAliasEntity::class,
        CategoryEntity::class,
        AccountEntity::class,
        TxnEntity::class,
        CapturedMessageEntity::class,
        RuleEntity::class,
        DedupSuppressionEntity::class,
        MonthlyPeriodEntity::class,
        BudgetEntity::class,
        RecurringExpectedEntity::class,
        SplitBillEntity::class,
        SplitShareEntity::class,
    ],
    version = 1, // keep in sync with SCHEMA_VERSION below
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun txnDao(): TxnDao
    abstract fun personDao(): PersonDao
    abstract fun personAliasDao(): PersonAliasDao
    abstract fun categoryDao(): CategoryDao
    abstract fun accountDao(): AccountDao
    abstract fun capturedMessageDao(): CapturedMessageDao
    abstract fun ruleDao(): RuleDao
    abstract fun dedupSuppressionDao(): DedupSuppressionDao
    abstract fun monthlyPeriodDao(): MonthlyPeriodDao
    abstract fun budgetDao(): BudgetDao
    abstract fun recurringDao(): RecurringDao
    abstract fun splitDao(): SplitDao

    companion object {
        private const val DB_NAME = "gupta_finance.db"

        /**
         * Mirrors the `version` in the annotation above, which has to be a literal.
         *
         * Kept only so a backup file can record which schema wrote it. Bump both together —
         * the annotation carries a comment saying so.
         */
        const val SCHEMA_VERSION = 1

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, DB_NAME)
                // Deliberately NOT fallbackToDestructiveMigration(). This database is
                // the only copy of years of financial history; a schema change must
                // fail loudly during development rather than wipe the user's ledger
                // on an app update. Real migrations get written when version 2 lands.
                .build()
    }
}
