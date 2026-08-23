package com.guptafinance.app.capture.parser

/**
 * Extracts the identifying details around an amount: which account, which
 * reference number, and who the money went to or came from.
 *
 * Each pattern is named, and the name travels with the parse result, so a
 * misidentified counterparty months from now can be traced back to the exact rule
 * that produced it instead of being blamed on "the parser".
 */
object FieldExtractors {

    // ---------------------------------------------------------------- account

    /**
     * Masked account or card digits. Banks mask with every combination of X, x, *
     * and dots, vary between one and eight mask characters, and sometimes put the
     * mask in the *middle* (`4xxx5006` on card alerts) — so the mask run is matched
     * loosely and only the trailing digits are kept.
     */
    private val maskedDigits = listOf(
        Regex("""(?:[Xx*]{1,8}|\.{2,4})\s?(\d{3,6})"""),
        Regex("""ending\s+(?:with\s+|in\s+)?(\d{3,6})""", RegexOption.IGNORE_CASE),
        Regex("""(?:a/c|ac|acct|account|card)\s*(?:no\.?|number)?\s*[:\-]?\s*(\d{4,6})""", RegexOption.IGNORE_CASE),
    )

    /**
     * The last four digits of the account referenced, or null.
     *
     * Only the last four are kept even when the message reveals more. Storing the
     * fuller number would make a stolen backup file more damaging for no gain —
     * four digits are enough to route a message to the right account.
     */
    fun accountLast4(body: String): String? =
        maskedDigits.firstNotNullOfOrNull { pattern ->
            pattern.find(body)?.groupValues?.get(1)?.takeLast(4)
        }

    // -------------------------------------------------------------- reference

    /**
     * UPI reference / UTR / RRN. The strongest deduplication key available: when two
     * captures carry the same reference they are the same payment, full stop, with no
     * reliance on timing windows.
     *
     * References are **not** purely numeric, which a digits-only pattern gets wrong.
     * NEFT UTRs look like `N186212345678` and IMPS references like `900BALAAAMI9AAA`.
     * Alphanumerics are therefore accepted, guarded by a minimum digit count so an
     * ordinary capitalised word can't be mistaken for a reference.
     */
    private val referencePatterns = listOf(
        // Axis-style inline narration: UPI/P2A/523456789012/KARAN SHARMA
        Regex("""UPI[/\-](?:P2A|P2M|CR|DR|[A-Z]{2,4})[/\-]([A-Za-z0-9]{6,25})""", RegexOption.IGNORE_CASE),
        Regex("""(?:UPI\s*)?(?:Ref(?:erence)?\s*(?:No\.?|Number|ID)?|RRN|UTR)\s*[:\-#]?\s*([A-Za-z0-9]{6,25})""", RegexOption.IGNORE_CASE),
        Regex("""Refno\s*[:\-#]?\s*([A-Za-z0-9]{6,25})""", RegexOption.IGNORE_CASE),
        Regex("""UPI\s*[:\-]\s*([A-Za-z0-9]{6,25})""", RegexOption.IGNORE_CASE),
        Regex("""(?:Txn|Transaction)\s*(?:ID|No\.?)\s*[:\-#]?\s*([A-Za-z0-9]{6,25})""", RegexOption.IGNORE_CASE),
    )

    /** A reference must carry real digits; four is enough to rule out plain words. */
    private const val MIN_REFERENCE_DIGITS = 4

    fun referenceNumber(body: String): String? =
        referencePatterns.firstNotNullOfOrNull { pattern ->
            pattern.find(body)?.groupValues?.get(1)?.takeIf { candidate ->
                candidate.count { it.isDigit() } >= MIN_REFERENCE_DIGITS
            }
        }

    // -------------------------------------------------------------------- VPA

