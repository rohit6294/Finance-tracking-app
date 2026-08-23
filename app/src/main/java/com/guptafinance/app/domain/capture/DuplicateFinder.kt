package com.guptafinance.app.domain.capture

import com.guptafinance.app.capture.parser.TextNormalizer
import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.TxnStatus

/**
 * Decides whether a newly captured transaction is the same event as one already in
 * the ledger.
 *
 * One UPI payment can produce three rows: the bank's SMS, the payment app's
 * notification, and — if the user is thorough — a manual entry they typed before
 * either arrived. All three describe the same money leaving the same account, and the
 * user asked to be able to merge them.
 *
 * The costs of the two possible mistakes are not symmetric, and the tiers below are
 * arranged around that. Failing to merge leaves a visible duplicate that the review
 * screen offers to fold together — annoying, self-correcting. Merging wrongly deletes
 * a real payment from the ledger, and nothing afterwards can tell that it happened.
 * So only the two tiers that are essentially certain merge on their own; the merely
 * plausible ones are surfaced as a question.
 *
 * Pure functions over rows the caller has already fetched, so the whole ranking can be
 * exercised on the JVM without a database.
 */
object DuplicateFinder {

    /**
     * How far apart two records of the same payment can be.
     *
     * A bank SMS and the payment app's notification for one transfer arrive within
     * seconds of each other, but `occurredAt` is not the arrival time — for SMS it is
     * the service-centre timestamp, and a delayed SMS can land a minute or more after
     * the notification. Two minutes covers observed skew with room to spare while
     * staying far below the interval at which someone makes two separate payments of
     * the identical amount.
     */
    const val CROSS_CHANNEL_WINDOW_MS = 120_000L

    /**
     * The window for matching against a *manual* entry.
     *
     * This one is generous on purpose: the user types the entry when they remember to,
     * which may be well before or after the bank gets around to texting. Twenty minutes
     * is the span over which "I already wrote this one down" is still plausible.
     */
    const val NEARBY_WINDOW_MS = 20 * 60_000L

    enum class Strength(val isAutoMergeable: Boolean) {
        /**
         * The same UPI reference / UTR. That number is issued per transaction by the
         * settlement system, so two rows carrying it are the same payment — there is no
         * scenario in which they are not.
         */
        EXACT_REFERENCE(true),

        /**
         * Same amount, same direction, within two minutes, captured on two *different*
         * channels, with counterparties that do not disagree.
         *
         * Requiring different channels is what makes this safe. Two ₹100 payments a
         * minute apart — splitting a bill by paying two people separately — is an
         * ordinary thing to do, and both would arrive as bank SMS. But the bank does not
         * text twice about one payment, and PhonePe does not notify twice, so one row
         * from each channel describing the same amount is one payment seen twice.
         */
        CROSS_CHANNEL_ECHO(true),

        /** Same amount, direction and minute, but from the same channel. Asked, not assumed. */
        SAME_AMOUNT_AND_TIME(false),

        /** Further apart, but the counterparty or person agrees. Usually a manual entry. */
        NEARBY_WITH_MATCHING_PARTY(false),
    }

    data class Match(
        val existing: TxnEntity,
        val strength: Strength,
        /** Which row survives the merge. See [choosePrimary]. */
        val primary: TxnEntity,
        val duplicate: TxnEntity,
    )

    /**
     * @param incoming the freshly inserted row, already carrying an id
     * @param refMatch a row with the same non-null refNumber, if the caller found one
     * @param candidates rows with the same amount in a window around [incoming],
     *   excluding [incoming] itself
     */
    fun bestMatch(
        incoming: TxnEntity,
        refMatch: TxnEntity?,
        candidates: List<TxnEntity>,
    ): Match? {
        if (refMatch != null && refMatch.id != incoming.id) {
            return match(incoming, refMatch, Strength.EXACT_REFERENCE)
        }

        val sameDirection = candidates.filter {
            it.id != incoming.id && it.type.direction == incoming.type.direction
        }

        // Nearest in time first, so when several rows qualify the closest one wins
        // rather than whichever the query happened to return first.
        val ranked = sameDirection.sortedBy { gap(incoming, it) }

        ranked.firstOrNull { candidate ->
            gap(incoming, candidate) <= CROSS_CHANNEL_WINDOW_MS &&
                isCrossChannel(incoming, candidate) &&
                !partiesDisagree(incoming, candidate)
        }?.let { return match(incoming, it, Strength.CROSS_CHANNEL_ECHO) }

        ranked.firstOrNull { gap(incoming, it) <= CROSS_CHANNEL_WINDOW_MS }
            ?.let { return match(incoming, it, Strength.SAME_AMOUNT_AND_TIME) }

        ranked.firstOrNull { candidate ->
            gap(incoming, candidate) <= NEARBY_WINDOW_MS && partiesAgree(incoming, candidate)
        }?.let { return match(incoming, it, Strength.NEARBY_WITH_MATCHING_PARTY) }

        return null
    }

