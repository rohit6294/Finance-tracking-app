package com.guptafinance.app.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.guptafinance.app.R
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.ui.MainActivity

/**
 * The app's two notifications, and nothing else.
 *
 * There is deliberately no per-transaction notification. The user asked for a batch to review on
 * opening the app, and a phone that buzzes at every UPI payment would be worse than the problem
 * this app was built to solve — the bank already sends one.
 *
 * Both notifications are silent by default in the sense that matters: they are informational,
 * they are posted at most once a day, and neither is ongoing.
 */
object Notifications {

    /** Evening nudge: "you have things to confirm". */
    const val CHANNEL_REVIEW = "review_reminder"

    /** A category has eaten its monthly limit. */
    const val CHANNEL_BUDGET = "budget_alert"

    private const val ID_REVIEW = 1001

    /**
     * Budget alerts use one notification per budget, so several can coexist. Offsetting by a
     * fixed base keeps them clear of [ID_REVIEW] no matter how many budgets exist.
     */
    private const val ID_BUDGET_BASE = 2000

    /**
     * Creates both channels.
     *
     * Idempotent, and cheap enough to call on every process start: the platform treats a repeat
     * create as a no-op except for the name and description, which is exactly the behaviour you
     * want when those strings change in an update. Importance cannot be lowered this way once the
     * channel exists — the user owns that setting from the moment the channel is created, which is
     * why both start at DEFAULT rather than HIGH.
     */
    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_REVIEW,
                "Daily review reminder",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "One evening reminder when there are captured payments to confirm."
                setShowBadge(true)
            },
        )

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_BUDGET,
                "Budget alerts",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "When spending in a category reaches its monthly limit."
                setShowBadge(true)
            },
        )
    }

    /**
     * True when the app may actually post.
     *
     * On Android 13+ POST_NOTIFICATIONS is a runtime permission, and posting without it fails
     * silently — no exception, no notification. Checking first is what lets the caller skip the
     * work rather than believe it succeeded.
     */
    fun canPost(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun postReviewReminder(context: Context, pendingCount: Int, unrecognizedCount: Int) {
        if (!canPost(context) || pendingCount + unrecognizedCount == 0) return

        val title = when {
            pendingCount == 1 -> "1 payment to confirm"
            pendingCount > 1 -> "$pendingCount payments to confirm"
            else -> "Some messages could not be read"
        }
        val body = buildString {
            if (pendingCount > 0) {
                append("Check the category and person on ")
                append(if (pendingCount == 1) "it" else "them")
                append(" before the day blurs together.")
            }
            if (unrecognizedCount > 0) {
                if (isNotEmpty()) append(' ')
                append(unrecognizedCount)
                append(if (unrecognizedCount == 1) " message" else " messages")
                append(" looked like money but could not be read.")
            }
        }

        post(context, ID_REVIEW, CHANNEL_REVIEW, title, body)
    }

    /**
     * @param budgetId used as the notification id offset so a second category's alert does not
     *   overwrite the first one's.
     */
    fun postBudgetAlert(
        context: Context,
        budgetId: Long,
        categoryName: String,
        spentPaise: Long,
        limitPaise: Long,
    ) {
        if (!canPost(context)) return

        val over = spentPaise >= limitPaise
        val title = if (over) {
            "$categoryName is over its limit"
        } else {
            "$categoryName is close to its limit"
        }
        val body = if (over) {
            "${Money.format(spentPaise)} spent against a ${Money.format(limitPaise)} limit — " +
                "${Money.format(spentPaise - limitPaise)} over."
        } else {
            "${Money.format(spentPaise)} of ${Money.format(limitPaise)} used, " +
                "${Money.format(limitPaise - spentPaise)} left this month."
        }

        // A budget id is a Long but always small in practice; the modulo is only here so a
        // pathological id cannot collide with the review notification.
        post(context, ID_BUDGET_BASE + (budgetId % 900).toInt(), CHANNEL_BUDGET, title, body)
    }

    private fun post(
        context: Context,
        id: Int,
        channel: String,
        title: String,
        body: String,
    ) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            id,
            intent,
            // IMMUTABLE because nothing outside this app has any business filling in extras, and
            // on API 31+ one of MUTABLE/IMMUTABLE is mandatory.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()

        // Wrapped because the permission can be revoked between the check above and this call,
        // and a SecurityException from a reminder must not take down a background worker.
        runCatching { NotificationManagerCompat.from(context).notify(id, notification) }
    }
}
