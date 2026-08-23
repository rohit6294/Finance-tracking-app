package com.guptafinance.app.domain.capture

import com.guptafinance.app.capture.CaptureKey
import com.guptafinance.app.capture.parser.AmountExtractor
import com.guptafinance.app.capture.parser.NotificationParser
import com.guptafinance.app.capture.parser.NotificationSnapshot
import com.guptafinance.app.capture.parser.ParseResult
import com.guptafinance.app.capture.parser.ParsedTransaction
import com.guptafinance.app.capture.parser.SenderClassifier
import com.guptafinance.app.capture.parser.SenderIdentity
import com.guptafinance.app.capture.parser.TextNormalizer
import com.guptafinance.app.capture.parser.TransactionParser
import com.guptafinance.app.data.TransactionRunner
import com.guptafinance.app.data.dao.AccountDao
import com.guptafinance.app.data.dao.CapturedMessageDao
import com.guptafinance.app.data.dao.PersonAliasDao
import com.guptafinance.app.data.dao.RuleDao
import com.guptafinance.app.data.dao.TxnDao
import com.guptafinance.app.data.entity.CapturedMessageEntity
import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.domain.model.ParseStatus
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.TxnStatus

/**
 * The single path by which a captured message becomes a row in the ledger.
 *
 * Both capture channels — the SMS receiver and the notification listener — end up here,
 * and they are deliberately thin: they extract platform data into plain values and hand
 * it over. Everything that decides what gets stored, what it is suggested to mean, and
 * whether it duplicates something already recorded happens in this one class, so the two
 * channels cannot drift apart in behaviour.
 *
 * The sequence is the same for both:
 *
 *  1. **Gate.** Decide whether the message is worth storing at all. Anything that fails
 *     here is dropped without a trace — no row, no body, nothing.
 *  2. **Claim.** Write `captured_message` with the idempotency hash. If the hash is
 *     already there, this is a redelivery and the whole thing stops.
 *  3. **Suggest.** Resolve the counterparty to a person, apply learned rules, and get a
 *     proposed type and category from [SuggestionEngine].
 *  4. **Insert.** Write the transaction as PENDING, never CONFIRMED. The user reviews it
 *     when they next open the app, which is the flow they asked for.
 *  5. **Deduplicate.** Look for the same payment already recorded on the other channel,
 *     and fold it in when that is certain rather than merely likely.
 *
 * Steps 2–5 run inside one database transaction. That is not defensive tidiness: step 2
 * claims the hash that makes redelivery a no-op, so a crash between 2 and 4 would leave a
 * message marked as parsed with no transaction behind it, and no possibility of the
 * broadcast being reprocessed. The payment would be gone silently, which is the one
 * failure this app must not have.
 */
