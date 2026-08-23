package com.guptafinance.app.capture.parser

import com.guptafinance.app.domain.model.Direction

/** What kind of money movement a message describes. */
enum class MovementKind {
    DEBIT,
    CREDIT,

    /**
     * Paying your credit-card bill. Neither spending nor income: the individual
     * swipes were already recorded as expenses, so booking the bill payment too
     * would count every card cycle twice.
     */
    CARD_BILL_PAYMENT,

    /** Wallet top-ups and moves between your own accounts. Nets to zero. */
    SELF_TRANSFER,

    /** A previously-recorded debit came back. Booked as an inflow so the pair nets out. */
    REVERSAL,
    ;

    val direction: Direction
        get() = when (this) {
            DEBIT -> Direction.OUT
            CREDIT, REVERSAL -> Direction.IN
            CARD_BILL_PAYMENT, SELF_TRANSFER -> Direction.NEUTRAL
        }
}

/** The outcome of classifying a message, before any amount is extracted. */
sealed interface MessageClass {

    data class Movement(val kind: MovementKind) : MessageClass

    /** Confidently not a transaction: OTP, promo, reminder, failure, digest. */
    data class NotFinancial(val reason: String) : MessageClass

    /** Financial-looking but no rule fits. Surfaced for review, never guessed. */
    data object Unclear : MessageClass
}

/**
 * Decides what a message *is* before anything tries to read money out of it.
 *
 * Every message lands in exactly one class and nothing is dropped silently — an
 * unclassifiable one becomes [MessageClass.Unclear] and shows up in Settings, so a
 * bank changing its wording surfaces as a visible gap instead of months of quietly
 * missing transactions.
 *
 * Order of the checks below is itself the safety mechanism, and it is not arbitrary:
 * a reminder for a future debit reads exactly like a completed debit apart from the
 * tense, and a card-bill payment reads exactly like income. Each of those has to be
 * ruled out *before* the generic debit/credit test runs.
 *
 * Matching is by word-bounded regex rather than `contains`, throughout. Substring
 * matching on financial text is a known trap: "debit" matches inside "debit card",
 * and a category keyword like "bar" matches inside "bankofBARoda".
 */
object MessageClassifier {

    // ------------------------------------------------------------------- OTPs

    /**
     * OTP detection is bound to an actual code, never to the bare word.
     *
     * This matters more than it looks: genuine ICICI credit-card transaction alerts
     * end with "Never share your OTP or card details with anyone". Rejecting on the
     * word "OTP" alone would throw away every real card transaction from that bank
     * while looking, in testing, like a well-behaved filter.
     */
    private val otpPatterns = listOf(
        Regex("""\b\d{3,8}\s+is\s+(?:the\s+|your\s+|an?\s+)?(?:otp|o\.t\.p|one[- ]?time\s*(?:password|pin)|verification\s*code|passcode)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:otp|o\.t\.p|one[- ]?time\s*(?:password|pin)|verification\s*code|passcode)\b[^\n]{0,80}?(?:\bis\b|:)\s*\d{3,8}\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:use|enter)\s+(?:otp|code|passcode)\s*:?\s*\d{3,8}\b""", RegexOption.IGNORE_CASE),
    )

    // --------------------------------------------------------- collect requests

    private val requestPatterns = listOf(
        Regex("""\b(?:has|have)\s+requested\b""", RegexOption.IGNORE_CASE),
        Regex("""\bis\s+requesting\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:collect|payment)\s+request\b""", RegexOption.IGNORE_CASE),
        Regex("""\brequested\s+(?:money|rs|inr|₹)""", RegexOption.IGNORE_CASE),
        Regex("""\bapprove\s+the\s+request\b""", RegexOption.IGNORE_CASE),
    )

    // ----------------------------------------------------------- failed / void

    private val failurePatterns = listOf(
        Regex("""\b(?:has|have)\s+failed\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:transaction|payment|txn|transfer)\s+(?:has\s+)?failed\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:was|is|has\s+been)\s+declined\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdeclined\s+due\s+to\b""", RegexOption.IGNORE_CASE),
        Regex("""\bunsuccessful\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcould\s+not\s+be\s+(?:processed|completed)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bno\s+amount\s+has\s+been\s+debited\b""", RegexOption.IGNORE_CASE),
        Regex("""\breturned\s+unpaid\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdishonou?red\b""", RegexOption.IGNORE_CASE),
        Regex("""\bbounced\b""", RegexOption.IGNORE_CASE),
        Regex("""\binsufficient\s+(?:balance|funds)\b""", RegexOption.IGNORE_CASE),
    )

