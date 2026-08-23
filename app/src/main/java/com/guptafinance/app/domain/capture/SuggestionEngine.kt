package com.guptafinance.app.domain.capture

import com.guptafinance.app.capture.parser.MovementKind
import com.guptafinance.app.capture.parser.ParsedTransaction
import com.guptafinance.app.capture.parser.TextNormalizer
import com.guptafinance.app.data.entity.RuleEntity
import com.guptafinance.app.domain.model.RuleMatchType
import com.guptafinance.app.domain.model.TxnType

/**
 * What the app proposes for a captured transaction, before the user confirms it.
 *
 * This is the whole of the app's "intelligence", and it is worth being clear about
 * what it is not: it is not a model, it has no opinion about the world, and it never
 * generalises. It only remembers what the user has already told it. The first payment
 * to a new tea shop is a bare guess; after one correction, every later payment to that
 * shop is right — because the correction was written down as a rule, not because
 * anything was learned in the statistical sense.
 *
 * That design is a direct consequence of the requirement that no AI API be used, and
 * it turns out to fit the problem better than a classifier would: a person's spending
 * is a few hundred recurring counterparties, which is precisely the case where exact
 * memory beats inference.
 */
data class Suggestion(
    val type: TxnType,
    val categoryId: Long? = null,
    val personId: Long? = null,
    /** The rule that produced this, so accepting it can credit the rule with a hit. */
    val appliedRuleId: Long? = null,
    /** Pre-filled note, used only where the movement kind implies one. */
    val note: String? = null,
    /** True when nothing but the movement kind informed this — i.e. a pure default. */
    val isBareDefault: Boolean = false,
)

object SuggestionEngine {

    /**
     * The type to propose when nothing is known about the counterparty.
     *
     * Every one of these is a *guess about meaning*, which the parser deliberately
     * refuses to make — so it is made here instead, where it is clearly labelled as a
     * suggestion sitting in front of a user who will confirm it.
     *
     * DEBIT becomes EXPENSE rather than LENT on purpose. Both are plausible when you
     * send money to a friend, and the user's own example was exactly this: paying Karan
     * for a cab is not lending to Karan. Expense is the commoner case by a wide margin,
     * and more importantly it is the *safer* wrong answer — a missed expense understates
     * spending, while a phantom loan invents a debt that someone might actually be
     * asked for.
     */
    fun defaultTypeFor(kind: MovementKind): TxnType = when (kind) {
        MovementKind.DEBIT -> TxnType.EXPENSE
        MovementKind.CREDIT -> TxnType.INCOME

        // The individual card swipes were already captured as expenses when the bank
        // texted about them. Booking the bill payment as another expense would count
        // every card cycle twice, so it is a transfer between the user's own accounts.
        MovementKind.CARD_BILL_PAYMENT -> TxnType.TRANSFER

        // Wallet top-ups and self-transfers move money without spending it.
        MovementKind.SELF_TRANSFER -> TxnType.TRANSFER

        // A reversal is money coming back from a debit that was already recorded.
        //
        // There is no REFUND type, and the alternatives are both imperfect: booking it
        // as a TRANSFER leaves the original expense standing, so the month's spending
        // stays overstated; booking it as INCOME overstates income by the same amount
        // but leaves the *net* — which is the number this app is built around — exactly
        // right. Net correctness wins, and the pre-filled note tells the user what it
        // is so they can instead delete the original if they prefer clean category
        // totals.
        MovementKind.REVERSAL -> TxnType.INCOME
    }

    private fun defaultNoteFor(kind: MovementKind): String? = when (kind) {
        MovementKind.REVERSAL -> "Refund / reversal"
        MovementKind.CARD_BILL_PAYMENT -> "Credit card bill"
        MovementKind.SELF_TRANSFER -> "Moved between my own accounts"
        MovementKind.DEBIT, MovementKind.CREDIT -> null
    }

    /**
     * Builds a suggestion for one parsed transaction.
     *
     * [rules] must already be ordered most-precise-first (see `RuleDao.allByPrecision`),
     * and [aliasPersonId] is the person the caller resolved from the counterparty text.
     * Neither lookup happens here, so this stays a pure function that can be tested on
     * the JVM without a database.
     */
    fun suggest(
        parsed: ParsedTransaction,
        rules: List<RuleEntity>,
        aliasPersonId: Long? = null,
        senderId: String? = null,
    ): Suggestion {
        val fallbackType = defaultTypeFor(parsed.movementKind)
        val haystack = matchTargets(parsed, senderId)

        val rule = firstMatch(rules, haystack)

        if (rule == null) {
            return Suggestion(
                type = fallbackType,
                personId = aliasPersonId,
                note = defaultNoteFor(parsed.movementKind),
                isBareDefault = aliasPersonId == null,
            )
        }

        // A rule's suggested type is honoured only when it agrees with the direction the
        // message actually describes. Money leaving the account cannot become INCOME
        // because a stale rule says so: the parser read the direction off the bank's own
        // words, and that is a fact, while the rule is a memory of something the user
        // once chose in a different situation.
        val ruleType = rule.suggestedType?.takeIf { it.direction == parsed.direction }

        return Suggestion(
            type = ruleType ?: fallbackType,
            categoryId = rule.suggestedCategoryId,
            // A rule naming a person wins over an alias match, because the rule came
            // from an explicit correction while the alias may have been auto-learned.
            personId = rule.suggestedPersonId ?: aliasPersonId,
            appliedRuleId = rule.id,
            note = defaultNoteFor(parsed.movementKind),
            isBareDefault = false,
        )
    }

