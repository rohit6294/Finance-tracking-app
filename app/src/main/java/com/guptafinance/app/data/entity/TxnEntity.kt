package com.guptafinance.app.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.TxnStatus
import com.guptafinance.app.domain.model.TxnType
import kotlinx.serialization.Serializable

/**
 * The single ledger table. Every movement of money is one row here, whatever its
 * meaning — expense, loan, repayment, investment, transfer.
 *
 * Note there are no foreign keys to category/person/account. They are nullable
 * soft references on purpose: deleting a category the user no longer wants must
 * not cascade-delete years of transaction history, and a PENDING row parsed from
 * SMS legitimately has no category yet.
 */
@Serializable
@Entity(
    tableName = "txn",
    indices = [
        Index("occurredAt"),
        Index("status"),
        Index("personId"),
        Index("categoryId"),
        Index("accountId"),
        Index("mergedIntoId"),
        Index("settlesTxnId"),
        Index(value = ["refNumber"]),
    ],
)
data class TxnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,

    /** Always positive. Direction is carried by [type], not by the sign. */
    val amountPaise: Long,
    val type: TxnType,

    val accountId: Long? = null,
    val categoryId: Long? = null,
    val personId: Long? = null,

    /** When the money actually moved, not when the row was created. */
    val occurredAt: Long,
    val note: String? = null,

    val status: TxnStatus,
    val sourceKind: SourceKind,

    // ---- Capture provenance: kept so a parser fix can be re-run over history ----

    /** Verbatim SMS body or notification text this row came from. */
    val rawText: String? = null,
    /** UPI reference / UTR number when the source message carried one. */
    val refNumber: String? = null,
    /** Counterparty exactly as the message spelled it, e.g. "UPI/KARAN SHARMA". */
    val counterpartyRaw: String? = null,
    /** SMS sender ID or notification package name. */
    val sourceIdentifier: String? = null,

    // ---- Relationships between rows ----

    /**
     * Set when this row was folded into another as a duplicate. The row is kept
     * rather than deleted so merges stay reversible and the evidence survives.
     */
    val mergedIntoId: Long? = null,

    /**
     * For REPAYMENT_IN / REPAYMENT_OUT: the LENT or BORROWED row being paid down.
     * Null means "apply against this person's oldest open balance".
     */
    val settlesTxnId: Long? = null,

    /** Set when this row is one participant's share of a split bill. */
    val splitBillId: Long? = null,

    val createdAt: Long,
    val updatedAt: Long,
)
