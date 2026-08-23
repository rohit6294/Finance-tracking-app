package com.guptafinance.app.data.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.guptafinance.app.domain.model.AccountType
import com.guptafinance.app.domain.model.AliasKind
import com.guptafinance.app.domain.model.CategoryKind
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "person")
data class PersonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val phone: String? = null,
    /** Set when imported from device contacts, so we can avoid re-importing duplicates. */
    val contactLookupKey: String? = null,
    val notes: String? = null,
    val isArchived: Boolean = false,
    val createdAt: Long,
)

/**
 * The strings by which an incoming SMS or notification is recognised as being
 * about a given person — "KARAN SHARMA", "karan@okaxis", "9876543210".
 *
 * Kept in its own indexed table rather than a JSON column on [PersonEntity] so
 * matching an incoming message stays a single indexed lookup instead of a scan
 * plus deserialization of every person.
 */
@Serializable
@Entity(
    tableName = "person_alias",
    foreignKeys = [
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["personId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("personId"), Index(value = ["normalized"])],
)
data class PersonAliasEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val personId: Long,
    /** As it appeared in the source message, for display. */
    val raw: String,
    /** Uppercased and stripped of punctuation, for matching. */
    val normalized: String,
    val kind: AliasKind,
    /** Learned automatically from a user confirmation, vs. typed in by hand. */
    val isAutoLearned: Boolean = true,
)

@Serializable
@Entity(
    tableName = "category",
    indices = [Index("parentId"), Index("kind")],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val emoji: String,
    /** ARGB packed into a Long; Room stores primitives more predictably than Color. */
    val colorArgb: Long,
    val kind: CategoryKind,
    /** One level of nesting only, e.g. Investment -> Mutual Funds. */
    val parentId: Long? = null,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0,
)

/**
 * A source label — which bank, card, wallet or cash the money moved through.
 *
 * Deliberately holds no balance. This app models a monthly cashflow (income you
 * enter, minus what it records) rather than mirroring your bank balance, and it
 * never reads or stores the "Avl Bal" figure that appears in bank SMS.
 */
@Serializable
@Entity(tableName = "account")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AccountType,
    /** Last four digits as they appear in SMS, used to route messages here. */
    val last4: String? = null,
    /** Comma-separated SMS sender IDs, e.g. "VM-HDFCBK,AD-HDFCBK". */
    val smsSenderIds: String? = null,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0,
)
