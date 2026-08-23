package com.guptafinance.app.data.repo

import com.guptafinance.app.capture.parser.TextNormalizer
import com.guptafinance.app.data.TransactionRunner
import com.guptafinance.app.data.dao.AccountDao
import com.guptafinance.app.data.dao.BudgetDao
import com.guptafinance.app.data.dao.CategoryDao
import com.guptafinance.app.data.dao.PersonAliasDao
import com.guptafinance.app.data.dao.PersonDao
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonAliasEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.seed.DefaultData
import com.guptafinance.app.domain.model.AccountType
import com.guptafinance.app.domain.model.AliasKind
import com.guptafinance.app.domain.model.CategoryKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * People, categories and accounts — the things a transaction points at.
 *
 * Grouped into one repository because every screen that edits one of them needs the
 * others in the same breath (a category delete has to reassign transactions, a person
 * merge has to move aliases), and because all three share the same archive-rather-than-
 * delete rule.
 */
class MasterDataRepository(
    private val people: PersonDao,
    private val aliases: PersonAliasDao,
    private val categories: CategoryDao,
    private val accounts: AccountDao,
    private val budgets: BudgetDao,
    private val ledger: LedgerRepository,
    private val transactions: TransactionRunner,
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    // -------------------------------------------------------------------- seeding

    /**
     * Fills an empty database with the starting categories and accounts.
     *
     * Guarded on a count rather than a "hasSeeded" flag in preferences. The flag and the
     * data can disagree — restoring a backup, or clearing app data without clearing the
     * database — and when they do, a flag says "already seeded" over an empty category
     * list, which leaves the user unable to record anything.
     */
    suspend fun seedIfEmpty() {
        transactions.inTransaction {
            if (categories.count() == 0) categories.insertAll(DefaultData.categories())
            if (accounts.count() == 0) accounts.insertAll(DefaultData.accounts())
        }
    }

    // --------------------------------------------------------------------- people

    fun observePeople(): Flow<List<PersonEntity>> = people.observeActive()

    fun observeAllPeople(): Flow<List<PersonEntity>> = people.observeAll()

    suspend fun person(id: Long): PersonEntity? = people.findById(id)

    suspend fun addPerson(name: String, phone: String? = null, notes: String? = null): Long {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "person name cannot be blank" }
        return transactions.inTransaction {
            val id = people.insert(
                PersonEntity(
                    name = trimmed,
                    phone = phone?.trim()?.takeIf { it.isNotEmpty() },
                    notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                    createdAt = now(),
                ),
            )
            // The name itself is the first alias, so a bank SMS spelling that name is
            // recognised without waiting for the user to correct one first.
            learnAlias(id, trimmed, AliasKind.SMS_NAME, isAutoLearned = false)
            phone?.let { learnAlias(id, it, AliasKind.PHONE, isAutoLearned = false) }
            id
        }
    }

    suspend fun updatePerson(person: PersonEntity) {
        transactions.inTransaction {
            people.update(person)
            learnAlias(person.id, person.name, AliasKind.SMS_NAME, isAutoLearned = false)
            person.phone?.let { learnAlias(person.id, it, AliasKind.PHONE, isAutoLearned = false) }
        }
    }

    suspend fun archivePerson(id: Long, archived: Boolean) = people.setArchived(id, archived)

    /**
     * Deletes a person outright.
     *
     * Their transactions survive — `txn.personId` is a soft reference with no foreign key,
     * so the rows keep their amounts and categories and simply stop naming anybody. That
     * is the right trade: a mis-added contact should be removable without taking a year of
     * lending history with it.
     */
    suspend fun deletePerson(id: Long) = people.deleteById(id)

    fun observeAliases(personId: Long): Flow<List<PersonAliasEntity>> =
        aliases.observeForPerson(personId)

    suspend fun deleteAlias(aliasId: Long) = aliases.deleteById(aliasId)

    /**
     * Records a string by which this person can be recognised in a future message.
     *
     * The normalization here is the same [TextNormalizer.normalize] the ingestor uses when
     * it looks an alias up, and it has to stay that way: if one side upper-cases and the
     * other does not, the table fills up with entries that can never match anything.
     *
     * Phone numbers go through [TextNormalizer.normalizePhone] first, because the same
     * number arrives as "+919876543210" from a contact and "9876543210" in an SMS.
     */
    suspend fun learnAlias(
        personId: Long,
        raw: String,
        kind: AliasKind,
        isAutoLearned: Boolean = true,
    ) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        val normalized = when (kind) {
            AliasKind.PHONE -> TextNormalizer.normalizePhone(trimmed)
            AliasKind.VPA, AliasKind.SMS_NAME -> TextNormalizer.normalize(trimmed)
        }
        if (normalized.isBlank()) return
        aliases.insert(
            PersonAliasEntity(
                personId = personId,
                raw = trimmed,
                normalized = normalized,
                kind = kind,
                isAutoLearned = isAutoLearned,
            ),
        )
    }

    /**
     * Finds a person by an incoming counterparty string, or null.
     * Mirrors the ingestor's lookup so the UI and the capture path agree on who is who.
     */
    suspend fun personForAlias(raw: String): PersonEntity? {
        val normalized = TextNormalizer.normalize(raw)
        if (normalized.isBlank()) return null
        val alias = aliases.findByNormalized(normalized) ?: return null
        return people.findById(alias.personId)
    }

    // ----------------------------------------------------------------- categories

    fun observeCategories(): Flow<List<CategoryEntity>> = categories.observeActive()

    fun observeCategories(kind: CategoryKind): Flow<List<CategoryEntity>> =
        categories.observeByKind(kind.name)

    /** Keyed by id, for resolving a transaction row's category in a list. */
    fun observeCategoriesById(): Flow<Map<Long, CategoryEntity>> =
        categories.observeAll().map { list -> list.associateBy { it.id } }

    suspend fun category(id: Long): CategoryEntity? = categories.findById(id)

    suspend fun addCategory(
        name: String,
        emoji: String,
        colorArgb: Long,
        kind: CategoryKind,
        parentId: Long? = null,
    ): Long {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "category name cannot be blank" }
        return categories.insert(
            CategoryEntity(
                name = trimmed,
                emoji = emoji.ifBlank { "📦" },
                colorArgb = colorArgb,
                kind = kind,
                parentId = parentId,
                // New categories sort after the seeded ones without needing to renumber
                // anything: the seed used 0..56, so a large base keeps additions at the end
                // while still letting the user reorder within them.
                sortOrder = 1_000 + (categories.count()),
            ),
        )
    }

    suspend fun updateCategory(category: CategoryEntity) = categories.update(category)

    suspend fun archiveCategory(id: Long, archived: Boolean) = categories.setArchived(id, archived)

    /**
     * Deletes a category, moving its transactions to [replacementId] first.
     *
     * All three steps are one transaction. Half of this applied — the category gone but the
     * transactions still pointing at it — leaves rows whose category cannot be displayed
     * and cannot be corrected in bulk, which is unrecoverable through the UI.
     */
    suspend fun deleteCategory(id: Long, replacementId: Long?) {
        transactions.inTransaction {
            ledger.reassignCategory(id, replacementId)
            budgets.deleteForCategory(id)
            categories.deleteById(id)
        }
    }

    // ------------------------------------------------------------------- accounts

    fun observeAccounts(): Flow<List<AccountEntity>> = accounts.observeActive()

    fun observeAccountsById(): Flow<Map<Long, AccountEntity>> =
        accounts.observeActive().map { list -> list.associateBy { it.id } }

    suspend fun account(id: Long): AccountEntity? = accounts.findById(id)

    suspend fun addAccount(
        name: String,
        type: AccountType,
        last4: String? = null,
        smsSenderIds: String? = null,
    ): Long = accounts.insert(
        AccountEntity(
            name = name.trim(),
            type = type,
            last4 = last4?.filter { it.isDigit() }?.takeLast(4)?.takeIf { it.isNotEmpty() },
            smsSenderIds = smsSenderIds?.trim()?.takeIf { it.isNotEmpty() },
            sortOrder = 1_000 + accounts.count(),
        ),
    )

    suspend fun updateAccount(account: AccountEntity) = accounts.update(account)

    suspend fun archiveAccount(id: Long, archived: Boolean) = accounts.setArchived(id, archived)

    suspend fun deleteAccount(id: Long) = accounts.deleteById(id)

    suspend fun cashAccountId(): Long? = accounts.findCashAccount()?.id
}
