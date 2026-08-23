package com.guptafinance.app.domain.review

import com.guptafinance.app.capture.parser.FieldExtractors
import com.guptafinance.app.capture.parser.TextNormalizer
import com.guptafinance.app.data.TransactionRunner
import com.guptafinance.app.data.dao.RuleDao
import com.guptafinance.app.data.entity.RuleEntity
import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.capture.SuggestionEngine
import com.guptafinance.app.domain.model.AliasKind
import com.guptafinance.app.domain.model.RuleMatchType
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.TxnStatus
import com.guptafinance.app.domain.model.TxnType

/**
 * The confirm flow — the moment a guess becomes a fact, and the only moment the app learns.
 *
 * The user asked for exactly this: *"every day whenever I will open app it will ask for
 * confirmation whether app selects and captures it correctly or not, if not correct then I
 * should be able to edit"*. Everything captured is PENDING and invisible to every total
 * until it passes through here.
 *
 * Confirming does two things at once, and they have to be one database transaction:
 *
 *  1. The transaction becomes CONFIRMED, so it starts counting.
 *  2. What the user decided is written down as a [RuleEntity] and, where a person was
 *     named, as a [com.guptafinance.app.data.entity.PersonAliasEntity].
 *
 * The second part is the whole of the app's intelligence. There is no model and no API — the
 * app is right about the tea shop on the corner because it was corrected once and wrote that
 * down. If the rule write failed while the confirm succeeded, the app would quietly stop
 * learning while appearing to work, and the user would keep making the same correction
 * forever without ever knowing why.
 */
