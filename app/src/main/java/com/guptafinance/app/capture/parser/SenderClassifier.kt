package com.guptafinance.app.capture.parser

/**
 * How much weight the sender's identity lends to a message.
 *
 * Trust is used to set *confidence*, never to discard. A message from an unknown
 * short code that clearly reads as a debit is still captured — it just arrives in
 * the Inbox flagged for a closer look. Discarding on sender alone would silently
 * lose every bank that changes its header, and the user would never know why.
 */
enum class SenderTrust {
    /** No sender at all (a notification, or a manual entry). */
    ABSENT,

    /** A personal mobile number, or a short code nobody recognises. */
    UNTRUSTED,

    /** A registered header that isn't a bank: a wallet, broker or merchant. */
    COMMERCIAL,

    /** A known bank or card issuer header. */
    BANK,
}

/**
 * What could be established about who sent a message.
 *
 * @param raw the sender string exactly as the OS reported it
 * @param header the registered entity part, with the telecom operator prefix and
 *   the category suffix stripped — `"VM-HDFCBK-S"` yields `"HDFCBK"`
 * @param bankKey which bank family the header belongs to, if any
 * @param isPromotionalHeader true when the DLT category suffix is `P`, which the
 *   sender itself declared as marketing
 */
data class SenderIdentity(
    val raw: String,
    val header: String?,
    val trust: SenderTrust,
    val bankKey: String?,
    val isPromotionalHeader: Boolean,
)

/**
 * Reads Indian SMS sender IDs.
 *
 * Since TRAI's DLT regime, a commercial sender arrives as `XX-HEADER` or
 * `XX-HEADER-C`: a two-letter telecom operator prefix, the entity's registered
 * header, and an optional category letter. The prefix belongs to whichever operator
 * happened to carry the message and says nothing about who sent it — `VM-HDFCBK` and
 * `AD-HDFCBK` are the same bank — so it is stripped before anything is matched.
 *
 * Two traps this deliberately avoids:
 *
 * 1. **Matching the operator prefix.** `AX-` is an operator code, not Axis Bank.
 *    Only the header is ever looked up.
 * 2. **Prefix-matching bank families.** `header.startsWith("SBI")` looks convenient
 *    and would also claim `SBIOFFERS` or any aggregator that registers an
 *    SBI-flavoured header. Every entry here is matched against the *whole* header.
 */
object SenderClassifier {

    /** `VM-HDFCBK-S` — operator prefix, header, optional category letter. */
    private val dltFormat = Regex("""^([A-Z]{2})[-.]([A-Z0-9]{2,9})(?:[-.]([STPGA]))?$""")

    /** Pre-DLT and some current senders arrive as a bare header: `HDFCBK`. */
    private val bareHeader = Regex("""^[A-Z][A-Z0-9]{2,9}$""")

    /**
     * Bank and card-issuer headers, keyed by the family the app shows to the user.
     *
     * The variants per bank are not padding: SBI alone sends from at least six
     * distinct headers depending on whether the message concerns internet banking,
     * UPI, a card or an ATM, and treating any single one as "the" SBI header would
     * lose the rest.
     */
    private val bankHeaders: Map<String, String> = buildHeaderMap(
        "HDFC" to listOf("HDFCBK", "HDFCBN", "HDFCB", "HDFCBANK", "HDFCPB"),
        "SBI" to listOf("SBIINB", "SBIUPI", "SBICRD", "SBIPSG", "SBIBNK", "SBICARD", "ATMSBI", "CBSSBI", "SBI"),
        "ICICI" to listOf("ICICIB", "ICICIT", "ICICIBK", "ICICIBANK", "ICICIPB"),
        "AXIS" to listOf("AXISBK", "AXISBANK", "AXISB", "AXISNB"),
        "KOTAK" to listOf("KOTAKB", "KOTAK", "KMBANK", "KMBL", "KOTAKBANK"),
        "BOB" to listOf("BOBTXN", "BOBSMS", "BOBIND", "BANKOB"),
        "PNB" to listOf("PNBSMS", "PNBBNK", "PUNBNK"),
        "CANARA" to listOf("CANBNK", "CANARA", "CANBK"),
        "UNION" to listOf("UNIONB", "UNIONBK", "UBININ"),
        "IDFC" to listOf("IDFCFB", "IDFCBK", "IDFCFIRST"),
        "YES" to listOf("YESBNK", "YESBK"),
        "INDUSIND" to listOf("INDUSB", "INDUSIND"),
        "RBL" to listOf("RBLBNK", "RBLBANK"),
        "AU" to listOf("AUBANK", "AUSFBL"),
        "FEDERAL" to listOf("FEDBNK", "FEDERAL"),
        "CENTRAL" to listOf("CENTBK", "CBIIND"),
        "IOB" to listOf("IOBCHN", "IOBANK"),
        "UCO" to listOf("UCOBNK", "UCOBK"),
        "IDBI" to listOf("IDBIBK", "IDBIBANK"),
        "INDIAN" to listOf("INDBNK", "INDIANBK"),
        "BOI" to listOf("BOIIND", "BOIBNK"),
        "PAYTM_BANK" to listOf("PAYTMB", "PYTMPB"),
        "AIRTEL_BANK" to listOf("AIRBNK", "AIRTELB"),
        "AMEX" to listOf("AMEXIN", "AMEX"),
        "SC" to listOf("SCBANK", "STANCH"),
        "CITI" to listOf("CITIBK", "CITIIN"),
        "HSBC" to listOf("HSBCIN", "HSBCBK"),
        "DBS" to listOf("DBSBNK", "DBSBANK"),
    )

