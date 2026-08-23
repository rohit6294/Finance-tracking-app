package com.guptafinance.app.capture.parser

/**
 * Turns one raw message into a [ParseResult].
 *
 * The pipeline is deliberately linear and free of side effects: classify the sender,
 * classify the message, then read fields out of it. Nothing here touches the database
 * or any Android API, which is what lets the whole thing be exercised on the JVM.
 *
 * Note what this file does **not** do. It never decides a category, a person or a
 * transaction type. Sending ₹500 to Karan is a fact; whether that was a loan, a share
 * of a cab fare or a gift is meaning, and no amount of pattern matching can recover
 * it. Meaning is settled by the user in the review inbox, and keeping the two apart is
 * what stops a wrong guess from quietly poisoning the ledger.
 */
object TransactionParser {

    /** Which capture path a message arrived on. Recorded for traceability only. */
    enum class Channel(val label: String) {
        SMS("sms"),
        NOTIFICATION("notif"),
    }

    fun parseSms(sender: String?, body: String): ParseResult =
        parse(SenderClassifier.classify(sender), body, Channel.SMS)

    /**
     * Parses [rawBody] against an already-classified sender.
     *
     * Exposed separately so the notification listener can supply an identity built
     * from a package name instead of an SMS header.
     */
    fun parse(identity: SenderIdentity, rawBody: String, channel: Channel): ParseResult {
        val body = TextNormalizer.tidyBody(rawBody)
        if (body.isBlank()) return ParseResult.NotATransaction("empty")

        return when (val classified = MessageClassifier.classify(body)) {
            is MessageClass.NotFinancial -> ParseResult.NotATransaction(classified.reason)
            is MessageClass.Unclear -> ParseResult.Unrecognized("no movement verb matched")
            is MessageClass.Movement -> read(identity, body, classified.kind, channel)
        }
    }

    private fun read(
        identity: SenderIdentity,
        body: String,
        kind: MovementKind,
        channel: Channel,
    ): ParseResult {
        // A movement with no readable amount is a gap, not a non-event: some bank has
        // changed its wording. Surfacing it as Unrecognized is what makes that visible
        // in Settings instead of costing months of silently missed transactions.
        val amountPaise = AmountExtractor.extract(body)
            ?: return ParseResult.Unrecognized("amount could not be isolated")

        val party = FieldExtractors.counterparty(body)
        val last4 = FieldExtractors.accountLast4(body)
        val reference = FieldExtractors.referenceNumber(body)

        return ParseResult.Parsed(
            ParsedTransaction(
                amountPaise = amountPaise,
                movementKind = kind,
                accountLast4 = last4,
                counterpartyRaw = party?.name,
                counterpartyIsChannelOnly = party?.isChannelOnly ?: false,
                vpa = FieldExtractors.vpa(body),
                refNumber = reference,
                matchedTemplate = templateId(channel, identity, kind, party),
                isCardTransaction = FieldExtractors.isCardTransaction(body),
                bankKey = identity.bankKey,
                senderTrust = identity.trust,
                confidence = confidence(identity, party, last4, reference),
            ),
        )
    }

    /**
     * A stable label for the combination of rules that produced this parse, e.g.
     * `sms/HDFC/DEBIT/to-name`. When a wrong counterparty turns up in the ledger three
     * months from now, this is what turns "the parser got it wrong" into a specific
     * pattern that can be fixed and pinned with a fixture.
     */
    private fun templateId(
        channel: Channel,
        identity: SenderIdentity,
        kind: MovementKind,
        party: FieldExtractors.Counterparty?,
    ): String = listOf(
        channel.label,
        identity.bankKey ?: identity.header ?: "unknown",
        kind.name,
        party?.viaPattern ?: "amount-only",
    ).joinToString("/")

    // ------------------------------------------------------------------ scoring

    /**
     * Confidence weights. They sum to exactly 100 so a message carrying every
     * corroborating signal scores full marks and nothing needs clamping upward.
     *
     * This score only orders and flags the review inbox. It never suppresses a
     * capture: the user sees every parsed transaction regardless, and a low score just
     * means "look at this one first".
     */
    private const val BASE = 25

    private const val WEIGHT_BANK_SENDER = 25
    private const val WEIGHT_COMMERCIAL_SENDER = 12
    private const val WEIGHT_REFERENCE = 20
    private const val WEIGHT_ACCOUNT = 15
    private const val WEIGHT_NAMED_PARTY = 15
    private const val WEIGHT_CHANNEL_PARTY = 5

    /**
     * A DLT header ending in `-P` is registered with the operator as *promotional*.
     * Real transaction alerts go out on the transactional or service categories, so a
     * movement arriving on a promotional header is odd enough to demand a second look
     * — but it is penalised rather than dropped, because a bank misconfiguring its own
     * header must not cost the user a real transaction.
     */
    private const val PENALTY_PROMOTIONAL_HEADER = 25

    private fun confidence(
        identity: SenderIdentity,
        party: FieldExtractors.Counterparty?,
        accountLast4: String?,
        reference: String?,
    ): Int {
        var score = BASE

        score += when (identity.trust) {
            SenderTrust.BANK -> WEIGHT_BANK_SENDER
            SenderTrust.COMMERCIAL -> WEIGHT_COMMERCIAL_SENDER
            SenderTrust.UNTRUSTED, SenderTrust.ABSENT -> 0
        }
        if (reference != null) score += WEIGHT_REFERENCE
        if (accountLast4 != null) score += WEIGHT_ACCOUNT
        score += when {
            party == null -> 0
            party.isChannelOnly -> WEIGHT_CHANNEL_PARTY
            else -> WEIGHT_NAMED_PARTY
        }
        if (identity.isPromotionalHeader) score -= PENALTY_PROMOTIONAL_HEADER

        return score.coerceIn(0, 100)
    }
}
