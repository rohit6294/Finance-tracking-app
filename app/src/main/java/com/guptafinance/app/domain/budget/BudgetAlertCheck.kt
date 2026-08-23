package com.guptafinance.app.domain.budget

/**
 * Decides whether a budget deserves an alert, with no Android and no database in sight.
 *
 * Kept as a pure function because the interesting part is a rule about numbers, and a rule about
 * numbers should be testable without a phone. The worker that calls this does the I/O; this file
 * only answers the question.
 */
object BudgetAlertCheck {

    /**
     * Fraction of the limit at which the app speaks up.
     *
     * Not 1.0. An alert that arrives the moment a budget is already blown is a report, not a
     * warning — by then the money is gone. Ninety percent leaves a usable margin while being high
     * enough that a normal month does not trip it.
     */
    const val WARN_AT = 0.9

    /**
     * One alert per budget per month.
     *
     * The alternative — warning at 90% and again at 100% — needs two pieces of state per budget,
     * and the schema stores one: [com.guptafinance.app.data.entity.BudgetEntity.lastAlertedPeriod].
     * Given one alert, the earlier one is the useful one, so crossing 100% later in the same month
     * stays silent. The budgets screen still shows the overspend in red; only the buzz is
     * suppressed.
     */
    fun shouldAlert(
        spentPaise: Long,
        limitPaise: Long,
        lastAlertedPeriod: Int?,
        currentPeriod: Int,
    ): Boolean {
        // A zero or negative limit is not a budget, it is an unset one.
        if (limitPaise <= 0L) return false
        if (lastAlertedPeriod == currentPeriod) return false
        if (spentPaise <= 0L) return false
        return spentPaise * 100 >= limitPaise * 90
    }

    /**
     * How far through the limit the spending is, for display.
     *
     * Capped at 1.0 so a progress bar cannot draw past its own end; callers that need to know the
     * overspend read the paise, not this.
     */
    fun usedFraction(spentPaise: Long, limitPaise: Long): Float =
        if (limitPaise <= 0L) 0f else (spentPaise.toFloat() / limitPaise).coerceIn(0f, 1f)
}
