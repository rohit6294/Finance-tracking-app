package com.guptafinance.app.capture.parser

import com.guptafinance.app.domain.model.Direction

/**
 * The mechanical facts extracted from one message. Deliberately contains no
 * category, person or transaction type — those are *meaning*, which no regex can
 * determine and which the user confirms in the review inbox.
 *
 * Keeping the two apart is the core design decision of this app: facts are near
 * always correct, meaning is a guess, and mixing them would make every number
 * suspect.
 */
data class ParsedTransaction(
    val amountPaise: Long,
    /** What kind of movement this is. [direction] is derived from it, never set separately. */
    val movementKind: MovementKind,
    /** Masked account digits from the message, e.g. "1234". Null if absent. */
    val accountLast4: String? = null,
    /** Counterparty exactly as written, e.g. "KARAN SHARMA" or "SWIGGY". */
    val counterpartyRaw: String? = null,
    /**
     * True when [counterpartyRaw] names only the channel ("UPI payment") because no
     * real party could be found. Such a label must never be turned into a Person.
     */
    val counterpartyIsChannelOnly: Boolean = false,
    /** UPI virtual payment address if present, e.g. "karan@okaxis". */
    val vpa: String? = null,
    /** UPI reference / UTR. The strongest duplicate-detection key available. */
    val refNumber: String? = null,
    /** Which template matched, recorded so misparses can be traced to a rule. */
    val matchedTemplate: String,
    /** True when the source was a credit-card alert rather than a bank account. */
    val isCardTransaction: Boolean = false,
    /** Bank family from the sender header, e.g. "HDFC". Null for notifications. */
    val bankKey: String? = null,
    val senderTrust: SenderTrust = SenderTrust.ABSENT,
    /**
     * How much of the message was understood, 0–100.
     *
     * Used only to order and flag the review inbox — a low score never suppresses a
     * capture. The user reviews everything either way; this just puts the doubtful
     * ones where they'll get a second look.
     */
    val confidence: Int = 0,
) {
    val direction: Direction get() = movementKind.direction
}

/**
 * Outcome of running one message through the parser.
 *
 * [NotATransaction] and [Unrecognized] are kept distinct on purpose.
 * [NotATransaction] means the classifier is confident this is an OTP or a promotion —
 * expected, uninteresting, prunable. [Unrecognized] means the message looked
 * financial but could not be read, which is a real gap: a bank has changed its format
 * and transactions are being silently missed. Those are surfaced in Settings so the
 * template can be added.
 */
sealed interface ParseResult {

    data class Parsed(val transaction: ParsedTransaction) : ParseResult

    data class NotATransaction(val reason: String) : ParseResult

    data class Unrecognized(val reason: String) : ParseResult
}