    // --------------------------------------------- spend digests and statements

    /**
     * Monthly summaries are the nastiest false positive of all: "You spent
     * Rs.24,500 this month" contains a real movement verb *and* a real amount, and
     * booking it would add a phantom expense the size of the whole month.
     */
    private val digestPatterns = listOf(
        Regex("""\bspent\b[^\n]{0,80}\bthis\s+(?:month|week|year)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bspend(?:ing)?\s+(?:analysis|summary|report|insights|trend)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bin\s+the\s+(?:last|past)\s+\d+\s+days\b""", RegexOption.IGNORE_CASE),
        Regex("""\bmonthly\s+(?:summary|statement|report)\b""", RegexOption.IGNORE_CASE),
    )

    private val statementPatterns = listOf(
        Regex("""\bstatement\s+(?:is|has been|for)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:minimum|min)\s+(?:amount|amt)\s+due\b""", RegexOption.IGNORE_CASE),
        Regex("""\btotal\s+amount\s+due\b""", RegexOption.IGNORE_CASE),
        Regex("""\blimit\s+is\s+now\b""", RegexOption.IGNORE_CASE),
        Regex("""\blimit\s+(?:has\s+been\s+)?(?:increased|enhanced)\b""", RegexOption.IGNORE_CASE),
        Regex("""\breward\s+points\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpoints\s+worth\b""", RegexOption.IGNORE_CASE),
        // Confirmations from a fund house or broker. The bank sends its own debit
        // SMS for the same money, so accepting both would double-count the SIP.
        Regex("""\bunits\s+(?:allotted|allocated)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bfolio\s+(?:no|number)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bmatur(?:es|ed|ity)\s+(?:on|date)\b""", RegexOption.IGNORE_CASE),
    )

    // ------------------------------------------------------------- promotions

    /**
     * Advertising that can never be a transaction, whatever else it contains.
     * Kept narrow on purpose: see [softPromoPatterns] for the rest.
     */
    private val hardPromoPatterns = listOf(
        Regex("""\bpre[\s-]?approved\b""", RegexOption.IGNORE_CASE),
        Regex("""\byou\s+(?:have|'ve)\s+won\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcongratulations\b""", RegexOption.IGNORE_CASE),
        Regex("""\blucky\s+draw\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:apply|shop|buy|claim|order)\s+now\b""", RegexOption.IGNORE_CASE),
        Regex("""\bclick\s+here\b""", RegexOption.IGNORE_CASE),
        Regex("""\blimited\s+(?:time|period)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:loan|credit\s+card)\s+offer\b""", RegexOption.IGNORE_CASE),
        Regex("""\binstant\s+loan\b""", RegexOption.IGNORE_CASE),
        Regex("""\bawaits\s+you\b""", RegexOption.IGNORE_CASE),
        Regex("""\bzero\s+processing\s+fee\b""", RegexOption.IGNORE_CASE),
        Regex("""\brefer\s+(?:and|&)\s+earn\b""", RegexOption.IGNORE_CASE),
        Regex("""\bbit\.ly|tinyurl|\bt\.co/""", RegexOption.IGNORE_CASE),
    )

    /**
     * Advertising language that also occurs inside genuine alerts, so it only
     * rejects when no movement verb is present anywhere in the message.
     *
     * "Rs.500 off" is a promotion; "AutoPay Success ... TnC apply" is a real debit
     * that carries the same tokens. Treating these as hard rejects loses real
     * transactions; ignoring them entirely lets loan adverts through as income.
     */
    private val softPromoPatterns = listOf(
        Regex("""\bcashback\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:coupon|voucher|discount)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:flat|upto|up\s+to|at\s+just|starting\s+at|as\s+low\s+as)\s+(?:rs\.?|inr|₹)""", RegexOption.IGNORE_CASE),
        Regex("""(?:rs\.?|inr|₹)\s*[\d,]+(?:\.\d{1,2})?\s*off\b""", RegexOption.IGNORE_CASE),
        Regex("""\bt\s*&\s*c\s+apply\b""", RegexOption.IGNORE_CASE),
        Regex("""\bterms\s+and\s+conditions\s+apply\b""", RegexOption.IGNORE_CASE),
        Regex("""\bhurry\b""", RegexOption.IGNORE_CASE),
    )

