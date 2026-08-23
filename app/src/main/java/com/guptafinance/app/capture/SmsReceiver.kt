package com.guptafinance.app.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import android.util.Log
import com.guptafinance.app.appContainer
import com.guptafinance.app.domain.capture.CaptureIngestor
import kotlinx.coroutines.launch

/**
 * Receives incoming SMS and hands the text to [CaptureIngestor].
 *
 * Deliberately almost empty. Everything that decides what a message means lives in the
 * parser and the ingestor, both of which are plain Kotlin and unit-tested; what is left
 * here is the part that can only be done against the Android platform, and it is exactly
 * three things: joining multipart segments, reading the network's timestamp, and not
 * blocking the main thread.
 *
 * The receiver is registered in the manifest rather than at runtime, because it has to
 * work when the app is not running — which is the normal case for an SMS arriving. The
 * capture toggle in Settings enables and disables this component through `PackageManager`
 * instead of checking a preference here: a disabled component is never woken at all, which
 * is both cheaper and more honest than waking up, reading a flag and going back to sleep.
 */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val parts: Array<SmsMessage>? = try {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        } catch (error: Exception) {
            // A malformed PDU is the OEM's problem, not something to crash the messaging
            // stack over — this runs inside a broadcast to the whole system.
            Log.w(TAG, "could not read PDUs from SMS_RECEIVED", error)
            return
        }

        if (parts.isNullOrEmpty()) return

        // A long SMS arrives as several segments in one broadcast, each holding its own
        // slice of the text. They must be joined before parsing: banks routinely push the
        // reference number past the 160-character boundary, so reading only the first
        // segment would drop the strongest duplicate-detection signal there is — and, for
        // some wordings, the amount itself.
        val body = parts.joinToString(separator = "") { it.messageBody ?: "" }

        // `displayOriginatingAddress` is what preserves an alphanumeric sender ID like
        // "AD-HDFCBK-S". `originatingAddress` can return the raw encoded form, and the
        // sender ID is what the whole classification chain keys off.
        val sender = parts.first().displayOriginatingAddress

        // The service-centre timestamp: when the network accepted the message, not when
        // this process happened to see it. Two things depend on that distinction. It is
        // stable across redelivery, so it can safely be part of the idempotency hash; and
        // when an SMS is delayed by hours it records the transaction on the day it
        // actually happened rather than the day the phone got signal back.
        val sentAt = parts.first().timestampMillis

        val container = context.appContainer
        // Broadcast delivery ends when onReceive returns and the process becomes killable,
        // so the database write has to be kept alive explicitly. goAsync() holds the
        // broadcast open for the few milliseconds an insert takes.
        val pending = goAsync()
        container.applicationScope.launch {
            try {
                val outcome = container.captureIngestor.ingestSms(sender, body, sentAt)
                Log.d(TAG, "sms from $sender -> ${outcome::class.simpleName}")
            } catch (error: Exception) {
                // Never let a capture failure surface as a crash inside a system
                // broadcast. The message is lost, which is bad; taking down the messaging
                // stack with an ANR would be worse.
                Log.e(TAG, "sms ingest failed", error)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "SmsCapture"
    }
}
