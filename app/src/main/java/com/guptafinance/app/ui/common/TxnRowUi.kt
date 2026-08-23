package com.guptafinance.app.ui.common

import com.guptafinance.app.capture.parser.FieldExtractors
import com.guptafinance.app.capture.parser.TextNormalizer
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.TxnStatus
import com.guptafinance.app.domain.model.TxnType

/**
 * A transaction flattened for display.
 *
 * The row on screen needs a person's name, a category's emoji and an account's label, and
 * [TxnEntity] holds only their ids. Resolving those ids in the composable would mean either
 * a suspend lookup during composition — which is not possible — or a `Flow` per row, which
 * for a 200-row list is 600 collectors.
 *
 * So the resolution happens once per emission in the ViewModel, against maps the repositories
 * already expose as single queries, and the composable renders a plain value with no lookups
 * left in it. That also makes the naming rules below testable without Compose.
 */
data class TxnRowUi(
    val id: Long,
    val amountPaise: Long,
    val type: TxnType,
    val status: TxnStatus,
    val sourceKind: SourceKind,
    val occurredAt: Long,
    /** The one thing to read first: who or what this was. */
    val title: String,
    /** Everything else worth knowing on one line, or empty. */
    val subtitle: String,
    val emoji: String,
    /** The category's colour, or null when uncategorised. */
    val colorArgb: Long?,
    val categoryId: Long?,
    val personId: Long?,
    val accountId: Long?,
    val note: String?,
    val isMerged: Boolean,
    /** Confirmed, but with no category — the thing analysis screens cannot chart. */
    val needsCategory: Boolean,
) {
    val isPending: Boolean get() = status == TxnStatus.PENDING
}

/** Fallback glyphs for a transaction with no category yet, so no row is ever blank. */
internal fun emojiForType(type: TxnType): String = when (type) {
    TxnType.EXPENSE -> "💸" // money with wings
    TxnType.INCOME -> "💰" // money bag
    TxnType.LENT -> "🤝" // handshake
    TxnType.BORROWED -> "📥" // inbox tray
    TxnType.REPAYMENT_IN -> "✅" // check mark
    TxnType.REPAYMENT_OUT -> "🔁" // repeat
    TxnType.INVESTMENT -> "📈" // chart increasing
    TxnType.DIVESTMENT -> "📉" // chart decreasing
    TxnType.TRANSFER -> "↔️" // left-right arrow
}

/**
 * Turns an ALL-CAPS SMS merchant string into something readable.
 *
 * Bank messages write counterparties in upper case ("SWIGGY LIMITED", "UPI/KARAN SHARMA"),
 * and a list of shouting is hard to scan. Only fully-upper-case input is touched: a name the
 * user typed themselves, or one that already has mixed case, is left exactly as it is —
 * "iPhone EMI" must not become "Iphone Emi".
 */
internal fun prettyName(raw: String): String {
    val cleaned = TextNormalizer.cleanCounterparty(raw).ifBlank { raw.trim() }
    if (cleaned.any { it.isLowerCase() }) return cleaned
    return cleaned.split(' ')
        .filter { it.isNotEmpty() }
        .joinToString(" ") { word ->
            if (word.length <= 3 && word.all { it.isLetter() }) {
                // Keep short all-caps tokens intact: IOB, SBI, EMI, ATM, RTGS.
                word
            } else {
                word.lowercase().replaceFirstChar { it.uppercaseChar() }
            }
        }
}

/**
 * Resolves the ids on a transaction into text.
 *
 * The title priority — person, then merchant, then category, then the bare type — follows
 * what the user is actually trying to remember. "Karan" answers "who did I pay?"; "Swiggy"
 * answers "what was that ₹340?"; a category name is the honest fallback when the message
 * carried no name at all. Falling back to the type label last means a row always says
 * something, even for a hand-entered cash expense with nothing filled in.
 */
fun TxnEntity.toRowUi(
    categories: Map<Long, CategoryEntity>,
    people: Map<Long, PersonEntity>,
    accounts: Map<Long, AccountEntity>,
): TxnRowUi {
    val person = personId?.let { people[it] }
    val category = categoryId?.let { categories[it] }
    val account = accountId?.let { accounts[it] }
    val merchant = counterpartyRaw
        ?.takeUnless { FieldExtractors.isChannelLabel(it) }
        ?.let { prettyName(it) }
        ?.takeIf { it.isNotBlank() }

    val title = person?.name
        ?: merchant
        ?: category?.name
        ?: type.label

    // Each piece is dropped when it would only repeat the title.
    val subtitle = buildList {
        if (title != type.label) add(type.label)
        category?.name?.takeIf { it != title }?.let { add(it) }
        if (person != null && merchant != null) add(merchant)
        account?.let { add(it.name) }
        note?.takeIf { it.isNotBlank() && it != title }?.let { add(it) }
    }.joinToString(" · ")

    return TxnRowUi(
        id = id,
        amountPaise = amountPaise,
        type = type,
        status = status,
        sourceKind = sourceKind,
        occurredAt = occurredAt,
        title = title,
        subtitle = subtitle,
        emoji = category?.emoji?.takeIf { it.isNotBlank() } ?: emojiForType(type),
        colorArgb = category?.colorArgb,
        categoryId = categoryId,
        personId = personId,
        accountId = accountId,
        note = note,
        isMerged = mergedIntoId != null,
        needsCategory = categoryId == null && type != TxnType.TRANSFER,
    )
}