    // -------------------------------------------------------------- not yet due

    /**
     * Future tense and reminders. The single highest-value check in this file:
     * "Rs.649.00 will be debited towards NETFLIX on 07-07-26" is identical to a
     * real debit apart from two words, and e-mandate pre-notices arrive for every
     * subscription every month.
     */
    private val upcomingPatterns = listOf(
        Regex("""\b(?:will|would|shall)\s+be\s+(?:debited|deducted|auto[\s-]?debited|charged|credited|paid)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:will|would|shall)\s+(?:be\s+)?(?:auto[\s-]?debit|debit|deduct)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bis\s+due\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdue\s+(?:on|by|date)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bscheduled\s+(?:for|on)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:kindly|please|pls)\s+pay\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpay\s+(?:min\s+amt|by)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bmaintain\s+sufficient\s+balance\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:gentle\s+reminder|overdue)\b""", RegexOption.IGNORE_CASE),
    )

    // ---------------------------------------------------- refunds and reversals

    private val reversalPatterns = listOf(
        Regex("""\b(?:has\s+been|was|is)\s+revers(?:ed|al)\b""", RegexOption.IGNORE_CASE),
        Regex("""\brevers(?:ed|al)\b""", RegexOption.IGNORE_CASE),
    )

    private val refundPatterns = listOf(
        Regex("""\brefund(?:ed|\s+of)?\b""", RegexOption.IGNORE_CASE),
    )

    // ------------------------------------------------------ card bill payments

    /**
     * A payment *to* a credit card. Phrased as a credit ("was credited to your
     * card"), which makes it look like income to any naive direction test — and
     * accepting it as income inflates the month's earnings by a whole card bill.
     */
    private val cardBillPatterns = listOf(
        Regex("""\bpayment\b[^\n]{0,60}\b(?:credited|received)\b[^\n]{0,40}\b(?:card|credit\s+card)\b""", RegexOption.IGNORE_CASE),
        // The bank's own name sits between "your" and "card" in the real message:
        // "credited to your ICICI Bank Credit Card XX4005". The gap is restricted to
        // whole words so it cannot stretch across "your a/c XX1234 ... by debit card"
        // and misfile a genuine account credit as a bill payment.
        Regex("""\bcredited\s+to\s+(?:your\s+)?(?:[A-Za-z]+\s+){0,4}?(?:credit\s+)?card\b""", RegexOption.IGNORE_CASE),
        Regex("""\breceived\s+towards\s+(?:your\s+)?(?:[A-Za-z]+\s+){0,4}?(?:credit\s+)?card\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcard\s+(?:bill\s+)?payment\s+(?:of|received)\b""", RegexOption.IGNORE_CASE),
    )

    private val selfTransferPatterns = listOf(
        Regex("""\bwallet\b[^\n]{0,40}\bloaded\b""", RegexOption.IGNORE_CASE),
        Regex("""\bloaded\s+with\b""", RegexOption.IGNORE_CASE),
        // The wallet's brand name sits between "your" and "wallet" in the real
        // notification: "₹1,000 added to your Paytm Wallet". Without the gap this fell
        // through to the generic "added to your" credit rule and a top-up — moving your
        // own money from bank to wallet — was booked as income.
        Regex("""\b(?:added|credited|loaded)\s+to\s+(?:your\s+)?(?:[A-Za-z]+\s+){0,3}?wallet\b""", RegexOption.IGNORE_CASE),
        Regex("""\bwallet\s+top[\s-]?up\b""", RegexOption.IGNORE_CASE),
        Regex("""\bself[\s-]?transfer\b""", RegexOption.IGNORE_CASE),
    )

    // ------------------------------------------------------------- direction

