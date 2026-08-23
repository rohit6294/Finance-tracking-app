package com.guptafinance.app.domain.model

/**
 * What a transaction *means*. This is the axis the SMS parser can never determine
 * on its own — ₹500 leaving your account for "KARAN SHARMA" could be [EXPENSE]
 * (you split a cab) or [LENT] (you gave a loan). The parser proposes; the user
 * confirms. See ReviewScreen.
 */
enum class TxnType {
    /** Money spent and gone. */
    EXPENSE,

    /** Salary, refund, cashback, interest. */
    INCOME,

    /** I gave a loan — they owe me. Creates a receivable. */
    LENT,

    /** I took a loan — I owe them. Creates a payable. */
    BORROWED,

    /** They paid me back. Reduces a receivable. */
    REPAYMENT_IN,

    /** I paid them back. Reduces a payable. */
    REPAYMENT_OUT,

    /** Money parked, not lost. Excluded from "spending" totals. */
    INVESTMENT,

    /** Investment redeemed back to cash. */
    DIVESTMENT,

    /** Between my own accounts. Net zero, excluded from all totals. */
    TRANSFER,
    ;

    val direction: Direction
        get() = when (this) {
            EXPENSE, LENT, REPAYMENT_OUT, INVESTMENT -> Direction.OUT
            INCOME, BORROWED, REPAYMENT_IN, DIVESTMENT -> Direction.IN
            TRANSFER -> Direction.NEUTRAL
        }

    /** True for the four types that move a person's outstanding balance. */
    val affectsDues: Boolean
        get() = this == LENT || this == BORROWED || this == REPAYMENT_IN || this == REPAYMENT_OUT

    /**
     * True only for types that count as *spending* — money genuinely consumed.
     * Deliberately excludes [INVESTMENT] (parked) and [LENT] (recoverable), which
     * is the distinction generic trackers get wrong.
     */
    val isSpending: Boolean
        get() = this == EXPENSE

    /** True for types that require a person to be attached to make sense. */
    val requiresPerson: Boolean
        get() = affectsDues

    val label: String
        get() = when (this) {
            EXPENSE -> "Expense"
            INCOME -> "Income"
            LENT -> "Lent out"
            BORROWED -> "Borrowed"
            REPAYMENT_IN -> "Got repaid"
            REPAYMENT_OUT -> "Repaid"
            INVESTMENT -> "Investment"
            DIVESTMENT -> "Withdrawn"
            TRANSFER -> "Transfer"
        }
}

enum class Direction { OUT, IN, NEUTRAL }

/**
 * Lifecycle of a captured transaction. Only [CONFIRMED] rows are counted in
 * balances, budgets and charts — this is what makes the numbers trustworthy even
 * when the parser guesses wrongly.
 */
enum class TxnStatus {
    /** Auto-captured, awaiting user confirmation. Invisible to all reports. */
    PENDING,

    /** User-verified (or manually entered). Counted everywhere. */
    CONFIRMED,

    /** User said "this isn't a transaction" — kept only to teach the filter. */
    IGNORED,

    /** Folded into another row as a duplicate. Kept for the audit trail. */
    MERGED,
}

enum class SourceKind { MANUAL, SMS, NOTIFICATION }

enum class CategoryKind { EXPENSE, INCOME, INVESTMENT }

enum class AccountType { BANK, CARD, CASH, WALLET }

/** How a [com.guptafinance.app.data.entity.RuleEntity] matches an incoming message. */
enum class RuleMatchType {
    /** Counterparty text contains this substring, case-insensitively. */
    CONTAINS,

    /** Exact UPI VPA match, e.g. "karan@okaxis". Highest precision. */
    VPA,

    /** SMS sender ID match, e.g. "VM-HDFCBK". Broad — used for account routing. */
    SENDER,
}

/** Where a person alias came from, so matches can be ranked by precision. */
enum class AliasKind { VPA, SMS_NAME, PHONE }

enum class Cadence { WEEKLY, MONTHLY, YEARLY }

/** How a split bill divides its total among participants. */
enum class SplitMode { EQUAL, EXACT, PERCENT }

/**
 * Outcome of running a captured message through the parser.
 *
 * [NOT_A_TRANSACTION] and [UNRECOGNIZED] are meaningfully different: the first
 * means the filter confidently rejected an OTP or promo, the second means this
 * looked financial but no bank template matched — which is a gap worth surfacing
 * so a new template can be added.
 */
enum class ParseStatus {
    /** Facts extracted, a PENDING transaction was created. */
    PARSED,

    /** Confidently not financial: OTP, promotion, EMI reminder, balance enquiry. */
    NOT_A_TRANSACTION,

    /** Looks financial but no template matched. Worth reviewing. */
    UNRECOGNIZED,

    /** Parsed, but folded into an existing transaction as a duplicate. */
    DUPLICATE,
}

