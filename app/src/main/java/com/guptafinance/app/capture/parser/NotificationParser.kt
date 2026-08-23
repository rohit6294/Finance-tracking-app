package com.guptafinance.app.capture.parser

/**
 * A payment app whose notifications are read.
 *
 * The list of these is deliberately short and explicit. A notification listener can
 * see *every* notification on the phone, so the only defensible design is an
 * allow-list: anything not named here is never read, never composed into a body and
 * never written to the database. See [NotificationParser.watchedApps] for what is on
 * the list and, just as importantly, what is kept off it.
 */
data class WatchedApp(
    val packageName: String,
    /** Short stable token used in template IDs. Never shown to the user. */
    val key: String,
    /** Human-readable name, shown on review cards. */
    val label: String,
)

/**
 * The parts of one Android notification the parser needs.
 *
 * Lifting these out of `StatusBarNotification` and `Notification.extras` is what
 * keeps the parsing logic free of Android types, so the whole thing runs on the JVM
 * under plain unit tests. The listener does the extraction; nothing else knows about
 * the platform.
 *
 * @param notificationKey `StatusBarNotification.key`, carried through only so the
 *   ingest layer can tell an update of an existing notification from a new one
 * @param postedAt `StatusBarNotification.postTime`
 */
data class NotificationSnapshot(
    val packageName: String,
    val notificationKey: String = "",
    val title: String? = null,
    val text: String? = null,
    val bigText: String? = null,
    val subText: String? = null,
    val infoText: String? = null,
    val postedAt: Long = 0L,
    val isOngoing: Boolean = false,
    val isGroupSummary: Boolean = false,
)

/** What reading one notification produced. */
data class NotificationRead(
    val app: WatchedApp,
    /** The composed body, exactly as it will be stored for later re-parsing. */
    val body: String,
    val result: ParseResult,
)

/**
 * Reads notifications from UPI apps and hands the text to [TransactionParser].
 *
 * This is the second capture channel. It exists because the first one has holes: a
 * bank only sends an SMS above its own alert threshold, so small UPI payments often
 * produce no SMS at all, while the paying app always posts a notification.
 *
 * The two channels overlap heavily for larger payments, and that is expected and
 * handled downstream — the same payment captured twice becomes a duplicate the user
 * is asked about once, not a silently doubled expense. Nothing here tries to guess
 * which channel is the "real" one.
 *
 * All the financial reasoning lives in [MessageClassifier] and [AmountExtractor],
 * which are shared with SMS and covered by the pattern corpus. What is added here is
 * only what is genuinely specific to notifications:
 *
 * 1. an allow-list of packages, because a listener sees everything;
 * 2. the structural flags (`ongoing`, group summaries) that mark a notification as
 *    something other than an event;
 * 3. the in-flight wording ("Paying ₹500 to…") that a payment app shows *before* the
 *    money moves and then overwrites in place.
 */
object NotificationParser {

    /**
     * The apps whose notifications are read.
     *
     * What is deliberately absent matters as much as what is present:
     *
     * - **WhatsApp**, despite carrying UPI payments. Reading its notifications means
     *   reading every chat message that arrives, which is far too high a price.
     * - **The Amazon shopping app**, which hosts Amazon Pay. Its notification stream
     *   is overwhelmingly shopping promotions, and Amazon Pay UPI payments produce a
     *   bank SMS anyway.
     * - **Bank apps** (iMobile, HDFC, YONO). Their notifications restate their own
     *   SMS word for word, so listening to both doubles the duplicate-resolution work
     *   for no new information — and the SMS is the more dependable of the two, since
     *   it cannot be swiped away before the app has read it.
     * - **Card-bill apps such as CRED**, where "₹12,500 paid to HDFC Credit Card" is
     *   a card-bill payment but reads exactly like an ordinary payment to a merchant.
     *   The bank already reports both sides of that event with wording the classifier
     *   handles correctly, so there is nothing to gain and a misclassification to
     *   lose.
     */
    val watchedApps: List<WatchedApp> = listOf(
        WatchedApp("com.phonepe.app", "PHONEPE", "PhonePe"),
        WatchedApp("com.google.android.apps.nbu.paisa.user", "GPAY", "Google Pay"),
        WatchedApp("net.one97.paytm", "PAYTM", "Paytm"),
        WatchedApp("in.org.npci.upiapp", "BHIM", "BHIM"),
    )

    private val byPackage: Map<String, WatchedApp> = watchedApps.associateBy { it.packageName }

    val watchedPackages: Set<String> get() = byPackage.keys

    fun appFor(packageName: String): WatchedApp? = byPackage[packageName]

