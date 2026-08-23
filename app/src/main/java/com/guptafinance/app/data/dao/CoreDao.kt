package com.guptafinance.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonAliasEntity
import com.guptafinance.app.data.entity.PersonEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonDao {

    @Insert
    suspend fun insert(person: PersonEntity): Long

    @Update
    suspend fun update(person: PersonEntity)

    @Query("SELECT * FROM person WHERE id = :id")
    suspend fun findById(id: Long): PersonEntity?

    @Query("SELECT * FROM person WHERE isArchived = 0 ORDER BY name COLLATE NOCASE ASC")
    fun observeActive(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM person ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM person ORDER BY id ASC")
    suspend fun allForExport(): List<PersonEntity>

    /**
     * Contact import is idempotent on the contact's lookup key, so re-running the
     * sync after adding a contact does not create duplicate people.
     */
    @Query("SELECT * FROM person WHERE contactLookupKey = :lookupKey LIMIT 1")
    suspend fun findByContactKey(lookupKey: String): PersonEntity?

    @Query("SELECT * FROM person WHERE phone = :phone LIMIT 1")
    suspend fun findByPhone(phone: String): PersonEntity?

    @Query("SELECT * FROM person WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findByExactName(name: String): PersonEntity?

    @Query("UPDATE person SET isArchived = :archived WHERE id = :id")
    suspend fun setArchived(id: Long, archived: Boolean)

    @Query("DELETE FROM person WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM person")
    suspend fun deleteAll()
}

@Dao
interface PersonAliasDao {

    /**
     * IGNORE on conflict: learning the same alias twice is expected and harmless,
     * and must not throw while the user is confirming a transaction.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(alias: PersonAliasEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(aliases: List<PersonAliasEntity>)

    @Query("SELECT * FROM person_alias WHERE personId = :personId")
    suspend fun forPerson(personId: Long): List<PersonAliasEntity>

    @Query("SELECT * FROM person_alias WHERE personId = :personId")
    fun observeForPerson(personId: Long): Flow<List<PersonAliasEntity>>

    /** Exact normalized match — the primary path for recognising a counterparty. */
    @Query("SELECT * FROM person_alias WHERE normalized = :normalized LIMIT 1")
    suspend fun findByNormalized(normalized: String): PersonAliasEntity?

    @Query("SELECT * FROM person_alias")
    suspend fun all(): List<PersonAliasEntity>

    @Query("SELECT * FROM person_alias ORDER BY id ASC")
    suspend fun allForExport(): List<PersonAliasEntity>

    @Query("DELETE FROM person_alias WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM person_alias")
    suspend fun deleteAll()
}

@Dao
interface CategoryDao {

    @Insert
    suspend fun insert(category: CategoryEntity): Long

    @Insert
    suspend fun insertAll(categories: List<CategoryEntity>): List<Long>

    @Update
    suspend fun update(category: CategoryEntity)

    @Query("SELECT * FROM category WHERE id = :id")
    suspend fun findById(id: Long): CategoryEntity?

    @Query("SELECT * FROM category WHERE isArchived = 0 ORDER BY sortOrder ASC, name COLLATE NOCASE ASC")
    fun observeActive(): Flow<List<CategoryEntity>>

    @Query(
        """
        SELECT * FROM category
        WHERE isArchived = 0 AND kind = :kind
        ORDER BY sortOrder ASC, name COLLATE NOCASE ASC
        """,
    )
    fun observeByKind(kind: String): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM category ORDER BY sortOrder ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM category ORDER BY id ASC")
    suspend fun allForExport(): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM category")
    suspend fun count(): Int

    @Query("SELECT * FROM category WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findByName(name: String): CategoryEntity?

    @Query("UPDATE category SET isArchived = :archived WHERE id = :id")
    suspend fun setArchived(id: Long, archived: Boolean)

    @Query("DELETE FROM category WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM category")
    suspend fun deleteAll()
}

@Dao
interface AccountDao {

    @Insert
    suspend fun insert(account: AccountEntity): Long

    @Insert
    suspend fun insertAll(accounts: List<AccountEntity>): List<Long>

    @Update
    suspend fun update(account: AccountEntity)

    @Query("SELECT * FROM account WHERE id = :id")
    suspend fun findById(id: Long): AccountEntity?

    @Query("SELECT * FROM account WHERE isArchived = 0 ORDER BY sortOrder ASC, name COLLATE NOCASE ASC")
    fun observeActive(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM account ORDER BY id ASC")
    suspend fun allForExport(): List<AccountEntity>

    @Query("SELECT COUNT(*) FROM account")
    suspend fun count(): Int

    /**
     * Routes an incoming SMS to an account by the masked digits in the message.
     * Returns null when the bank sent digits we have not seen, in which case the
     * transaction is still captured but left unassigned for the user to place.
     */
    @Query("SELECT * FROM account WHERE last4 = :last4 AND isArchived = 0 LIMIT 1")
    suspend fun findByLast4(last4: String): AccountEntity?

    @Query("SELECT * FROM account WHERE type = 'CASH' AND isArchived = 0 LIMIT 1")
    suspend fun findCashAccount(): AccountEntity?

    @Query("UPDATE account SET isArchived = :archived WHERE id = :id")
    suspend fun setArchived(id: Long, archived: Boolean)

    @Query("DELETE FROM account WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM account")
    suspend fun deleteAll()
}
