package com.guptafinance.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.guptafinance.app.AppContainer
import com.guptafinance.app.appContainer
import com.guptafinance.app.data.repo.AppSettings
import com.guptafinance.app.domain.budget.BudgetAlertCheck
import com.guptafinance.app.domain.time.MonthKey
import com.guptafinance.app.notify.Notifications
import com.guptafinance.app.widget.GuptaWidget
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * The one scheduled job in the app.
 *
 * It runs once a day at the time the user picked and does four small things: nudges them to
 * review, warns about budgets, tidies up messages it decided were not about money, and refreshes
 * the widget. Bundling them is not laziness — each one alone would be a wake-up, and a finance
 * app has no business waking a phone four times to do a second of work.
 */
class DailyReviewWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): ListenableWorker.Result {
        val container = applicationContext.appContainer
        val settings = container.settings.current()

        // Wrapped so a failure in one step cannot stop the re-enqueue at the end. A worker that
        // dies before rescheduling itself takes the reminder down permanently, and the user would
        // have no way to tell — the setting would still read "on".
        runCatching { if (settings.budgetAlertsEnabled) checkBudgets(container) }
        runCatching { if (settings.reviewReminderEnabled) nudge(container, settings) }
        runCatching { container.capture.pruneRejected(olderThanDays = PRUNE_AFTER_DAYS) }
        runCatching { GuptaWidget.refresh(applicationContext) }

        // Tomorrow's run is enqueued by today's. WorkManager survives reboots and app updates on
        // its own, so this chain is what keeps the reminder alive without a BOOT_COMPLETED
        // receiver or an exact alarm.
        ReviewReminder.schedule(
            context = applicationContext,
            enabled = settings.reviewReminderEnabled || settings.budgetAlertsEnabled,
            hour = settings.reminderHour,
            minute = settings.reminderMinute,
        )

        // Always success. A retry would fire a reminder at the wrong time of day, which is worse
        // than not firing at all — and there is nothing here worth retrying.
        return ListenableWorker.Result.success()
    }

    private suspend fun nudge(
        container: AppContainer,
        settings: AppSettings,
    ) {
        // Nothing to nudge about if they already sat down and reviewed today.
        if (settings.reviewedToday(System.currentTimeMillis())) return

        val pending = container.ledger.pendingCount()
        val unrecognized = container.capture.observeUnrecognizedCount().first()
        Notifications.postReviewReminder(applicationContext, pending, unrecognized)
    }

    private suspend fun checkBudgets(container: AppContainer) {
        val month = MonthKey.current()
        for (budget in container.planning.activeBudgets()) {
            val spent = container.ledger.spentInCategory(budget.categoryId, month)
            val due = BudgetAlertCheck.shouldAlert(
                spentPaise = spent,
                limitPaise = budget.monthlyLimitPaise,
                lastAlertedPeriod = budget.lastAlertedPeriod,
                currentPeriod = month.periodCode,
            )
            if (!due) continue

            val name = container.masterData.category(budget.categoryId)?.name ?: continue
            Notifications.postBudgetAlert(
                context = applicationContext,
                budgetId = budget.id,
                categoryName = name,
                spentPaise = spent,
                limitPaise = budget.monthlyLimitPaise,
            )
            // Marked after posting, so a crash between the two costs a duplicate alert rather
            // than a missing one.
            container.planning.markBudgetAlerted(budget.id, month)
        }
    }

    private companion object {
        /**
         * Messages the parser ruled out are kept a fortnight, long enough to answer "why was this
         * not captured?" and short enough that OTPs and promos do not accumulate on the phone
         * forever. Unrecognised messages are never pruned — those are the parser's known gaps.
         */
        const val PRUNE_AFTER_DAYS = 14
    }
}

/**
 * Scheduling for [DailyReviewWorker].
 *
 * A one-time request that re-enqueues itself, rather than [androidx.work.PeriodicWorkRequest].
 * Periodic work repeats on an interval measured from whenever it first ran, so a 24-hour period
 * drifts — and it cannot be aimed at 9pm. Since the whole point is a specific time of evening,
 * computing the delay to the next 9pm each time is the only version that actually keeps its
 * promise.
 */
object ReviewReminder {

    const val WORK_NAME = "gupta-daily-review"

    /**
     * Points the job at the next occurrence of [hour]:[minute], or cancels it outright.
     *
     * [ExistingWorkPolicy.REPLACE] so calling this from app start and from the settings screen is
     * harmless: the delay is recomputed from the same clock, so a repeat call lands on the same
     * moment.
     */
    fun schedule(context: Context, enabled: Boolean, hour: Int, minute: Int) {
        val manager = WorkManager.getInstance(context)
        if (!enabled) {
            manager.cancelUniqueWork(WORK_NAME)
            return
        }

        val request = OneTimeWorkRequestBuilder<DailyReviewWorker>()
            .setInitialDelay(delayUntilNext(hour, minute), TimeUnit.MILLISECONDS)
            .build()

        manager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /** Convenience for the common case of scheduling straight from stored settings. */
    fun syncFrom(context: Context, settings: AppSettings) = schedule(
        context = context,
        // One job serves both features, so it needs to run if either is on.
        enabled = settings.reviewReminderEnabled || settings.budgetAlertsEnabled,
        hour = settings.reminderHour,
        minute = settings.reminderMinute,
    )

    /**
     * Milliseconds from [nowMillis] to the next [hour]:[minute] in the device's own time zone.
     *
     * Zoned rather than arithmetic on millis: on a day when the clocks change, "9pm tomorrow" is
     * not always 24 hours away, and `ZonedDateTime` is what knows that.
     */
    fun delayUntilNext(
        hour: Int,
        minute: Int,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        var target = now
            .withHour(hour.coerceIn(0, 23))
            .withMinute(minute.coerceIn(0, 59))
            .withSecond(0)
            .withNano(0)

        // Already gone today, so aim at tomorrow. `isAfter` and not `isBefore`: landing exactly on
        // the target moment should schedule the next day, not fire instantly and then again.
        if (!target.isAfter(now)) target = target.plusDays(1)

        return Duration.between(now, target).toMillis().coerceAtLeast(0L)
    }
}
