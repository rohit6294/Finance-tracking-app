package com.guptafinance.app.data.query

/**
 * Read-only projections returned by aggregate queries.
 *
 * Column names below must match the `AS` aliases in the DAO SQL exactly, or Room
 * fails at compile time — which is the desired behaviour: a renamed alias should
 * break the build, not silently return zeros.
 */

/**
 * A person's outstanding position, netted.
 *
 * Positive [receivablePaise] means they owe you; positive [payablePaise] means you
 * owe them. Both can be non-zero at once (you lent them ₹500 in March and borrowed
 * ₹200 in July), which is why they are kept separate rather than pre-netted.
 */
data class PersonDueRow(
    val personId: Long,
    val receivablePaise: Long,
    val payablePaise: Long,
    val lastActivityAt: Long,
) {
    /** Positive = they owe you overall; negative = you owe them. */
    val netPaise: Long get() = receivablePaise - payablePaise
    val isSettled: Boolean get() = receivablePaise == 0L && payablePaise == 0L
}

data class CategoryTotalRow(
    val categoryId: Long,
    val totalPaise: Long,
    val txnCount: Int,
)

/**
 * Everything Home needs for one month, in a single query.
 *
 * The types are kept separate rather than summed into one "outflow" number because
 * the whole point of this app is that spending ₹1,000 on food, investing ₹1,000,
 * and lending ₹1,000 to a friend are three different events.
 */
data class MonthTotalsRow(
    val spentPaise: Long,
    val investedPaise: Long,
    val incomePaise: Long,
    val lentPaise: Long,
    val borrowedPaise: Long,
    val repaidToMePaise: Long,
    val repaidByMePaise: Long,
    val divestedPaise: Long,
) {
    /** Money that actually left the envelope this month. */
    val totalOutflowPaise: Long
        get() = spentPaise + investedPaise + lentPaise + repaidByMePaise

    /** Money that came into the envelope beyond declared income. */
    val totalInflowPaise: Long
        get() = incomePaise + borrowedPaise + repaidToMePaise + divestedPaise

    companion object {
        val EMPTY = MonthTotalsRow(0, 0, 0, 0, 0, 0, 0, 0)
    }
}

data class DailySpendRow(
    /** Days since epoch, so it can be plotted without parsing dates in SQL. */
    val dayEpoch: Long,
    val totalPaise: Long,
)
