package com.guptafinance.app.ui

/**
 * Every destination in the app, as strings.
 *
 * Navigation-Compose also offers type-safe routes built from `@Serializable` classes. This
 * app stays on string routes for one reason: the only arguments any destination takes are a
 * `Long` id and an optional prefill, and the type-safe API's payoff — compiler-checked
 * argument bundles — is smallest exactly there. What it would cost is a second serializable
 * hierarchy sitting beside the entity one, plus a set of route classes whose names shadow
 * the screens they open.
 *
 * The builder functions are the guard against the real hazard of string routes: a call site
 * hand-assembling `"person/" + id` and getting the separator wrong. Nothing outside this
 * file concatenates a route.
 */
object Routes {

    const val HOME = "home"
    const val REVIEW = "review"
    const val PEOPLE = "people"
    const val ANALYSIS = "analysis"
    const val DUES = "dues"
    const val CATEGORIES = "categories"
    const val BUDGETS = "budgets"
    const val RECURRING = "recurring"
    const val SPLIT = "split"
    const val SETTINGS = "settings"
    const val MESSAGES = "messages"
    const val RULES = "rules"
    const val ACCOUNTS = "accounts"

    const val ARG_TXN_ID = "txnId"
    const val ARG_PERSON_ID = "personId"

    private const val ADD_BASE = "add"
    private const val TXN_BASE = "txn"
    private const val PERSON_BASE = "person"

    /** The amount pad. `txnId` of 0 means a new entry rather than an edit. */
    const val ADD = "$ADD_BASE/{$ARG_TXN_ID}"
    const val TXN = "$TXN_BASE/{$ARG_TXN_ID}"
    const val PERSON = "$PERSON_BASE/{$ARG_PERSON_ID}"

    fun add(): String = "$ADD_BASE/$NEW_ENTRY"
    fun edit(txnId: Long): String = "$ADD_BASE/$txnId"
    fun txn(txnId: Long): String = "$TXN_BASE/$txnId"
    fun person(personId: Long): String = "$PERSON_BASE/$personId"

    /**
     * The id that means "nothing to load yet".
     *
     * Room's autoGenerate starts at 1, so 0 can never be a real row. Using it rather than a
     * nullable argument keeps the route non-optional, which is what makes the deep-link
     * pattern above a single fixed string instead of two.
     */
    const val NEW_ENTRY = 0L

    /** Destinations that appear in the bottom bar, in order. */
    val bottomBar: List<String> = listOf(HOME, REVIEW, PEOPLE, ANALYSIS)
}