    private fun match(incoming: TxnEntity, existing: TxnEntity, strength: Strength): Match {
        val primary = choosePrimary(incoming, existing)
        return Match(
            existing = existing,
            strength = strength,
            primary = primary,
            duplicate = if (primary.id == incoming.id) existing else incoming,
        )
    }

    /**
     * Which of two rows survives a merge.
     *
     * The rule is: whichever row carries more *human* input wins, and time only breaks
     * ties. Both halves of that matter.
     *
     * A CONFIRMED row outranks a PENDING one because the user has already been through
     * it — they set the category, chose between "paid Karan for a cab" and "lent Karan
     * money", maybe wrote a note. Folding that into a freshly captured row would silently
     * discard all of it *and* push a reviewed transaction back into the inbox. Since a
     * merge can be triggered by a notification arriving two minutes after the SMS the
     * user already dealt with, this is an ordinary case, not a corner one.
     *
     * A MANUAL row outranks a captured one for the same reason at one remove: the user
     * typed it, so it holds meaning no parser produced. It ranks below confirmation
     * because confirmation is the more recent act of attention.
     *
     * Only when neither row has anything human on it does age decide, and then the older
     * one wins so the outcome is the same whichever channel happened to arrive first.
     */
    private fun choosePrimary(a: TxnEntity, b: TxnEntity): TxnEntity {
        val rankA = humanInputRank(a)
        val rankB = humanInputRank(b)
        return when {
            rankA != rankB -> if (rankA > rankB) a else b
            a.occurredAt != b.occurredAt -> if (a.occurredAt <= b.occurredAt) a else b
            else -> if (a.id <= b.id) a else b
        }
    }

    private fun humanInputRank(txn: TxnEntity): Int {
        var rank = 0
        if (txn.status == TxnStatus.CONFIRMED) rank += 2
        if (txn.sourceKind == SourceKind.MANUAL) rank += 1
        return rank
    }

    private fun gap(a: TxnEntity, b: TxnEntity): Long =
        kotlin.math.abs(a.occurredAt - b.occurredAt)

    private fun isCrossChannel(a: TxnEntity, b: TxnEntity): Boolean =
        a.sourceKind != b.sourceKind &&
            a.sourceKind != SourceKind.MANUAL &&
            b.sourceKind != SourceKind.MANUAL

    // ------------------------------------------------------------------- parties

    /**
     * True only when both rows name a party and the two names cannot be the same.
     *
     * The asymmetry with [partiesAgree] is deliberate. A bank SMS says "KARAN SHARMA"
     * while the PhonePe notification for the same payment may say only "UPI payment" —
     * absence is not disagreement, so a missing name must not block a merge. But
     * "KARAN SHARMA" against "ZOMATO" is two different payments, whatever the amounts.
     */
    private fun partiesDisagree(a: TxnEntity, b: TxnEntity): Boolean {
        val left = normalizedParty(a) ?: return false
        val right = normalizedParty(b) ?: return false
        return !namesCouldMatch(left, right)
    }

    private fun partiesAgree(a: TxnEntity, b: TxnEntity): Boolean {
        if (a.personId != null && a.personId == b.personId) return true
        val left = normalizedParty(a) ?: return false
        val right = normalizedParty(b) ?: return false
        return namesCouldMatch(left, right)
    }

    private fun normalizedParty(txn: TxnEntity): String? =
        txn.counterpartyRaw?.let { TextNormalizer.normalize(it) }?.takeIf { it.isNotBlank() }

    /**
     * Whether two normalized names plausibly refer to the same party.
     *
     * Comparison is case-insensitive because [TextNormalizer.normalize] uppercases both
     * sides — names are stored exactly as the bank wrote them, since that is what the
     * user recognises on a review card, and only the comparison is case-blind.
     *
     * The first-word rule is what handles the real mismatch: banks truncate. "KARAN" in
     * a notification and "KARAN SHARMA" in the SMS are the same person, and requiring
     * full equality would leave that pair unmerged forever.
     */
    private fun namesCouldMatch(left: String, right: String): Boolean {
        if (left == right) return true
        if (left.contains(right) || right.contains(left)) return true

        val leftFirst = left.substringBefore(' ')
        val rightFirst = right.substringBefore(' ')
        return leftFirst.length >= 3 && leftFirst == rightFirst
    }
}
