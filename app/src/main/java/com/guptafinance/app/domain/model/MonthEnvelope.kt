package com.guptafinance.app.domain.model

import com.guptafinance.app.data.query.MonthTotalsRow

/**
 * One month's cashflow, answering the question this whole app exists for: *how much of
 * this month's money is still mine to spend?*
 *
 * A bank balance cannot answer that. It includes money already committed to rent, excludes
 * the ₹2,000 a friend still owes, and says nothing about whether ₹5,000 leaving the account
 * was spent or invested. So the app builds the answer from what the user declared came in
 * and what it recorded going out.
 *
 * ### Declared income versus recorded income
 *
 * The user stated the rule: *"it will not read my account balance, I will give how much I
 * got in month in salary then app will do"*. So [declaredIncomePaise] is authoritative.
 *
 * But the app also captures salary-credit SMS, and adding both would count one salary
 * twice — a ₹50,000 error in the only number on the home screen. The resolution is a single
 * rule with no extra state to keep in sync:
 *
 * - **Declared income set** (non-zero): it is the month's income. Captured INCOME rows are
 *   shown as a cross-check ([recordedIncomePaise]) and deliberately not added.
 * - **Declared income not set**: captured INCOME rows are used instead, so the envelope
 *   still works for someone who never fills the field in.
 *
 * [incomeMismatch] surfaces the case where recorded income exceeds what was declared, which
 * is the app's way of saying "your declared figure looks too low" without silently
 * overriding it.
 *
 * Borrowing, being repaid and divestment are always added on top, because they are not
 * income and no declared salary figure could have included them.
 */
data class MonthEnvelope(
    val declaredIncomePaise: Long,
    val carryOverPaise: Long,
    val totals: MonthTotalsRow,
) {

    /** Income the app captured and the user confirmed. Never silently added to the envelope. */
    val recordedIncomePaise: Long get() = totals.incomePaise

    val isDeclared: Boolean get() = declaredIncomePaise > 0

    /** Whichever income figure is actually in force. See the class comment. */
    val effectiveIncomePaise: Long
        get() = if (isDeclared) declaredIncomePaise else recordedIncomePaise

    /**
     * True when the app recorded more income than the user declared, by enough to matter.
     *
     * The tolerance stops a ₹12 cashback credit from nagging about a ₹50,000 salary. It is
     * absolute rather than proportional because the number that matters is "is this worth
     * my attention", and ₹100 is not, at any income.
     */
    val incomeMismatch: Boolean
        get() = isDeclared && recordedIncomePaise > declaredIncomePaise + MISMATCH_TOLERANCE_PAISE

    /** Money that entered the envelope: income in force, carry-over, and non-income inflows. */
    val totalInPaise: Long
        get() = effectiveIncomePaise + carryOverPaise +
            totals.borrowedPaise + totals.repaidToMePaise + totals.divestedPaise

    /**
     * Money that left it.
     *
     * Lending counts as an outflow even though it is recoverable — the cash genuinely is
     * not available this month. Its recoverability shows up in Dues, not here.
     */
    val totalOutPaise: Long
        get() = totals.spentPaise + totals.investedPaise +
            totals.lentPaise + totals.repaidByMePaise

    /** The headline figure. Negative means the month has been overspent. */
    val leftPaise: Long get() = totalInPaise - totalOutPaise

    /**
     * How much of the month's money is gone, 0f..1f, for the progress ring.
     *
     * Clamped at 1f so an overspent month shows a full ring rather than a bar drawn past
     * its own end, and returns 0f when nothing came in — a ratio against zero is not a
     * number, and the alternative is a ring that flickers to full the moment ₹1 is spent.
     */
    val usedFraction: Float
        get() = when {
            totalInPaise <= 0L -> 0f
            else -> (totalOutPaise.toFloat() / totalInPaise.toFloat()).coerceIn(0f, 1f)
        }

    val isOverspent: Boolean get() = leftPaise < 0L

    /**
     * What can be spent per remaining day to end the month at zero.
     *
     * Returns null once nothing is left, because "₹0 per day" is advice nobody can act on
     * and reads as a bug. The caller shows the overspend instead.
     */
    fun dailyAllowancePaise(daysElapsed: Int, daysInMonth: Int): Long? {
        val remainingDays = (daysInMonth - daysElapsed + 1).coerceAtLeast(1)
        return if (leftPaise > 0L) leftPaise / remainingDays else null
    }

    companion object {
        const val MISMATCH_TOLERANCE_PAISE = 10_000L // ₹100

        fun empty() = MonthEnvelope(
            declaredIncomePaise = 0,
            carryOverPaise = 0,
            totals = MonthTotalsRow.EMPTY,
        )
    }
}