    /**
     * Non-bank senders whose messages still routinely describe real money movement —
     * wallets, brokers and neobanks. Classified separately so a wallet top-up isn't
     * mistaken for a bank debit, but still captured.
     */
    private val commercialHeaders: Set<String> = setOf(
        "PAYTM", "PYTMPB", "PHONPE", "PHONEPE", "GPAY", "GOOGLE", "MOBIKW", "FREECH",
        "AMZNPY", "AMAZON", "SLICEI", "CREDCL", "JUPITR", "FICOIN", "NIYOIN",
        "ZERODH", "GROWWW", "UPSTOX", "ANGELB", "INDMNY", "KUVERA", "ETMONY",
        "SMALLC", "COINDC", "WAZIRX", "BSESTR", "CAMSMF", "KFINTC", "NSDL", "CDSLIN",
        "LICIND", "HDFCLI", "ICICPR", "MAXLIF", "TATAAI", "BAJAJF", "BAJFIN",
        "RAZORP", "CCAVEN", "BILLDK", "JIOPAY", "SWIGGY", "ZOMATO", "OLACAB", "UBERIN",
    )

    private fun buildHeaderMap(vararg families: Pair<String, List<String>>): Map<String, String> {
        val map = HashMap<String, String>()
        for ((family, headers) in families) {
            for (header in headers) map[header] = family
        }
        return map
    }

    fun classify(sender: String?): SenderIdentity {
        val raw = sender?.trim().orEmpty()
        if (raw.isEmpty()) {
            return SenderIdentity(raw, null, SenderTrust.ABSENT, null, isPromotionalHeader = false)
        }

        // A pure number is either a person texting or an unregistered short code.
        // Real banks never send transaction alerts from a plain mobile number, so
        // these stay capturable but low-confidence.
        val digitsOnly = raw.all { it.isDigit() || it == '+' || it == ' ' || it == '-' }
        if (digitsOnly) {
            return SenderIdentity(raw, null, SenderTrust.UNTRUSTED, null, isPromotionalHeader = false)
        }

        val upper = raw.uppercase()
        val dlt = dltFormat.find(upper)

        val header: String
        val category: String?
        if (dlt != null) {
            header = dlt.groupValues[2]
            category = dlt.groupValues[3].ifBlank { null }
        } else if (bareHeader.matches(upper)) {
            header = upper
            category = null
        } else {
            // Something the DLT scheme doesn't describe — an alphanumeric gateway ID
            // or a foreign sender. Keep the raw string for the audit trail.
            return SenderIdentity(raw, null, SenderTrust.UNTRUSTED, null, isPromotionalHeader = false)
        }

        val isPromotional = category == "P"
        val bank = bankHeaders[header]

        val trust = when {
            bank != null -> SenderTrust.BANK
            header in commercialHeaders -> SenderTrust.COMMERCIAL
            else -> SenderTrust.UNTRUSTED
        }

        return SenderIdentity(raw, header, trust, bank, isPromotional)
    }
}
