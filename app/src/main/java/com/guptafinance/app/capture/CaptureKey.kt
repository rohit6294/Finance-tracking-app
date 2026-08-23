package com.guptafinance.app.capture

import com.guptafinance.app.domain.model.SourceKind
import java.security.MessageDigest

/**
 * Builds the idempotency key stored in `captured_message.bodyHash`.
 *
 * Android delivers the same message more than once, by design and routinely:
 *
 *  - `SMS_RECEIVED` is an ordered broadcast and can be re-delivered if the process
 *    dies while it is being handled.
 *  - `NotificationListenerService.onListenerConnected()` is followed by
 *    `getActiveNotifications()`, which hands back every notification already on
 *    screen — all of them, every time the service reconnects, which happens after
 *    a reboot, an app update, or the system restarting the listener.
 *
 * Without a stable key each of those becomes a fresh transaction in the ledger.
 *
 * The direction of the trade-off here is deliberate. A key that is too *narrow*
 * produces a duplicate, which the review inbox shows the user and the dedup engine
 * offers to merge. A key that is too *broad* silently swallows a real transaction —
 * two ₹50 chai payments on the same afternoon collapsing into one — and nothing in
 * the app can ever tell that it happened. So every component that distinguishes two
 * genuine events is kept in the key, and coarsening is avoided entirely.
 *
 * That is why the timestamp is not rounded. For SMS it is the service-centre
 * timestamp carried inside the PDU, which is *identical* on re-delivery because it
 * was set by the network, not by us. For notifications it is `postTime`, which is
 * likewise stable across reconnects. Since redelivery reproduces the timestamp
 * exactly, there is nothing for a rounding window to absorb.
 */
object CaptureKey {

    /**
     * @param source which channel the message arrived on
     * @param senderOrPackage SMS sender ID, or the notification's package name
     * @param discriminator notification key; empty for SMS, which has no equivalent
     * @param body the exact text that will be stored and later re-parsed
     * @param timestamp SMSC timestamp or notification postTime — never "now"
     */
    fun bodyHash(
        source: SourceKind,
        senderOrPackage: String,
        discriminator: String,
        body: String,
        timestamp: Long,
    ): String {
        // A length-prefixed join, so no field's contents can be arranged to look like
        // a field boundary. Joining on a plain separator would let a body containing
        // the separator collide with a different (sender, body) pair.
        val parts = listOf(
            source.name,
            senderOrPackage,
            discriminator,
            body,
            timestamp.toString(),
        )
        val canonical = buildString {
            for (part in parts) {
                append(part.length)
                append(':')
                append(part)
            }
        }
        return sha256(canonical)
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX[value ushr 4])
                append(HEX[value and 0x0F])
            }
        }
    }

    private const val HEX = "0123456789abcdef"
}