    /**
     * A UPI virtual payment address.
     *
     * The handle after "@" must not be followed by a dot-and-letter, which is what
     * separates a VPA (`karan@okaxis`, `9876543210@ybl`) from an ordinary email
     * address (`care@hdfcbank.com`) that banks include in their footers. Capturing a
     * support email as a counterparty would create a "person" called HDFC Care.
     *
     * Testing for a dot *and a following letter* rather than a bare dot matters: a VPA
     * very often ends a sentence — "to VPA amazonpay@apl. Avl Bal Rs.42180.55" — and a
     * bare-dot exclusion throws that whole class of message away.
     */
    private val vpaPattern =
        Regex("""([A-Za-z0-9][A-Za-z0-9._\-]{1,49}@[A-Za-z][A-Za-z0-9]{1,20})(?![A-Za-z0-9])(?!\.[A-Za-z0-9])""")

    /**
     * Merchant VPAs are often followed by the registered legal name in brackets:
     * `coffeehouse.pay@pty (Coffee House Pvt Ltd)`. That bracketed name is far more
     * readable than anything derivable from the handle, so it wins when present.
     */
    private val vpaWithLegalName =
        Regex("""[A-Za-z0-9][A-Za-z0-9._\-]{1,49}@[A-Za-z][A-Za-z0-9]{1,20}\s*\(([^)]{3,60})\)""")

    fun vpa(body: String): String? = vpaPattern.find(body)?.groupValues?.get(1)

    // ----------------------------------------------------------- payee cutoff

    /**
     * Where the transaction narration stops and boilerplate begins.
     *
     * Every bank appends an anti-fraud footer, and those footers contain the two
     * things the payee patterns look for: a preposition and a number. Left in place,
     * "Not You? Call 18002586161" yields a counterparty of "18002586161", and
     * "SMS BLOCK 1234 to 5676712" yields "BLOCK". Cutting the tail off first is more
     * reliable than trying to teach every downstream pattern to avoid it.
     */
    private val boilerplateStart = listOf(
        Regex("""\bnot\s+you\b""", RegexOption.IGNORE_CASE),
        Regex("""\bif\s+(?:this\s+is\s+)?not\s+(?:you|done\s+by\s+you)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bnot\s+done\s+by\s+you\b""", RegexOption.IGNORE_CASE),
        Regex("""\bto\s+(?:report|dispute|block)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bsms\s+block\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcall\s+(?:us\s+)?(?:on\s+|at\s+)?1[38]00""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:never|do\s*n[o']?t)\s+share\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcustomer\s+care\b""", RegexOption.IGNORE_CASE),
        Regex("""\bhelpline\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdownload\s+(?:the\s+)?\w*\s*app\b""", RegexOption.IGNORE_CASE),
        Regex("""\bt\s*&\s*c\b""", RegexOption.IGNORE_CASE),
        Regex("""\bhttps?://""", RegexOption.IGNORE_CASE),
    )

    /** [body] truncated at the first boilerplate marker. */
    fun stripBoilerplate(body: String): String {
        val cut = boilerplateStart.mapNotNull { it.find(body)?.range?.first }.minOrNull()
        return if (cut != null && cut > 0) body.take(cut) else body
    }

    // ----------------------------------------------------------- counterparty

