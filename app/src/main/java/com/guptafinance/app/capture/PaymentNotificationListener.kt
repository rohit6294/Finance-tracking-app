package com.guptafinance.app.capture

import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.guptafinance.app.BuildConfig
import com.guptafinance.app.appContainer
import com.guptafinance.app.capture.parser.NotificationParser
import com.guptafinance.app.capture.parser.NotificationSnapshot
import kotlinx.coroutines.launch

/**
 * Reads payment notifications from the apps on [NotificationParser.watchedApps].
 *
 * This is the second capture channel, and it exists because the first one has a hole the
 * user cannot see: a bank only texts about a payment above its own alert threshold, so
 * small UPI payments — the ₹40 chai, the ₹120 auto — often produce no SMS at all. The
 * paying app, however, always posts a notification.
 *
 * A notification listener is the most invasive permission this app asks for: once granted,
 * it is handed *every* notification on the phone, including message previews. Two things
 * limit what that means in practice, and both are deliberate:
 *
 *  - **The package check happens first.** Before any field of a notification is read, the
 *    package is tested against the allow-list. For anything not on it, this service reads
 *    no title, no text, and stores nothing — the notification is dropped while still an
 *    opaque object.
 *  - **The allow-list is four payment apps.** WhatsApp is not on it despite carrying UPI
 *    payments, precisely because reading its notifications would mean reading chat
 *    messages. See [NotificationParser.watchedApps] for the full reasoning.
 *
 * Everything past the extraction of fields is shared with the SMS path, so a notification
 * cannot be classified by different rules than a message.
 */
class PaymentNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return

        if (notification.packageName !in NotificationParser.watchedPackages) {
            // Only in debug builds, and only the package name — never a field of the
            // notification. This is the breadcrumb that shows up when a payment app
            // renames its package and captures quietly stop; shipping it would put a line
            // in logcat for every notification the phone shows, which is noise with no
            // reader.
            if (BuildConfig.DEBUG) Log.v(TAG, "skipping ${notification.packageName}")
            return
        }

        ingest(notification)
    }

    /**
     * Re-reads what is already on screen when the listener connects.
     *
     * Without this, notifications posted while the service was down are lost outright —
     * and it is down every time the phone reboots, the app updates, or the system decides
     * to restart the binding. Since the connect callback hands back *every* active
     * notification each time, this path would be a duplicate factory if it were not for the
     * idempotency hash in [CaptureKey]: the notification's key and `postTime` are both
     * stable across reconnects, so a second reading of the same notification hashes to the
     * same value and is dropped by the unique index.
     */
    override fun onListenerConnected() {
        super.onListenerConnected()

        val active = try {
            activeNotifications
        } catch (error: Exception) {
            // Documented to throw if the listener is not connected yet — which can happen
            // despite this being the connected callback, if the binding drops immediately.
            Log.w(TAG, "could not read active notifications", error)
            return
        } ?: return

        active.filter { it.packageName in NotificationParser.watchedPackages }
            .forEach { ingest(it) }
    }

    private fun ingest(sbn: StatusBarNotification) {
        val snapshot = snapshotOf(sbn) ?: return
        val container = appContainer

        container.applicationScope.launch {
            try {
                val outcome = container.captureIngestor.ingestNotification(snapshot)
                Log.d(TAG, "${snapshot.packageName} -> ${outcome::class.simpleName}")
            } catch (error: Exception) {
                Log.e(TAG, "notification ingest failed", error)
            }
        }
    }

    /**
     * Lifts the fields the parser needs out of the platform types.
     *
     * This is the only place in the app that touches `Notification.extras`, which is what
     * lets every layer above it be tested on the JVM.
     */
    private fun snapshotOf(sbn: StatusBarNotification): NotificationSnapshot? {
        val notification = sbn.notification ?: return null
        val extras: Bundle = notification.extras ?: return null

        return NotificationSnapshot(
            packageName = sbn.packageName,
            notificationKey = sbn.key ?: "",
            title = extras.text(Notification.EXTRA_TITLE),
            text = extras.text(Notification.EXTRA_TEXT),
            bigText = extras.text(Notification.EXTRA_BIG_TEXT),
            subText = extras.text(Notification.EXTRA_SUB_TEXT),
            infoText = extras.text(Notification.EXTRA_INFO_TEXT),
            postedAt = sbn.postTime,
            isOngoing = sbn.isOngoing,
            // A group summary restates its children, so reading both would capture one
            // payment twice from one app in a single instant.
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
        )
    }

    /**
     * Reads one extras field as text.
     *
     * `getCharSequence` rather than `getString`, because a notification built with a
     * `SpannableString` — styled text, which payment apps do use for the amount — stores a
     * CharSequence that is not a String, and `getString` returns null for it. That failure
     * is silent and would look exactly like an app that had stopped notifying.
     */
    private fun Bundle.text(key: String): String? =
        getCharSequence(key)?.toString()?.takeIf { it.isNotBlank() }

    private companion object {
        const val TAG = "NotifCapture"
    }
}
