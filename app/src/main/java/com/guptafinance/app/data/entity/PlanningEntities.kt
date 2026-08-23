package com.guptafinance.app.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.guptafinance.app.domain.model.Cadence
import com.guptafinance.app.domain.model.SplitMode
import kotlinx.serialization.Serializable

/**
 * One calendar month's cashflow envelope.
 *
 * This is the app's central idea. Rather than mirroring a bank balance, the user
 * states what came in and the app subtracts what it recorded, answering the
 * question a raw balance never can: *how much of this month's money is still mine
 * to spend?*
 *
 * Income is stored here rather than derived purely from INCOME transactions
 * because salary often arrives in ways the app cannot see (cash, a transfer it
 * missed), and the envelope has to be correct even then.
 */
@Serializable
@Entity(
    tableName = "monthly_period",
    indices = [Index(value = ["year", "month"], unique = true)],
)
data class MonthlyPeriodEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val year: Int,
    /** 1..12, matching java.time.Month.getValue(). */
    val month: Int,
    /** What the user says they received this month. */
    val declaredIncomePaise: Long = 0,
    /** Unspent remainder carried in from the previous month, so savings accrue. */
    val openingCarryOverPaise: Long = 0,
    val notes: String? = null,
    /** Set once the month is rolled over and its carry-over has been propagated. */
    val closedAt: Long? = null,
)

@Serializable
@Entity(
    tableName = "budget",
    indices = [Index(value = ["categoryId"], unique = true)],
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val categoryId: Long,
    val monthlyLimitPaise: Long,
    val isActive: Boolean = true,
    /** Last year*100+month we notified about, so the alert fires once per month. */
    val lastAlertedPeriod: Int? = null,
)

/**
 * A bill the user expects every month, so a *missing* payment is visible.
 *
 * Most trackers only tell you what you spent. The useful signal for rent or an SIP
 * is the opposite — that it hasn't gone out yet.
 */
@Serializable
@Entity(
    tableName = "recurring_expected",
    indices = [Index("categoryId"), Index("isActive")],
)
data class RecurringExpectedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val expectedAmountPaise: Long,
    /** Matching tolerance — an electricity bill is never exactly the same twice. */
    val tolerancePaise: Long = 0,
    val categoryId: Long? = null,
    val personId: Long? = null,
    val accountId: Long? = null,
    val cadence: Cadence = Cadence.MONTHLY,
    /** 1..31; clamped to the real month length when evaluated. */
    val dueDayOfMonth: Int = 1,
    /** Days after the due date before it is flagged as missed. */
    val graceDays: Int = 3,
    val isActive: Boolean = true,
    val lastMatchedTxnId: Long? = null,
    val lastMatchedAt: Long? = null,
    /** True when the app proposed this itself and the user accepted it. */
    val wasAutoDetected: Boolean = false,
    val createdAt: Long,
)

/**
 * One bill paid by the user and divided among several people.
 *
 * The full amount is a single EXPENSE row ([txnId]) because that is what actually
 * left the account. Each other participant's share becomes a receivable, so split
 * debts land in the same Dues screen as ordinary lending rather than a parallel
 * system the user has to remember to check.
 */
@Serializable
@Entity(
    tableName = "split_bill",
    indices = [Index("txnId")],
)
data class SplitBillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** The expense row for the whole amount the user actually paid. */
    val txnId: Long,
    val totalPaise: Long,
    /** The user's own share, which stays a plain expense. */
    val ownSharePaise: Long,
    val mode: SplitMode,
    val note: String? = null,
    val createdAt: Long,
    val settledAt: Long? = null,
)

@Serializable
@Entity(
    tableName = "split_share",
    indices = [Index("splitBillId"), Index("personId")],
)
data class SplitShareEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val splitBillId: Long,
    val personId: Long,
    val sharePaise: Long,
    /** The LENT row that represents this person owing their share. */
    val receivableTxnId: Long? = null,
    val isPaid: Boolean = false,
    val paidAt: Long? = null,
)