    /**
     * Ordered counterparty patterns, most specific first. Order is the whole design:
     * "trf to KARAN SHARMA" must be tried before the generic "to X", because the
     * generic one would otherwise stop at the wrong word.
     */
    private val counterpartyPatterns: List<Pair<String, Regex>> = listOf(
        // The UPI apps lead with the payer and put the verb second: "Karan Sharma sent
        // you ₹500". Anchored to the start of a line — and requiring "you" after the
        // verb — because no bank writes it this way, and unanchored it would happily
        // claim the tail of an ordinary narration.
        "payer-first" to
            Regex("""(?:^|\n)\s*([A-Za-z][A-Za-z .&'\-]{2,40}?)\s+(?:sent|paid|transferred)\s+you\b""", RegexOption.IGNORE_CASE),
        "upi-narration" to
            Regex("""UPI[/\-](?:P2A|P2M|CR|DR)?[/\-]?(?:[A-Za-z0-9]{6,25}[/\-])?([A-Za-z][A-Za-z .&'()\-]{2,40})""", RegexOption.IGNORE_CASE),
        "trf-to" to
            Regex("""(?:trf|transferred|transfer)\s+to\s+([A-Za-z][A-Za-z .&'()\-]{2,40})""", RegexOption.IGNORE_CASE),
        "icici-credited" to
            Regex(""";\s*([A-Za-z][A-Za-z .&'()\-]{2,40}?)\s+credited""", RegexOption.IGNORE_CASE),
        "paid-to" to
            Regex("""paid\s+to\s+([A-Za-z][A-Za-z .&'()\-]{2,40})""", RegexOption.IGNORE_CASE),
        "spent-at" to
            Regex("""(?:spent|swiped|used)\s+(?:on\s+\S+\s+)?at\s+([A-Za-z0-9][A-Za-z0-9 .&'()*_\-]{2,40})""", RegexOption.IGNORE_CASE),
        "at-merchant" to
            Regex("""\bat\s+([A-Za-z][A-Za-z0-9 .&'()*_\-]{2,40})""", RegexOption.IGNORE_CASE),
        "to-name" to
            Regex("""\bto\s+(?:VPA\s+)?([A-Za-z][A-Za-z .&'()\-]{2,40})""", RegexOption.IGNORE_CASE),
        "from-name" to
            Regex("""\bfrom\s+([A-Za-z][A-Za-z .&'()\-]{2,40})""", RegexOption.IGNORE_CASE),
        // "by" introduces a payer — "credited to A/c XX1234 by AMIT VERMA" — but it
        // also introduces the *method*: "is debited by transfer of Rs.15000.00".
        // Without the lookahead that second form yields a payee of "transfer of Rs".
        "by-name" to
            Regex("""\bby\s+(?!transfer\b|trf\b|debit|credit|cash\b|cheque\b|chq\b|neft\b|imps\b|rtgs\b|upi\b|ach\b|self\b)([A-Za-z][A-Za-z .&'()\-]{2,40})""", RegexOption.IGNORE_CASE),
        // Mandate and bill debits name the beneficiary only after "for":
        // "debited from HDFC Bank A/c XX1234 ... for NETFLIX SUBSCRIPTION". Placed
        // last because "for" also introduces plenty of non-names ("for your recharge"),
        // which [notNamePatterns] rejects.
        "for-name" to
            Regex("""\bfor\s+([A-Za-z][A-Za-z .&'()\-]{2,40})""", RegexOption.IGNORE_CASE),
    )

    /**
     * A sentence or clause break ends a name.
     *
     * Bank narrations put the payee immediately before a full stop and then keep
     * talking: "at BOOKMYSHOW. Available Credit Limit is INR 88,101.00" and "by AMIT
     * VERMA. -SBI". A punctuation mark followed by whitespace is the reliable signal,
     * and requiring the whitespace is what leaves initials like "PRIYA N." intact.
     */
    private val clauseBreak = Regex("""[.;:,]\s|\s[-–]\s""")

    /**
     * Words that end a counterparty name. Bank narrations run the name straight into
     * the rest of the sentence — "to KARAN SHARMA on 22-08-25 Avl Bal" — so without
     * truncation the "name" swallows half the message.
     */
    private val nameTerminators = listOf(
        " on ", " avl", " bal", " ref", " upi", " info", " not you", " if not",
        " call ", " sms ", " dispute", " your ", " a/c", " ac ", " acct",
        " toll", " visit", " thank", " via ", " for ", " and ", " dated",
        " with ", " towards", " credited", " debited", " has been", " is ",
    )