    /**
     * Debit verbs.
     *
     * `Sent Rs.` deserves special mention. HDFC's highest-volume UPI alert is a
     * subject-less multi-line block that opens with exactly that and never uses the
     * word "debited" anywhere — in one published real-world corpus it was 45% of all
     * messages and 100% missed by hand-guessed patterns. Anything written from
     * intuition alone misses nearly half of HDFC.
     */
    private val debitPatterns = listOf(
        Regex("""\bdebited\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdebit\s+(?:of|by\s+transfer)\b""", RegexOption.IGNORE_CASE),
        // Axis opens its account alerts with the bare noun and no verb at all:
        // "Debit INR 500.00 A/c no. XX8821". Requiring a currency token immediately
        // after keeps this away from "Debit Card XX1234", which is not a movement.
        Regex("""\bdebit\b\s*(?:rs\.?|inr|₹)""", RegexOption.IGNORE_CASE),
        Regex("""\bdr\.?\s+from\b""", RegexOption.IGNORE_CASE),
        // HDFC's "Sent Rs.765.00", and the UPI apps' notification titles, which carry
        // the verb and the amount and nothing else: "Paid ₹120", "Sent ₹500".
        //
        // The currency must follow the verb directly, and that is what keeps this off
        // the inbound form: in "Karan paid you ₹500" the word "you" sits between them,
        // so this cannot fire and the credit rule below correctly claims it.
        Regex("""\b(?:sent|paid)\s*(?:rs\.?|inr|₹)""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:sent|paid|transferred|trf)\s+to\b""", RegexOption.IGNORE_CASE),
        Regex("""\byou\s+(?:paid|sent|have\s+paid)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bspent\b""", RegexOption.IGNORE_CASE),
        Regex("""\bwithdrawn\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdeducted\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpurchase\s+of\b""", RegexOption.IGNORE_CASE),
        Regex("""\btransferred\s+from\s+a/c\b""", RegexOption.IGNORE_CASE),
        Regex("""\bhas\s+been\s+done\s+successfully\b""", RegexOption.IGNORE_CASE),
        Regex("""\bautopay\b[^\n]{0,40}\bsuccess\b""", RegexOption.IGNORE_CASE),
        // Merchant autopay confirmations phrase your outgoing payment as one they
        // received: "Payment of Rs.73.76 has been received ... JioAutoPay".
        Regex("""\bpayment\s+of\b[^\n]{0,50}\bhas\s+been\s+received\b""", RegexOption.IGNORE_CASE),
        Regex("""\bamt\s+deducted\b""", RegexOption.IGNORE_CASE),
        // The UPI apps slip an adverb between the verb and the preposition — "Money
        // sent successfully to Karan Sharma" — which the adjacent "sent to" form above
        // cannot see. Held to a single known adverb so it stays an outbound phrasing.
        Regex("""\b(?:sent|paid|transferred)\s+(?:successfully|out)\s+to\b""", RegexOption.IGNORE_CASE),
        // ICICI's credit-card alert never says "debited": "Transaction of INR 899.00
        // done on ICICI Bank Credit Card 4xxx5006 at BOOKMYSHOW". Anchored to the
        // word "card" so it cannot claim a generic "transaction of" sentence.
        Regex("""\b(?:transaction|txn)\s+of\b[^\n]{0,60}\b(?:done|made)\s+on\b[^\n]{0,40}\bcard\b""", RegexOption.IGNORE_CASE),
    )

    private val creditPatterns = listOf(
        Regex("""\bcredited\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcredit\s+alert\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcredit\s+of\b""", RegexOption.IGNORE_CASE),
        // Mirror of the bare-noun debit above; Axis writes inbound the same way.
        // "Credit Limit is INR 88,101" cannot match: the currency must follow directly.
        Regex("""\bcredit\b\s*(?:rs\.?|inr|₹)""", RegexOption.IGNORE_CASE),
        Regex("""\bcr\.?\s+to\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdeposited\s+in\b""", RegexOption.IGNORE_CASE),
        Regex("""\breceived\s+from\b""", RegexOption.IGNORE_CASE),
        // Kotak leads with the verb and the amount: "Received Rs.2,000.00 in your AC".
        // The currency requirement keeps this off "Payment of Rs.73.76 has been
        // received", which is an *outgoing* autopay debit phrased from the payee's side.
        Regex("""\breceived\s*(?:rs\.?|inr|₹)""", RegexOption.IGNORE_CASE),
        Regex("""\byou\s+received\b""", RegexOption.IGNORE_CASE),
        // PhonePe and Google Pay narrate an inbound payment from the payer's side:
        // "Karan Sharma sent you ₹500". Requiring "you" straight after the verb is
        // what keeps this off "Sent Rs.500 to Karan", which is the outbound form of
        // the same word and must stay a debit.
        Regex("""\b(?:sent|paid)\s+you\b""", RegexOption.IGNORE_CASE),
        Regex("""\badded\s+to\s+your\b""", RegexOption.IGNORE_CASE),
    )