class ReviewCoordinator(
    private val ledger: LedgerRepository,
    private val master: MasterDataRepository,
    private val rules: RuleDao,
    private val transactions: TransactionRunner,
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    /** What one confirm did, so the UI can say "learned: SWIGGY → Food" rather than nothing. */
    data class ConfirmResult(
        val txnId: Long,
        val wasEdited: Boolean,
        /** The pattern a rule was written for, or null when there was nothing to learn from. */
        val learnedPattern: String? = null,
        val learnedAlias: String? = null,
    )

    /**
     * Confirms [edited], which is the pending row with the user's corrections already applied.
     *
     * Taking the whole row rather than a set of changed fields is deliberate: the review
     * screen already holds an edited copy, and passing that copy means there is exactly one
     * place where the final values are decided. A parameter list of nullable overrides would
     * make "the user cleared the category" and "the user did not touch the category"
     * indistinguishable.
     *
     * @param learn set false for a bulk "confirm all", where the user accepted a screenful
     *   without reading it. Crediting rules for attention that was not paid would inflate
     *   hit counts and make a wrong rule look proven.
     */
    suspend fun confirm(edited: TxnEntity, learn: Boolean = true): ConfirmResult =
        transactions.inTransaction {
            val original = ledger.findById(edited.id)
                ?: error("cannot confirm txn ${edited.id}: no such row")

            val wasEdited = original.type != edited.type ||
                original.categoryId != edited.categoryId ||
                original.personId != edited.personId

            val timestamp = now()
            ledger.save(
                edited.copy(
                    status = TxnStatus.CONFIRMED,
                    updatedAt = timestamp,
                ),
            )

            if (!learn) return@inTransaction ConfirmResult(edited.id, wasEdited)

            val learning = learn(original, edited, wasEdited, timestamp)
            ConfirmResult(
                txnId = edited.id,
                wasEdited = wasEdited,
                learnedPattern = learning.pattern,
                learnedAlias = learning.alias,
            )
        }

    /**
     * Confirms several rows as they stand.
     *
     * Nothing is learned. A user tapping "confirm all" is saying "none of these are worth my
     * time", which is not the same as "every suggestion here is correct" — and a rule
     * credited on that basis would go on to be trusted for rows the user never looked at.
     */
    suspend fun confirmAll(txns: List<TxnEntity>): Int {
        var confirmed = 0
        for (txn in txns) {
            confirm(txn, learn = false)
            confirmed++
        }
        return confirmed
    }

    /**
     * Marks a captured row as not a transaction.
     *
     * The row is kept, not deleted — see [LedgerRepository.ignore]. An IGNORED row is
     * excluded from every total but still holds the message it came from, which is what
     * lets a wrongly-ignored payment be found again instead of being gone.
     */
    suspend fun ignore(txnId: Long) = ledger.ignore(txnId)

    /** Deletes a captured row outright, for a user who wants it gone rather than filed. */
    suspend fun discard(txnId: Long) = ledger.delete(txnId)

    // -------------------------------------------------------------------- learning

    private data class Learned(val pattern: String?, val alias: String?)

    /**
     * Writes down what the user decided.
     *
     * Everything here keys off two strings recovered from the stored message: the VPA and
     * the counterparty name. Both are re-derived rather than remembered, because the
     * transaction row keeps the verbatim body and re-reading it cannot go stale.
     *
     * A row whose counterparty is only a channel label ("UPI payment", "ATM withdrawal")
     * teaches nothing and is skipped. Learning from it would write a rule saying every UPI
     * payment is groceries, which would then be applied confidently to all of them.
     */
    private suspend fun learn(
        original: TxnEntity,
        edited: TxnEntity,
        wasEdited: Boolean,
        timestamp: Long,
    ): Learned {
        val vpa = edited.rawText?.let { FieldExtractors.vpa(it) }
        val counterparty = edited.counterpartyRaw
            ?.takeUnless { FieldExtractors.isChannelLabel(it) }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        // Only SMS carries a sender ID worth matching on. A notification's "sender" is a
        // package name, which identifies the payment app rather than anything about the
        // payment, so a rule keyed on it would fire on every PhonePe transaction alike.
        val senderId = edited.sourceIdentifier?.takeIf { original.sourceKind == SourceKind.SMS }

        val applied = SuggestionEngine.match(
            rules = rules.allByPrecision(),
            counterparty = counterparty,
            vpa = vpa,
            senderId = senderId,
        )

        val target = ruleTarget(vpa, counterparty)
        val pattern = target?.let { writeRule(it, edited, timestamp) }
        creditOrDiscredit(applied, rewritten = pattern != null, wasEdited, timestamp)
        val alias = learnAlias(edited, vpa, counterparty)

        return Learned(pattern, alias)
    }

    private data class RuleTarget(val matchType: RuleMatchType, val pattern: String)

    /**
     * The most precise thing this message can be recognised by next time.
     *
     * A VPA wins because it is a globally unique handle: `karan@ybl` is one person's UPI
     * address, whereas the display name a bank prints can be shared by two people and can
     * change spelling between messages. When there is no VPA, the cleaned counterparty name
     * is the fallback. When there is neither, nothing is learned.
     */
    private fun ruleTarget(vpa: String?, counterparty: String?): RuleTarget? = when {
        vpa != null -> RuleTarget(RuleMatchType.VPA, vpa.lowercase())
        counterparty != null -> {
            val normalized = TextNormalizer.normalize(counterparty)
            if (normalized.isBlank()) null else RuleTarget(RuleMatchType.CONTAINS, normalized)
        }

        else -> null
    }

    /**
     * Writes or rewrites the rule for [target], recording what the confirmed row means.
     *
     * Only written when there is something to remember. A confirmed row with no category and
     * no person says nothing a rule could usefully replay — and an empty rule would still
     * occupy the pattern, shadowing a later one that did carry a decision.
     *
     * When an existing rule's suggestion is being *changed*, the hit and miss counts are
     * reset. They described how the old suggestion performed; carrying a miss count onto a
     * different suggestion would retire a rule that has never once been wrong.
     *
     * A rule that already says exactly this is left alone — unless it had been retired by
     * miss counts, in which case it is rewritten to revive it. The user has just confirmed
     * the very thing it was saying, so continuing to ignore it would mean making the same
     * correction every month while a correct rule sat in the table, disqualified.
     *
     * @return the pattern actually written, or null when nothing was
     */
    private suspend fun writeRule(
        target: RuleTarget,
        edited: TxnEntity,
        timestamp: Long,
    ): String? {
        if (edited.categoryId == null && edited.personId == null) return null

        val existing = rules.find(target.matchType.name, target.pattern)
        if (existing != null && existing.agreesWith(edited) && existing.isTrustworthy()) return null

        rules.upsert(
            RuleEntity(
                id = existing?.id ?: 0,
                matchType = target.matchType,
                pattern = target.pattern,
                suggestedCategoryId = edited.categoryId,
                suggestedPersonId = edited.personId,
                suggestedType = edited.type,
                hitCount = 0,
                missCount = 0,
                // Learned from a confirmation, not typed in Settings. That distinction is
                // what lets this rule retire itself later: the user cannot see it in a list,
                // so it must be able to stop applying on its own.
                isUserCreated = existing?.isUserCreated ?: false,
                createdAt = existing?.createdAt ?: timestamp,
                lastUsedAt = existing?.lastUsedAt,
            ),
        )
        return target.pattern
    }

    /** True when this rule already suggests exactly what the confirmed row says. */
    private fun RuleEntity.agreesWith(txn: TxnEntity): Boolean =
        suggestedCategoryId == txn.categoryId &&
            suggestedPersonId == txn.personId &&
            suggestedType == txn.type

    /**
     * Records whether the rule that spoke was right.
     *
     * Skipped when that same rule has just been rewritten with the user's new answer: it no
     * longer makes the suggestion that was wrong, so marking it against would penalise a
     * rule for something it no longer says. A *different* rule that fired — typically a broad
     * CONTAINS rule that lost to a newly written VPA rule — does get marked, because it is
     * still there and will fire again.
     */
    private suspend fun creditOrDiscredit(
        applied: RuleEntity?,
        rewritten: Boolean,
        wasEdited: Boolean,
        timestamp: Long,
    ) {
        if (applied == null) return
        when {
            !wasEdited -> rules.recordHit(applied.id, timestamp)
            // A rewrite has already replaced the wrong suggestion; a miss on top would
            // punish the replacement.
            rewritten -> Unit
            else -> rules.recordMiss(applied.id)
        }
    }

    /**
     * Teaches the app that this counterparty text means this person.
     *
     * The alias table is what makes a future message from the same person resolve without a
     * rule, and it is written through [MasterDataRepository.learnAlias] — which normalizes
     * with the same [TextNormalizer] functions the ingestor uses to look aliases up. Writing
     * one side raw and matching the other normalized is the failure mode this shares a
     * function to avoid: the table fills with entries that can never match anything, and the
     * app appears to learn nothing.
     *
     * @return the raw alias learned, for the UI's confirmation message
     */
    private suspend fun learnAlias(
        edited: TxnEntity,
        vpa: String?,
        counterparty: String?,
    ): String? {
        val personId = edited.personId ?: return null

        // The VPA is the alias worth having, because it is exact. The name is learned too:
        // the same person's IMPS transfers carry no VPA at all, and without the name those
        // would never resolve.
        vpa?.let { master.learnAlias(personId, it, AliasKind.VPA) }
        counterparty?.let { master.learnAlias(personId, it, AliasKind.SMS_NAME) }

        return vpa ?: counterparty
    }

    // ------------------------------------------------------------------ duplicates

    /**
     * The row this one may be a second copy of, or null.
     *
     * Only the tiers that were *not* merged automatically reach here: the certain ones were
     * folded in at capture time. This is the user's requirement in the plainest terms —
     * *"let's say my app extracts the same transaction from SMS and notification as 2
     * transactions so I should be able to merge or delete one"* — and it asks rather than
     * acts, because the alternative is an app that silently deletes half of two genuinely
     * separate ₹100 payments.
     */
    suspend fun duplicateOf(txn: TxnEntity) = ledger.duplicateSuggestion(txn)

    suspend fun merge(duplicateId: Long, primaryId: Long) = ledger.merge(duplicateId, primaryId)

    /** Records that these two are genuinely separate, so the prompt never returns. */
    suspend fun keepBoth(txnIdA: Long, txnIdB: Long) = ledger.keepBoth(txnIdA, txnIdB)

    /**
     * Whether this row still needs a decision from the user before it can be confirmed.
     *
     * A dues type without a person is the one genuinely broken state: "I lent ₹500" with
     * nobody attached cannot appear in Dues, cannot be settled, and silently drops out of
     * the one screen the user opened the app to check.
     */
    fun blockingIssue(txn: TxnEntity): String? = when {
        txn.amountPaise <= 0L -> "Enter an amount"
        txn.type.requiresPerson && txn.personId == null -> "Choose who this was with"
        else -> null
    }

    /** True when the suggested type is one the parser could not have known. Prompts a look. */
    fun needsAttention(txn: TxnEntity): Boolean =
        txn.categoryId == null && txn.type != TxnType.TRANSFER
}