    /**
     * Junk that some narrations leave where a name should be. "VPA", a bare bank code
     * or the literal word "account" are not people, and admitting them would pollute
     * the People list with entries no one can act on.
     */
    private val notNames = setOf(
        "VPA", "UPI", "IMPS", "NEFT", "RTGS", "POS", "ATM", "ACCOUNT", "AC",
        "BANK", "SELF", "OTHERS", "PAYMENT", "TRANSFER", "CREDIT", "DEBIT",
        "PAYTM", "SBI", "HDFC", "ICICI", "AXIS", "KOTAK", "YOUR ACCOUNT",
        "AVAILABLE", "AVL BAL", "CALL", "DISPUTE", "BLOCK", "HELPLINE",
        "CUSTOMER CARE", "NOT YOU", "INFO", "REF", "THANK YOU", "REGARDS",
        "LINKED ACCOUNT", "MERCHANT", "BENEFICIARY", "THE ACCOUNT",
        // SBI's IMPS narration reads "a/c linked to mobile 9XXXXXX210 credited", where
        // the generic "to X" rule stops at the first digit and offers up "mobile".
        "MOBILE", "MOB", "PHONE", "NUMBER", "NO", "MOBILE NO", "PHONE NO",
    )

    /**
     * Shapes that are never the other party, however plausible they look as names.
     *
     * These are matched against the normalised (upper-cased, punctuation-stripped)
     * candidate, and they exist because the generic "to X" / "from X" patterns
     * otherwise happily return the user's *own* account as the counterparty — which
     * would put "your ICICI Bank Credit Card" in the People list and make every
     * card-bill payment look like a transfer to a stranger.
     */
    private val notNamePatterns = listOf(
        // In a bank's own message "your ..." always denotes the user's own instrument:
        // "credited to your ICICI Bank Credit Card XX4005".
        Regex("""^(?:YOUR|MY|OUR)\b"""),
        // The sending institution named as the source of its own alert: "debited from
        // HDFC Bank A/c XX1234". The optional trailing short token is deliberate — the
        // capture class excludes "/", so "A/c" is left behind as a stray "A".
        Regex(
            """^(?:HDFC|SBI|ICICI|AXIS|KOTAK|PNB|BOB|BARODA|CANARA|UNION|IDBI|IDFC|YES|""" +
                """INDUSIND|FEDERAL|RBL|BANDHAN|CITI|HSBC|DBS|AU|PAYTM|PHONEPE|GPAY|AMAZON)""" +
                """(?:\s+BANK)?(?:\s+[A-Z]{1,3})?$""",
        ),
        // An instrument word with nothing identifying attached to it.
        Regex("""^(?:THE\s+)?(?:BANK|ACCOUNT|AC|A\s*C|CARD|CREDIT\s+CARD|DEBIT\s+CARD|WALLET|UPI\s+ID|VPA)$"""),
    )

    /**
     * The channel a payment travelled over, used as a last-resort label.
     *
     * When no name can be found, showing "UPI payment" beats showing nothing: the
     * review card stays readable and the amount is still correct. [isChannelOnly]
     * marks it so the suggestion engine never turns it into a Person — a contact
     * named "ATM withdrawal" would be worse than no contact at all.
     */
    private val channelHints = listOf(
        Regex("""\bATM\b""") to "ATM withdrawal",
        Regex("""\bPOS\b""") to "Card purchase",
        // Ahead of the payment rails: when a message says "salary" or "wallet", that
        // fact is more use on a review card than the rail the money travelled over.
        // A salary credit arriving over NEFT is a salary first and NEFT second.
        Regex("""\bsalary\b""", RegexOption.IGNORE_CASE) to "Salary credit",
        Regex("""\bwallet\b""", RegexOption.IGNORE_CASE) to "Wallet",
        Regex("""\bUPI\b""", RegexOption.IGNORE_CASE) to "UPI payment",
        Regex("""\bIMPS\b""", RegexOption.IGNORE_CASE) to "IMPS transfer",
        Regex("""\bNEFT\b""", RegexOption.IGNORE_CASE) to "NEFT transfer",
        Regex("""\bRTGS\b""", RegexOption.IGNORE_CASE) to "RTGS transfer",
        Regex("""\bACH\b""", RegexOption.IGNORE_CASE) to "Auto-debit",
        Regex("""\b(?:autopay|e-?mandate|standing\s+instruction|si\b)""", RegexOption.IGNORE_CASE) to "Auto-debit",
        Regex("""\bcheque|chq\b""", RegexOption.IGNORE_CASE) to "Cheque",
    )

