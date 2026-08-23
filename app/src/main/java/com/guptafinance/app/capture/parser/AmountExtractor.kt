package com.guptafinance.app.capture.parser

import com.guptafinance.app.domain.model.Money

/**
 * Pulls the transaction amount out of a message — and, just as importantly, never
 * pulls out the account balance.
 *
 * This is where the app's central privacy promise is enforced in code rather than
 * in a comment: bank SMS almost always ends with "Avl Bal Rs.42,180.55", and a
 * careless "biggest number" or "last number" approach would both capture and store
 * it. The balance is never returned by any function here, so no caller upstream is
 * even able to persist it.
 *
 * The approach is to **blank out every balance clause before looking for an
 * amount**, rather than finding all the numbers and then trying to decide which one
 * is the balance. Excision is strictly safer: once the balance text is gone, no
 * later rule can accidentally reach it, however the message is shaped. The blanking
 * preserves string length so character offsets stay valid for the other extractors.
 */
object AmountExtractor {

    /** Indian comma grouping, optional paise. `1,49,999.00` and `420.50` both fit. */
    private const val NUMBER = """[0-9][0-9,]*(?:\.[0-9]{1,2})?"""

    /** Currency token, optional in some anchored positions. */
    private const val CURRENCY = """(?:rs\.?|inr|₹)"""

    /** ₹100 crore. Anything larger is a misparse, not a transaction. */
    private const val SANITY_MAX_PAISE = 100_00_00_000_00L

    /**
     * Balance, limit and due clauses, blanked before any amount is sought.
     *
     * The variety here is not hypothetical padding — Indian banks write this figure
     * as "Avl Bal", "AvlBal:Rs", "Avbl bal", "Avl Lmt", "Total Bal:Rs.3120.4CR",
     * "Avlbl Amt", "Remaining balance" and "available limit", frequently with no
     * space after the colon.
     */
    private val balanceClauses: List<Regex> = listOf(
        // Qualifier + noun, e.g. "Avl Bal", "Avbl bal", "Total Bal", "Avl Lmt".
        // \s* rather than \s+ because "AvlBal:Rs2450.60" runs them together.
        Regex(
            """\b(?:avl|avbl|avlbl|available|total|updated|remaining|closing|net|current)\.?\s*""" +
                """(?:credit\s*)?(?:bal(?:ance)?|lmt|limit|amt|amount)\b""" +
                """[^\d\n]{0,30}$CURRENCY?\s*$NUMBER""",
            RegexOption.IGNORE_CASE,
        ),
        // Noun + copula, e.g. "balance is Rs.500", "credit limit: Rs.500".
        Regex(
            """\b(?:bal(?:ance)?|credit\s*limit|limit)\s*(?:is|:)[^\d\n]{0,20}$CURRENCY?\s*$NUMBER""",
            RegexOption.IGNORE_CASE,
        ),
        Regex("""\boutstanding\b[^\d\n]{0,20}$CURRENCY?\s*$NUMBER""", RegexOption.IGNORE_CASE),
        // Axis and Kotak write the closing figure with no qualifier and no copula at
        // all — "Bal INR 12,904.33". It is still a balance and must still be excised,
        // so this form is matched too; the currency token is required here to keep the
        // bare noun from swallowing an unrelated number.
        Regex("""\bbal(?:ance)?\.?\s*[:\-]?\s*$CURRENCY\s*$NUMBER""", RegexOption.IGNORE_CASE),
    )

    /**
     * Amounts introduced by a movement verb — the most trustworthy anchors, because
     * the verb guarantees the number that follows is what moved.
     *
     * The currency token is optional throughout: SBI's UPI alerts read "debited by
     * 420.50" with no "Rs." at all, and HDFC's reversal notices read "transaction of
     * 88.00", so a currency-anchored pattern alone would silently miss both.
     */
    private val verbAnchored: List<Regex> = listOf(
        "debited by", "debited for", "debited with", "debited",
        "credited by", "credited for", "credited with", "credited",
        "debit of", "credit of", "debit by transfer of",
        "withdrawn of", "withdrawal of", "transaction of", "txn of",
        "transfer of", "trf of", "purchase of", "payment of",
        "amount of", "amt of", "loaded with", "deposited in", "deposited",
        "spent on", "spent at", "spent",
        "you have paid", "you paid", "paid",
        "received", "sent", "withdrawn", "deducted",
    ).map { anchor ->
        Regex("""\b${Regex.escape(anchor)}\b\s*\.?\s*$CURRENCY?\s*($NUMBER)""", RegexOption.IGNORE_CASE)
    }

    /**
     * An amount carrying an explicit currency marker before it.
     *
     * Only the prefix form is recognised, and that is deliberate. A suffix pattern
     * ("500 INR") looks harmless but matches the tail of a date: in "debited from
     * a/c XX1234 on 22-08-25 Rs.500" it would read "25" as ₹25 and — being earlier
     * in the string — beat the real amount.
     */
    private val currencyPrefixed =
        Regex("""(?<![A-Za-z])$CURRENCY\s*($NUMBER)""", RegexOption.IGNORE_CASE)

    /** Beyond this a "message" is a data error, not an SMS. */
    private const val MAX_BODY_CHARS = 4000

    /**
     * Returns [body] with every balance / limit / outstanding clause replaced by
     * spaces. Length and therefore all character offsets are preserved, so other
     * extractors can still be run against the original text safely.
     */
    fun maskBalances(body: String): String {
        var masked = body
        for (clause in balanceClauses) {
            masked = clause.replace(masked) { match -> " ".repeat(match.value.length) }
        }
        return masked
    }

    fun containsAmount(body: String): Boolean {
        val masked = maskBalances(body.take(MAX_BODY_CHARS))
        return currencyPrefixed.containsMatchIn(masked) || verbAnchored.any { it.containsMatchIn(masked) }
    }

    /**
     * The transacted amount in paise, or null if none could be isolated.
     *
     * Verb-anchored matches win outright; otherwise the earliest currency-marked
     * number is taken, since banks lead with the event.
     */
    fun extract(body: String): Long? {
        val masked = maskBalances(body.take(MAX_BODY_CHARS))

        for (pattern in verbAnchored) {
            val captured = pattern.find(masked)?.groupValues?.getOrNull(1) ?: continue
            toPaise(captured)?.let { return it }
        }

        return currencyPrefixed.findAll(masked)
            .firstNotNullOfOrNull { toPaise(it.groupValues[1]) }
    }

    private fun toPaise(raw: String): Long? {
        val paise = Money.fromRupeeString(raw.trim().trimEnd(',', '.')) ?: return null
        return if (paise in 1..SANITY_MAX_PAISE) paise else null
    }
}