    /**
     * Wording a payment app uses while a payment is still in flight.
     *
     * These notifications are posted under the same key and then **overwritten** with
     * the completed text a second or two later, which is why they must be dropped
     * rather than stored: "Paying ₹500 to Karan" carries no movement verb the
     * classifier recognises, so keeping it would file a perfectly ordinary payment in
     * the "unrecognised" list and make a working parser look broken.
     *
     * A refund or transfer that has only been *initiated* is included here for the
     * same reason it is excluded upstream: the money has not moved yet, and the
     * bank's own credit message is what will book it.
     */
    private val inFlightPatterns = listOf(
        Regex("""\b(?:paying|sending|processing|initiating|initiated)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bin\s+progress\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:payment|transaction|transfer)\s+pending\b""", RegexOption.IGNORE_CASE),
        Regex("""\bplease\s+wait\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcheck(?:ing)?\s+status\b""", RegexOption.IGNORE_CASE),
    )

    /**
     * Joins the notification's text fields into one body.
     *
     * A payment notification splits the sentence across fields in whichever way suits
     * its layout — PhonePe puts "Payment Successful" in the title and "₹500 paid to
     * Karan Sharma" in the text, Paytm puts "Paid ₹500" in the title and "to Karan
     * Sharma" in the text — so no single field can be parsed alone.
     *
     * `bigText` is offered before `text` because it is the expanded form of the same
     * sentence and usually carries the fuller name; the containment filter then drops
     * whichever of the two is merely a prefix of the other, so an app that sets both
     * does not get its counterparty read from the truncated copy.
     *
     * Fields are joined with newlines, not spaces, and that is load-bearing: several
     * classifier patterns use `[^\n]` to keep a match inside one clause, and flattening
     * the fragments into a single line would let those matches run across two
     * unrelated fields.
     */
    fun composeBody(snapshot: NotificationSnapshot): String {
        val candidates = listOfNotNull(
            snapshot.title,
            snapshot.bigText,
            snapshot.text,
            snapshot.subText,
            snapshot.infoText,
        )

        val accepted = mutableListOf<String>()
        val acceptedKeys = mutableListOf<String>()
        for (candidate in candidates) {
            val fragment = TextNormalizer.tidyBody(candidate)
            if (fragment.isBlank()) continue
            val key = fragment.lowercase()
            if (acceptedKeys.any { it.contains(key) }) continue
            // A longer fragment supersedes a shorter one it already contains, which is
            // the common case: the expanded text repeats the collapsed text verbatim.
            val subsumedAt = acceptedKeys.indexOfFirst { key.contains(it) }
            if (subsumedAt >= 0) {
                accepted[subsumedAt] = fragment
                acceptedKeys[subsumedAt] = key
            } else {
                accepted += fragment
                acceptedKeys += key
            }
        }
        return accepted.joinToString("\n")
    }

    /**
     * Reads [snapshot], or returns null if it should be ignored outright.
     *
     * Null means "not a candidate at all" — store nothing, learn nothing. That is
     * reserved for the cases where storing would be pure noise: an unwatched app, a
     * group summary, a persistent ongoing notification, or anything with no rupee
     * figure in it. The last of those does the work a keyword list of app chrome would
     * otherwise have to do: "Scan any QR code to pay" and "Tap to view details" are
     * both dropped for the same structural reason, without needing to be enumerated.
     *
     * A non-null result with a [ParseResult.NotATransaction] or
     * [ParseResult.Unrecognized] inside it is different, and *is* stored: it looked
     * like money, so the reason it was rejected is worth keeping where the user can
     * see it.
     */
    fun read(snapshot: NotificationSnapshot): NotificationRead? {
        val app = appFor(snapshot.packageName) ?: return null

        // An ongoing notification is a status display, not an event; a group summary
        // restates its children, so reading it would capture the same payment twice
        // from one app in one instant.
        if (snapshot.isOngoing || snapshot.isGroupSummary) return null

        val body = composeBody(snapshot)
        if (body.isBlank()) return null
        if (!AmountExtractor.containsAmount(body)) return null
        if (inFlightPatterns.any { it.containsMatchIn(body) }) return null

        val identity = SenderIdentity(
            raw = snapshot.packageName,
            // The app key stands in for a DLT header here: it is what makes the parse
            // template read `notif/PHONEPE/DEBIT/paid-to` instead of `notif/unknown/…`,
            // which is the difference between a traceable misparse and a guess.
            header = app.key,
            // A payment app is a reliable narrator of its own payments but it is not a
            // bank, and it never carries the account number or the UTR that a bank SMS
            // does. Scoring it below a bank sender is accurate, not a penalty.
            trust = SenderTrust.COMMERCIAL,
            bankKey = null,
            isPromotionalHeader = false,
        )

        return NotificationRead(
            app = app,
            body = body,
            result = TransactionParser.parse(identity, body, TransactionParser.Channel.NOTIFICATION),
        )
    }
}