    /**
     * The counterparty, the name of the pattern that found it, and whether it names a
     * real party or merely the channel used.
     */
    data class Counterparty(
        val name: String,
        val viaPattern: String,
        val isChannelOnly: Boolean = false,
    )

    /**
     * The labels [counterparty] falls back to when no name could be found.
     *
     * Exposed through [isChannelLabel] so code holding a stored transaction — which keeps
     * the label but not the flag that marked it as a fallback — can still tell "UPI payment"
     * from a merchant genuinely called that. Without it, confirming such a row would learn
     * "UPI payment means groceries" and then file every UPI payment as groceries.
     */
    private val channelLabels: Set<String> = channelHints.map { (_, label) -> label }.toSet()

    fun isChannelLabel(name: String?): Boolean =
        name != null && channelLabels.contains(name.trim())

    fun counterparty(body: String): Counterparty? {
        val text = stripBoilerplate(body)

        // A merchant's registered legal name in brackets after its VPA is the most
        // human-readable identifier available, so it outranks everything else.
        vpaWithLegalName.find(text)?.groupValues?.get(1)?.let { legal ->
            val cleaned = TextNormalizer.cleanCounterparty(legal)
            if (isUsableName(cleaned)) return Counterparty(cleaned, "vpa-legal-name")
        }

        // Otherwise a VPA is still the most reliable identifier there is, so it is
        // preferred over any free-text name, and its readable part becomes the label.
        vpa(text)?.let { handle ->
            TextNormalizer.nameFromVpa(handle)?.let { derived ->
                if (isUsableName(derived)) return Counterparty(derived, "vpa")
            }
        }

        for ((patternName, pattern) in counterpartyPatterns) {
            val raw = pattern.find(text)?.groupValues?.getOrNull(1) ?: continue
            val trimmed = truncateAtTerminator(raw)
            val cleaned = TextNormalizer.cleanCounterparty(trimmed)
            if (isUsableName(cleaned)) return Counterparty(cleaned, patternName)
        }

        return channelHints.firstOrNull { (pattern, _) -> pattern.containsMatchIn(text) }
            ?.let { (_, label) -> Counterparty(label, "channel", isChannelOnly = true) }
    }

    private fun truncateAtTerminator(raw: String): String {
        // The clause break is applied first: it is unambiguous, and cutting there
        // shrinks the text the word list has to reason about.
        val untilBreak = clauseBreak.find(raw)?.range?.first?.let { raw.take(it) } ?: raw

        // A leading space is prepended so terminators written with a leading space
        // (" on ") can match a name's very first word boundary. Because of that the
        // index found in the padded string is exactly the cut length in `untilBreak`.
        val padded = " $untilBreak".lowercase()
        var cutAt = untilBreak.length
        for (terminator in nameTerminators) {
            val index = padded.indexOf(terminator)
            if (index > 0) cutAt = minOf(cutAt, index)
        }
        return untilBreak.take(cutAt).trim()
    }

    private fun isUsableName(candidate: String): Boolean {
        val normalized = TextNormalizer.normalize(candidate)
        if (normalized.length < 3) return false
        if (normalized in notNames) return false
        if (notNamePatterns.any { it.containsMatchIn(normalized) }) return false
        // Must contain at least one run of two letters; "X 1234" is a mask, not a name.
        return Regex("[A-Z]{2}").containsMatchIn(normalized)
    }

    // ------------------------------------------------------------------- card

    private val cardMarkers = listOf(
        "credit card", "creditcard", "cc no", "card ending", "card xx", "card x",
        "debit card", "your card",
    )

    /**
     * Whether this looks like a card alert rather than an account debit. Only used as
     * a hint for routing to the right account; the user can always correct it.
     */
    fun isCardTransaction(body: String): Boolean {
        val lower = body.lowercase()
        return cardMarkers.any { lower.contains(it) }
    }
}
