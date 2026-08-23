package com.guptafinance.app.data.repo

import com.guptafinance.app.data.dao.CapturedMessageDao
import com.guptafinance.app.data.dao.RuleDao
import com.guptafinance.app.data.entity.CapturedMessageEntity
import com.guptafinance.app.data.entity.RuleEntity
import com.guptafinance.app.domain.capture.CaptureIngestor
import com.guptafinance.app.domain.model.RuleMatchType
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.domain.time.Days
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * The capture machinery as the UI sees it: what was read, what was learned, and the
 * ability to go back over it.
 *
 * Two things live here that no other repository needs. The first is the list of messages
 * the app looked at and could not read — the honest record of what it is missing, shown in
 * Settings rather than hidden, because a parser that silently drops a bank's new wording is
 * indistinguishable from one that works until the month's total is wrong. The second is the
 * rule table, which is the whole of the app's learning: every correction the user makes in
 * the review inbox becomes a row here, and there is nothing else behind the suggestions.
 */
class CaptureRepository(
    private val messages: CapturedMessageDao,
    private val rules: RuleDao,
    private val ingestor: CaptureIngestor,
    private val now: () -> Long = { System.currentTimeMillis() },
    /**
     * Where re-parsing runs. It is thousands of regex evaluations, so it belongs off the
     * main thread even though every database call inside it would already have moved
     * itself.
     */
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {

    // -------------------------------------------------------------------- messages

    fun observeRecentMessages(limit: Int = 200): Flow<List<CapturedMessageEntity>> =
        messages.observeRecent(limit)

    /** Financial-looking messages that matched no template. The parser's to-do list. */
    fun observeUnrecognized(limit: Int = 100): Flow<List<CapturedMessageEntity>> =
        messages.observeUnrecognized(limit)

    fun observeUnrecognizedCount(): Flow<Int> = messages.observeUnrecognizedCount()

    /** The message a transaction was read from, so the review screen can show the original. */
    suspend fun messageForTxn(txnId: Long): CapturedMessageEntity? = messages.findForTxn(txnId)

    suspend fun reparseCandidateCount(): Int = messages.awaitingReparseCount()

    // ----------------------------------------------------------------- re-parsing

    /**
     * What one "re-parse everything" run did.
     *
     * Reported back rather than left silent because the action's whole purpose is recovery,
     * and "nothing was found" and "seventeen transactions were recovered" call for very
     * different next steps from the user.
     */
    data class ReparseSummary(
        val scanned: Int,
        val recovered: Int,
        val stillUnrecognized: Int,
        val stillRejected: Int,
    ) {
        val foundSomething: Boolean get() = recovered > 0
    }

    /**
     * Runs the current parser over every stored message that never produced a transaction.
     *
     * This is the payoff for keeping message bodies. Adding a pattern for a bank's new
     * wording fixes messages that arrive from then on; this recovers the ones already
     * missed, which for a monthly rent debit could be a year of them.
     *
     * Messages that already produced a transaction are not touched — see
     * [CaptureIngestor.reparse] for why re-reading them would destroy the user's own
     * edits. Recovered transactions arrive as PENDING, so they land in the review inbox
     * like any other capture rather than appearing in totals unannounced.
     *
     * @param batchSize how many rows to hold at once; paging keeps a year of stored OTPs
     *   from being read into memory in one list
     */
    suspend fun reparseAll(batchSize: Int = 100): ReparseSummary = withContext(worker) {
        var afterId = 0L
        var scanned = 0
        var recovered = 0
        var unrecognized = 0
        var rejected = 0

        while (true) {
            val batch = messages.awaitingReparse(afterId, batchSize)
            if (batch.isEmpty()) break

            for (message in batch) {
                afterId = message.id
                scanned++
                when (ingestor.reparse(message)) {
                    is CaptureIngestor.Outcome.Captured -> recovered++
                    is CaptureIngestor.Outcome.Unparsed -> unrecognized++
                    is CaptureIngestor.Outcome.Rejected -> rejected++
                    // Neither can happen on this path: the claim step is skipped, and every
                    // row queried has a source the parser handles. Counted as rejected so
                    // the totals still add up to `scanned` if that ever changes.
                    CaptureIngestor.Outcome.AlreadySeen -> rejected++
                    is CaptureIngestor.Outcome.NotStored -> rejected++
                }
            }
        }

        ReparseSummary(
            scanned = scanned,
            recovered = recovered,
            stillUnrecognized = unrecognized,
            stillRejected = rejected,
        )
    }

    // ------------------------------------------------------------------- pruning

    /**
     * Deletes stored bodies of messages that were confidently not transactions.
     *
     * Only [com.guptafinance.app.domain.model.ParseStatus.NOT_A_TRANSACTION] rows go, and
     * only old ones. That pile is OTPs, promotions and delivery notifications: text with no
     * value to keep and, in the case of an OTP, text that is actively better gone. The
     * UNRECOGNIZED pile is deliberately spared — those are the messages a future pattern
     * might recover, and pruning them would throw away the only copy.
     *
     * @param olderThanDays age threshold; the default keeps a fortnight, long enough to
     *   diagnose "why was this ignored?" while the user still remembers the message
     */
    suspend fun pruneRejected(olderThanDays: Int = 14) {
        val cutoff = now() - olderThanDays.coerceAtLeast(0) * Days.MILLIS_PER_DAY
        messages.pruneRejectedBefore(cutoff)
    }

    // --------------------------------------------------------------------- rules

    fun observeRules(): Flow<List<RuleEntity>> = rules.observeAll()

    suspend fun allRules(): List<RuleEntity> = rules.allByPrecision()

    suspend fun findRule(matchType: RuleMatchType, pattern: String): RuleEntity? =
        rules.find(matchType.name, pattern)

    /**
     * Writes a rule the user created by hand in Settings.
     *
     * Marked [RuleEntity.isUserCreated], which exempts it from the miss-count retirement in
     * [RuleEntity.isTrustworthy]: a rule the user typed out deliberately should keep
     * applying even after it is overridden a few times, because they can see it in a list
     * and delete it. An auto-learned rule has no such visibility, which is exactly why that
     * one is allowed to retire itself.
     */
    suspend fun saveUserRule(
        matchType: RuleMatchType,
        pattern: String,
        categoryId: Long? = null,
        personId: Long? = null,
        type: TxnType? = null,
    ): Long {
        val normalized = normalizePattern(matchType, pattern)
        require(normalized.isNotEmpty()) { "rule pattern cannot be blank" }
        val existing = rules.find(matchType.name, normalized)
        return rules.upsert(
            RuleEntity(
                id = existing?.id ?: 0,
                matchType = matchType,
                pattern = normalized,
                suggestedCategoryId = categoryId,
                suggestedPersonId = personId,
                suggestedType = type,
                // A hand-edited rule starts over: the counts described how the *old*
                // suggestion performed, and carrying a miss count onto a different
                // suggestion would retire a rule that has never once been wrong.
                hitCount = 0,
                missCount = 0,
                isUserCreated = true,
                createdAt = existing?.createdAt ?: now(),
                lastUsedAt = existing?.lastUsedAt,
            ),
        )
    }

    suspend fun updateRule(rule: RuleEntity) = rules.update(rule)

    suspend fun deleteRule(id: Long) = rules.deleteById(id)

    /** Credits a rule whose suggestion the user accepted unchanged. */
    suspend fun recordRuleHit(id: Long) = rules.recordHit(id, now())

    /** Records that the user overrode this rule. Enough of these and it stops applying. */
    suspend fun recordRuleMiss(id: Long) = rules.recordMiss(id)

    suspend fun allRulesForExport(): List<RuleEntity> = rules.allForExport()

    /**
     * Case and punctuation handling must match [com.guptafinance.app.domain.capture.SuggestionEngine]
     * exactly, or a rule the user typed will sit in the table matching nothing.
     *
     * The engine upper-cases CONTAINS patterns and lower-cases VPAs at match time, so
     * storing them in that form is not strictly required — but it is what makes the rule
     * list in Settings readable, and it makes the unique (matchType, pattern) index do its
     * job: "swiggy" and "SWIGGY" would otherwise be two rows that behave identically.
     */
    private fun normalizePattern(matchType: RuleMatchType, pattern: String): String {
        val trimmed = pattern.trim()
        return when (matchType) {
            RuleMatchType.VPA -> trimmed.lowercase()
            RuleMatchType.CONTAINS, RuleMatchType.SENDER -> trimmed.uppercase()
        }
    }

    // --------------------------------------------------------------- maintenance

    /** Forgets everything learned, without touching the ledger. Offered in Settings. */
    suspend fun forgetAllRules() = rules.deleteAll()

    /** Deletes every stored message body. The transactions read from them survive. */
    suspend fun forgetAllMessages() = messages.deleteAll()
}
