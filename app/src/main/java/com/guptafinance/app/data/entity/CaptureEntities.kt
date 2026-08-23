package com.guptafinance.app.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.guptafinance.app.domain.model.ParseStatus
import com.guptafinance.app.domain.model.RuleMatchType
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.TxnType
import kotlinx.serialization.Serializable

/**
 * Every SMS and notification we looked at, kept verbatim alongside what we decided
 * about it.
 *
 * This exists so parser bugs are recoverable. When a bank changes its message
 * format and transactions start being missed, the fix is to add a template and
 * re-run it over the stored bodies — without this table, that history is gone.
 *
 * [bodyHash] is uniquely indexed so redelivery of the same broadcast (which
 * Android does do) cannot create a second transaction.
 */
@Serializable
@Entity(
    tableName = "captured_message",
    indices = [
        Index(value = ["bodyHash"], unique = true),
        Index("receivedAt"),
        Index("parseStatus"),
    ],
)
data class CapturedMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: SourceKind,
    /** SMS sender ID, or the notification's package name. */
    val packageOrSender: String,
    val body: String,
    val receivedAt: Long,
    /** Hash of source + sender + body + coarse timestamp. Idempotency key. */
    val bodyHash: String,
    val parseStatus: ParseStatus,
    val parsedTxnId: Long? = null,
    /** Which bank template matched, for debugging misparses. */
    val matchedTemplate: String? = null,
)

/**
 * The app's learned memory — this is what stands in for an AI model.
 *
 * Every time the user corrects a suggestion in the review inbox, a rule is written
 * here. The next message with the same counterparty is then pre-filled correctly.
 * Accuracy improves with use, entirely offline, with no API key and no cost.
 *
 * Rules are applied most-precise-first: [RuleMatchType.VPA] beats
 * [RuleMatchType.CONTAINS], and among equals the one with more hits wins.
 */
@Serializable
@Entity(
    tableName = "rule",
    indices = [Index(value = ["matchType", "pattern"], unique = true)],
)
data class RuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val matchType: RuleMatchType,
    /** Normalized (uppercased, punctuation-stripped) pattern to match against. */
    val pattern: String,

    // What to suggest when this rule matches. All optional — a rule may set only
    // the category, only the person, or any combination.
    val suggestedCategoryId: Long? = null,
    val suggestedPersonId: Long? = null,
    val suggestedType: TxnType? = null,

    /** Times this rule has matched and been accepted. Breaks ties. */
    val hitCount: Int = 0,
    /** Times the user overrode this rule's suggestion. High values retire it. */
    val missCount: Int = 0,
    val isUserCreated: Boolean = false,
    val createdAt: Long,
    val lastUsedAt: Long? = null,
) {
    /**
     * Rules that get overridden more often than accepted stop being applied.
     * Without this a single early mistake ("Karan is always Food") would keep
     * re-suggesting itself forever.
     *
     * A function rather than a property so Room never mistakes it for a column.
     */
    fun isTrustworthy(): Boolean = isUserCreated || hitCount >= missCount
}

/**
 * Records that the user said "keep both" about a specific pair of transactions,
 * so the duplicate prompt never asks about that pair again.
 *
 * [pairKey] is built from the two transaction IDs in ascending order, making it
 * order-independent.
 */
@Serializable
@Entity(
    tableName = "dedup_suppression",
    indices = [Index(value = ["pairKey"], unique = true)],
)
data class DedupSuppressionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pairKey: String,
    val createdAt: Long,
) {
    companion object {
        fun keyFor(txnIdA: Long, txnIdB: Long): String {
            val low = minOf(txnIdA, txnIdB)
            val high = maxOf(txnIdA, txnIdB)
            return "$low:$high"
        }
    }
}