class CaptureIngestor(
    private val messages: CapturedMessageDao,
    private val txns: TxnDao,
    private val rules: RuleDao,
    private val aliases: PersonAliasDao,
    private val accounts: AccountDao,
    private val transactions: TransactionRunner,
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    sealed interface Outcome {
        /** Failed the gate. Nothing was written; [reason] is for logcat, not the user. */
        data class NotStored(val reason: String) : Outcome

        /** The hash was already present — a redelivered broadcast or a listener reconnect. */
        data object AlreadySeen : Outcome

        /** Stored as evidence, but decided against: an OTP, a promotion, a failed payment. */
        data class Rejected(val messageId: Long, val reason: String) : Outcome

        /**
         * Looked like a transaction but could not be read. Stored, and surfaced in
         * Settings, because this is what a bank changing its wording looks like from the
         * inside — and the alternative is months of quietly missing transactions.
         */
        data class Unparsed(val messageId: Long, val reason: String) : Outcome

        data class Captured(
            val messageId: Long,
            val txnId: Long,
            val suggestion: Suggestion,
            /** Set when this was folded into an existing row instead of standing alone. */
            val mergedIntoId: Long? = null,
        ) : Outcome
    }

    // ------------------------------------------------------------------------- SMS

    /**
     * @param sender the SMS originating address, e.g. `AD-HDFCBK-S`
     * @param body the full message text, with multipart segments already joined
     * @param sentAt the service-centre timestamp from the PDU — **not** the current
     *   time. It is what makes the idempotency hash survive redelivery, and it is also
     *   the honest answer to "when did this happen" for an SMS that arrived late.
     */
    suspend fun ingestSms(sender: String?, body: String, sentAt: Long): Outcome {
        val identity = SenderClassifier.classify(sender)

        // Only messages from a registered sender ID are stored — never one from a plain
        // phone number.
        //
        // This is the gate that keeps personal messages out of the database entirely, and
        // it is needed because the amount gate below is not enough on its own: "I sent 500
        // to him" contains a movement verb followed by a number, so it passes. It would
        // then be stored verbatim and listed as an unreadable message in Settings, which
        // is both a privacy leak and noise.
        //
        // Nothing is lost by dropping these. India's DLT scheme requires every
        // transactional SMS to go out on a registered alphanumeric header, so a bank alert
        // from a bare mobile number does not exist. A friend *forwarding* their own bank
        // SMS does, and capturing that would be wrong anyway — it is not the user's money.
        //
        // The test is `header == null`, not a trust level, and that distinction matters: a
        // small bank whose header is not in `SenderClassifier`'s list is UNTRUSTED but
        // still has a header, so it is still captured. Gating on trust instead would
        // silently drop every bank the list has not heard of.
        if (identity.header == null) {
            return Outcome.NotStored("sender '${identity.raw}' is not a registered header")
        }

        val text = TextNormalizer.tidyBody(body)
        if (text.isBlank()) return Outcome.NotStored("empty body")

        // No rupee figure means it cannot be a transaction alert, whatever else it is.
        // Checking here rather than after parsing is what keeps delivery reports, KYC
        // reminders and marketing out of storage rather than merely out of the ledger.
        if (!AmountExtractor.containsAmount(text)) return Outcome.NotStored("no rupee amount")

        return persist(
            source = SourceKind.SMS,
            sourceIdentifier = identity.raw,
            // SMS has no per-message identifier of its own. The sender, body and SMSC
            // timestamp together are what distinguish two messages.
            discriminator = "",
            body = text,
            occurredAt = sentAt.takeIf { it > 0 } ?: now(),
            result = TransactionParser.parse(identity, text, TransactionParser.Channel.SMS),
            identity = identity,
        )
    }

    // ---------------------------------------------------------------- notifications

    /**
     * Ingests one notification.
     *
     * The allow-list, the ongoing/group-summary checks and the in-flight wording filter
     * all live in [NotificationParser.read], which returns null for anything that should
     * not be stored. A notification from an app that is not on the list is never composed
     * into a body and never reaches this class's storage path.
     */
    suspend fun ingestNotification(snapshot: NotificationSnapshot): Outcome {
        val read = NotificationParser.read(snapshot)
            ?: return Outcome.NotStored("not a candidate notification")

        return persist(
            source = SourceKind.NOTIFICATION,
            sourceIdentifier = snapshot.packageName,
            // `StatusBarNotification.key` distinguishes two notifications posted by the
            // same app in the same instant, which the body and timestamp alone cannot.
            discriminator = snapshot.notificationKey,
            body = read.body,
            occurredAt = snapshot.postedAt.takeIf { it > 0 } ?: now(),
            result = read.result,
            identity = null,
        )
    }

    // --------------------------------------------------------------------- shared

    /**
     * Re-runs the parser over a message that is already stored.
     *
     * This is what makes `captured_message` worth keeping. When a bank changes its wording
     * and transactions start being missed, adding a pattern fixes future messages; this
     * recovers the ones already lost, because the verbatim bodies are still on disk.
     *
     * Only messages with **no transaction of their own** are reconsidered. A row that
     * already produced a transaction is left strictly alone, even if the parser would now
     * read it differently: the user may have confirmed it, edited its amount, attached a
     * person and filed it under a category, and none of that survives being overwritten by
     * a fresh parse. Improving the reading of a message the user has already dealt with is
     * not worth discarding the dealing with it.
     *
     * @return the outcome, with [Outcome.Captured] when this message now yields a
     *   transaction it did not before
     */
    suspend fun reparse(message: CapturedMessageEntity): Outcome {
        if (message.parsedTxnId != null) {
            return Outcome.NotStored("message ${message.id} already has a transaction")
        }

        val identity = when (message.source) {
            SourceKind.SMS -> SenderClassifier.classify(message.packageOrSender)
            // A notification has no sender ID; the app key stands in for the DLT header so
            // the template name stays traceable, exactly as it does on the live path.
            SourceKind.NOTIFICATION, SourceKind.MANUAL -> null
        }

        val result = when (message.source) {
            SourceKind.SMS -> TransactionParser.parse(
                identity ?: SenderClassifier.classify(message.packageOrSender),
                message.body,
                TransactionParser.Channel.SMS,
            )

            SourceKind.NOTIFICATION -> NotificationParser.read(
                NotificationSnapshot(
                    packageName = message.packageOrSender,
                    text = message.body,
                    postedAt = message.receivedAt,
                ),
            )?.result ?: return Outcome.NotStored("notification body no longer parses")

            // Manual rows never come from a message, so there is nothing to re-read.
            SourceKind.MANUAL -> return Outcome.NotStored("manual entries are not parsed")
        }

        val parseStatus = statusOf(result)

        return transactions.inTransaction {
            when (result) {
                is ParseResult.NotATransaction -> {
                    messages.linkTransaction(message.id, null, parseStatus.name)
                    Outcome.Rejected(message.id, result.reason)
                }

                is ParseResult.Unrecognized -> {
                    messages.linkTransaction(message.id, null, parseStatus.name)
                    Outcome.Unparsed(message.id, result.reason)
                }

                is ParseResult.Parsed -> capture(
                    messageId = message.id,
                    parsed = result.transaction,
                    source = message.source,
                    sourceIdentifier = message.packageOrSender,
                    body = message.body,
                    occurredAt = message.receivedAt,
                    identity = identity,
                )
            }
        }
    }

    private fun statusOf(result: ParseResult): ParseStatus = when (result) {
        is ParseResult.Parsed -> ParseStatus.PARSED
        is ParseResult.NotATransaction -> ParseStatus.NOT_A_TRANSACTION
        is ParseResult.Unrecognized -> ParseStatus.UNRECOGNIZED
    }

    private suspend fun persist(
        source: SourceKind,
        sourceIdentifier: String,
        discriminator: String,
        body: String,
        occurredAt: Long,
        result: ParseResult,
        identity: SenderIdentity?,
    ): Outcome {
        val hash = CaptureKey.bodyHash(
            source = source,
            senderOrPackage = sourceIdentifier,
            discriminator = discriminator,
            body = body,
            timestamp = occurredAt,
        )

        val parseStatus = when (result) {
            is ParseResult.Parsed -> ParseStatus.PARSED
            is ParseResult.NotATransaction -> ParseStatus.NOT_A_TRANSACTION
            is ParseResult.Unrecognized -> ParseStatus.UNRECOGNIZED
        }

        return transactions.inTransaction {
            val messageId = messages.insertIfNew(
                CapturedMessageEntity(
                    source = source,
                    packageOrSender = sourceIdentifier,
                    body = body,
                    receivedAt = now(),
                    bodyHash = hash,
                    parseStatus = parseStatus,
                    matchedTemplate = (result as? ParseResult.Parsed)?.transaction?.matchedTemplate,
                ),
            )
            if (messageId == -1L) return@inTransaction Outcome.AlreadySeen

            when (result) {
                is ParseResult.NotATransaction ->
                    Outcome.Rejected(messageId, result.reason)

                is ParseResult.Unrecognized ->
                    Outcome.Unparsed(messageId, result.reason)

                is ParseResult.Parsed ->
                    capture(messageId, result.transaction, source, sourceIdentifier, body, occurredAt, identity)
            }
        }
    }

    private suspend fun capture(
        messageId: Long,
        parsed: ParsedTransaction,
        source: SourceKind,
        sourceIdentifier: String,
        body: String,
        occurredAt: Long,
        identity: SenderIdentity?,
    ): Outcome {
        val suggestion = SuggestionEngine.suggest(
            parsed = parsed,
            rules = rules.allByPrecision(),
            aliasPersonId = resolvePerson(parsed),
            senderId = identity?.header,
        )

        val timestamp = now()
        val row = TxnEntity(
            amountPaise = parsed.amountPaise,
            type = suggestion.type,
            accountId = parsed.accountLast4?.let { accounts.findByLast4(it)?.id },
            categoryId = suggestion.categoryId,
            personId = suggestion.personId,
            occurredAt = occurredAt,
            note = suggestion.note,
            // Always PENDING. A captured transaction is a proposal until the user has
            // looked at it, and nothing here is confident enough to skip that — the whole
            // point of the review inbox is that "gave money to Karan" does not say whether
            // it was a loan or a cab fare.
            status = TxnStatus.PENDING,
            sourceKind = source,
            rawText = body,
            refNumber = parsed.refNumber,
            counterpartyRaw = parsed.counterpartyRaw,
            sourceIdentifier = sourceIdentifier,
            createdAt = timestamp,
            updatedAt = timestamp,
        )

        val txnId = txns.insert(row)
        messages.linkTransaction(messageId, txnId, ParseStatus.PARSED.name)

        val mergedInto = foldIfDuplicate(row.copy(id = txnId))
        return Outcome.Captured(messageId, txnId, suggestion, mergedInto)
    }

    /**
     * Resolves the counterparty text to a known person, or null.
     *
     * The VPA is tried first because it is exact — `karan@ybl` identifies one handle,
     * while the display name a bank prints can be shared by two people. Both lookups go
     * through [TextNormalizer.normalize] so they match however the alias was originally
     * spelled; the confirm flow must write aliases through the same function, or the two
     * halves will never meet.
     *
     * A channel-only counterparty ("UPI", "IMPS", "ATM") is skipped: it names the rails,
     * not a party, and looking it up would attach whoever happened to be learned under
     * that word to every transaction on that channel.
     */
    private suspend fun resolvePerson(parsed: ParsedTransaction): Long? {
        parsed.vpa?.let { vpa ->
            aliases.findByNormalized(TextNormalizer.normalize(vpa))?.let { return it.personId }
        }

        if (parsed.counterpartyIsChannelOnly) return null
        val name = parsed.counterpartyRaw ?: return null
        val normalized = TextNormalizer.normalize(name)
        if (normalized.isBlank()) return null

        return aliases.findByNormalized(normalized)?.personId
    }

    /**
     * Folds [inserted] into an existing row when they are certainly the same payment.
     *
     * Only [DuplicateFinder.Strength.isAutoMergeable] tiers act here. Weaker matches are
     * left alone on purpose: the review screen recomputes candidates for each pending row
     * and asks, which is what the user wanted — "I should be able to merge or delete one".
     * Nothing is recorded on the row about a suspected duplicate, so a merge the app never
     * proposed cannot become one it silently performed.
     *
     * @return the id of the row that survived, or null when no merge happened
     */
    private suspend fun foldIfDuplicate(inserted: TxnEntity): Long? {
        val refMatch = inserted.refNumber?.let { txns.findByRefNumber(it, inserted.id) }
        val candidates = txns.findDuplicateCandidates(
            amountPaise = inserted.amountPaise,
            excludeTxnId = inserted.id,
            windowStart = inserted.occurredAt - DuplicateFinder.NEARBY_WINDOW_MS,
            windowEnd = inserted.occurredAt + DuplicateFinder.NEARBY_WINDOW_MS,
        )

        val match = DuplicateFinder.bestMatch(inserted, refMatch, candidates) ?: return null
        if (!match.strength.isAutoMergeable) return null

        val timestamp = now()
        txns.markMerged(duplicateId = match.duplicate.id, primaryId = match.primary.id, now = timestamp)
        enrich(match.primary, match.duplicate, timestamp)
        return match.primary.id
    }

    /**
     * Copies provenance the surviving row is missing off the row being folded in.
     *
     * A bank SMS carries the UTR and the account digits; the payment app's notification
     * carries neither, but often has the better-spelled counterparty name. Whichever of
     * the two survives should end up with the union of what they knew.
     *
     * Only *provenance* is copied, never meaning — not the type, not the category, not the
     * person. Those either came from the user, in which case overwriting them is the exact
     * mistake this whole merge path is built to avoid, or they are a suggestion, and one
     * suggestion is no better than another. Only null fields are filled, so nothing the
     * user set is touched.
     */
    private suspend fun enrich(primary: TxnEntity, duplicate: TxnEntity, timestamp: Long) {
        val enriched = primary.copy(
            refNumber = primary.refNumber ?: duplicate.refNumber,
            accountId = primary.accountId ?: duplicate.accountId,
            counterpartyRaw = primary.counterpartyRaw ?: duplicate.counterpartyRaw,
            updatedAt = timestamp,
        )
        if (enriched != primary) txns.update(enriched)
    }
}