    /**
     * The rule that applies to a counterparty, VPA and sender, or null.
     *
     * The confirm flow needs this. Crediting a rule for a suggestion the user accepted, or
     * marking it against one they overrode, means knowing which rule spoke — and a stored
     * transaction does not remember. Re-deriving it here is exact rather than approximate:
     * the same rule list, the same matcher, the same trust check, so a rule can never be
     * credited for a suggestion it did not make.
     *
     * Re-deriving also beats persisting the id on the row. A stored `appliedRuleId` would
     * go stale the moment the rule was edited or deleted, and would then credit hits to a
     * rule that no longer says what it said.
     *
     * @param counterparty the counterparty text, or null when it merely names the channel —
     *   see [com.guptafinance.app.capture.parser.FieldExtractors.isChannelLabel]
     */
    fun match(
        rules: List<RuleEntity>,
        counterparty: String?,
        vpa: String? = null,
        senderId: String? = null,
    ): RuleEntity? = firstMatch(
        rules,
        MatchTargets(
            counterparty = counterparty?.let { TextNormalizer.normalize(it) }?.takeIf { it.isNotBlank() },
            vpa = vpa?.lowercase(),
            sender = senderId?.uppercase(),
        ),
    )

    private fun firstMatch(rules: List<RuleEntity>, targets: MatchTargets): RuleEntity? =
        rules.firstOrNull { candidate ->
            candidate.isTrustworthy() && matches(candidate, targets)
        }

    /**
     * The strings a rule may be tested against.
     *
     * Kept narrow deliberately. Matching against the *whole message body* would look
     * more powerful and behave far worse: a rule for "SWIGGY" would then fire on a
     * message that merely mentioned Swiggy in a promotional footer, and a rule for a
     * person's name would fire on any message containing that word anywhere.
     */
    private fun matchTargets(parsed: ParsedTransaction, senderId: String?): MatchTargets =
        MatchTargets(
            counterparty = parsed.counterpartyRaw
                ?.takeUnless { parsed.counterpartyIsChannelOnly }
                ?.let { TextNormalizer.normalize(it) },
            vpa = parsed.vpa?.lowercase(),
            sender = senderId?.uppercase(),
        )

    private data class MatchTargets(
        val counterparty: String?,
        val vpa: String?,
        val sender: String?,
    )

    /**
     * The minimum length for a CONTAINS rule to match as a substring.
     *
     * Below this, a rule is required to match a whole word instead. Short fragments are
     * where substring matching turns dangerous: a three-letter rule for "BAR" would
     * otherwise fire on "BAROdA", and "OLA" on "chOLA". Six characters is long enough
     * that an accidental hit inside another word is rare, while still letting genuinely
     * useful stems like "SWIGGY" or "ZOMATO" match "SWIGGYINSTAMART".
     */
    private const val MIN_SUBSTRING_LENGTH = 6

    private fun matches(rule: RuleEntity, targets: MatchTargets): Boolean = when (rule.matchType) {
        // A VPA is a globally unique handle, so exact equality is both sufficient and
        // the strongest signal available.
        RuleMatchType.VPA -> targets.vpa != null && targets.vpa == rule.pattern.lowercase()

        RuleMatchType.SENDER -> targets.sender != null && targets.sender == rule.pattern.uppercase()

        RuleMatchType.CONTAINS -> {
            val target = targets.counterparty
            val pattern = rule.pattern.uppercase()
            when {
                target == null || pattern.isEmpty() -> false
                pattern.length >= MIN_SUBSTRING_LENGTH -> target.contains(pattern)
                else -> containsWholeWord(target, pattern)
            }
        }
    }

    /**
     * Whole-word containment on already-normalized text.
     *
     * Both sides have been through [TextNormalizer.normalize], so words are separated
     * by single spaces and nothing else — which is what lets this be a split rather
     * than a regex with word boundaries.
     */
    private fun containsWholeWord(target: String, pattern: String): Boolean {
        val patternWords = pattern.split(' ').filter { it.isNotEmpty() }
        if (patternWords.isEmpty()) return false
        val targetWords = target.split(' ').filter { it.isNotEmpty() }
        if (patternWords.size > targetWords.size) return false

        return (0..targetWords.size - patternWords.size).any { start ->
            patternWords.indices.all { offset -> targetWords[start + offset] == patternWords[offset] }
        }
    }
}