    /**
     * Classify [body]. Never throws; an unrecognised message becomes [MessageClass.Unclear].
     */
    fun classify(body: String): MessageClass {
        if (body.isBlank()) return MessageClass.NotFinancial("empty")

        otpPatterns.firstMatch(body)?.let { return MessageClass.NotFinancial("OTP") }
        requestPatterns.firstMatch(body)?.let { return MessageClass.NotFinancial("collect request") }
        failurePatterns.firstMatch(body)?.let { return MessageClass.NotFinancial("failed transaction") }
        digestPatterns.firstMatch(body)?.let { return MessageClass.NotFinancial("spend digest") }
        statementPatterns.firstMatch(body)?.let { return MessageClass.NotFinancial("statement") }
        hardPromoPatterns.firstMatch(body)?.let { return MessageClass.NotFinancial("promotion") }

        val hasMovementVerb = debitPatterns.any { it.containsMatchIn(body) } ||
            creditPatterns.any { it.containsMatchIn(body) }

        if (!hasMovementVerb && softPromoPatterns.any { it.containsMatchIn(body) }) {
            return MessageClass.NotFinancial("promotion")
        }

        // Tense check sits after the promo checks but before every direction test,
        // because a pre-notice is grammatically a debit in all other respects.
        upcomingPatterns.firstMatch(body)?.let { return MessageClass.NotFinancial("not yet due") }

        if (!AmountExtractor.containsAmount(body)) {
            val reason = if (balanceEnquiry.containsMatchIn(body)) "balance enquiry" else "no rupee amount"
            return MessageClass.NotFinancial(reason)
        }

        // A refund credited to a card is genuine income; a bill payment credited to
        // the same card is not. Refund wins, so this must precede the card check.
        if (refundPatterns.any { it.containsMatchIn(body) }) {
            return MessageClass.Movement(MovementKind.CREDIT)
        }
        if (reversalPatterns.any { it.containsMatchIn(body) }) {
            return MessageClass.Movement(MovementKind.REVERSAL)
        }
        if (cardBillPatterns.any { it.containsMatchIn(body) }) {
            return MessageClass.Movement(MovementKind.CARD_BILL_PAYMENT)
        }
        if (selfTransferPatterns.any { it.containsMatchIn(body) }) {
            return MessageClass.Movement(MovementKind.SELF_TRANSFER)
        }

        val debitAt = debitPatterns.earliestIndex(body)
        val creditAt = creditPatterns.earliestIndex(body)

        return when {
            debitAt == null && creditAt == null -> MessageClass.Unclear
            creditAt == null -> MessageClass.Movement(MovementKind.DEBIT)
            debitAt == null -> MessageClass.Movement(MovementKind.CREDIT)
            // Both fire in "Rs.100 debited from a/c XX1234 and credited to
            // swiggy@ybl", which is one debit described from both ends. Ties and
            // ambiguity resolve to DEBIT: under-reporting income is a mild error,
            // while missing a spend is the exact failure this app exists to prevent.
            else -> if (debitAt <= creditAt) {
                MessageClass.Movement(MovementKind.DEBIT)
            } else {
                MessageClass.Movement(MovementKind.CREDIT)
            }
        }
    }

    private val balanceEnquiry =
        Regex("""\b(?:bal(?:ance)?|avl\s*bal|avbl\s*bal)\b[^\n]{0,20}\b(?:is|as\s+on)\b""", RegexOption.IGNORE_CASE)

    private fun List<Regex>.firstMatch(body: String): Regex? = firstOrNull { it.containsMatchIn(body) }

    private fun List<Regex>.earliestIndex(body: String): Int? =
        mapNotNull { it.find(body)?.range?.first }.minOrNull()
}
