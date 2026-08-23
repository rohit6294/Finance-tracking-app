package com.guptafinance.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.guptafinance.app.data.entity.CapturedMessageEntity
import com.guptafinance.app.data.entity.DedupSuppressionEntity
import com.guptafinance.app.data.entity.RuleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CapturedMessageDao {

    /**
     * IGNORE on conflict is the idempotency guard. Android re-delivers SMS
     * broadcasts and notification listeners fire repeatedly for the same
     * notification when it updates in place; the unique index on bodyHash plus
     * IGNORE means a redelivery is a no-op instead of a duplicate transaction.
     *
     * Returns -1 when the row already existed.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfNew(message: CapturedMessageEntity): Long

    @Update
    suspend fun update(message: CapturedMessageEntity)

    @Query("SELECT * FROM captured_message WHERE bodyHash = :bodyHash LIMIT 1")
    suspend fun findByHash(bodyHash: String): CapturedMessageEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM captured_message WHERE bodyHash = :bodyHash)")
    suspend fun exists(bodyHash: String): Boolean

    @Query("SELECT * FROM captured_message ORDER BY receivedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<CapturedMessageEntity>>

    /**
     * Messages that looked financial but matched no template. Surfaced in Settings
     * so a missing bank format can be spotted and added rather than silently
     * losing transactions forever.
     */
    @Query(
        """
        SELECT * FROM captured_message
        WHERE parseStatus = 'UNRECOGNIZED'
        ORDER BY receivedAt DESC LIMIT :limit
        """,
    )
    fun observeUnrecognized(limit: Int): Flow<List<CapturedMessageEntity>>

    @Query("SELECT COUNT(*) FROM captured_message WHERE parseStatus = 'UNRECOGNIZED'")
    fun observeUnrecognizedCount(): Flow<Int>

    @Query("UPDATE captured_message SET parsedTxnId = :txnId, parseStatus = :status WHERE id = :id")
    suspend fun linkTransaction(id: Long, txnId: Long?, status: String)

    /** The stored message a transaction came from, for "why is this here?" in the UI. */
    @Query("SELECT * FROM captured_message WHERE parsedTxnId = :txnId LIMIT 1")
    suspend fun findForTxn(txnId: Long): CapturedMessageEntity?

    /**
     * Messages that produced no transaction, paged by id.
     *
     * The page window exists because this is the input to "re-parse everything", and after
     * a year of use the rejected pile is thousands of rows. Reading them all into one list
     * to loop over would hold every OTP body in memory at once for no benefit — the loop
     * only ever looks at one at a time.
     */
    @Query(
        """
        SELECT * FROM captured_message
        WHERE parsedTxnId IS NULL
          AND parseStatus IN ('UNRECOGNIZED', 'NOT_A_TRANSACTION')
          AND id > :afterId
        ORDER BY id ASC
        LIMIT :limit
        """,
    )
    suspend fun awaitingReparse(afterId: Long, limit: Int): List<CapturedMessageEntity>

    @Query(
        """
        SELECT COUNT(*) FROM captured_message
        WHERE parsedTxnId IS NULL AND parseStatus IN ('UNRECOGNIZED', 'NOT_A_TRANSACTION')
        """,
    )
    suspend fun awaitingReparseCount(): Int

    /**
     * Every stored message, for a backup that includes them.
     *
     * Unpaged, unlike [awaitingReparse], because a backup has to be one consistent document —
     * paging it would let a message arriving mid-export land in the file twice or not at all.
     * That is why including messages is opt-in: this is the one query in the app that can hold
     * years of raw SMS text in memory at once.
     */
    @Query("SELECT * FROM captured_message ORDER BY id ASC")
    suspend fun allForExport(): List<CapturedMessageEntity>

    /** Old rejected messages are pruned; there is no value in keeping OTP text. */
    @Query("DELETE FROM captured_message WHERE parseStatus = 'NOT_A_TRANSACTION' AND receivedAt < :before")
    suspend fun pruneRejectedBefore(before: Long)

    @Query("DELETE FROM captured_message")
    suspend fun deleteAll()
}

@Dao
interface RuleDao {

    /**
     * REPLACE on conflict: correcting the same counterparty again should update the
     * existing rule rather than fail on the unique (matchType, pattern) index.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: RuleEntity): Long

    @Update
    suspend fun update(rule: RuleEntity)

    @Query("SELECT * FROM rule WHERE matchType = :matchType AND pattern = :pattern LIMIT 1")
    suspend fun find(matchType: String, pattern: String): RuleEntity?

    /** All rules, ordered so the most precise and most-proven are tried first. */
    @Query(
        """
        SELECT * FROM rule
        ORDER BY
            CASE matchType WHEN 'VPA' THEN 0 WHEN 'CONTAINS' THEN 1 ELSE 2 END ASC,
            hitCount DESC,
            length(pattern) DESC
        """,
    )
    suspend fun allByPrecision(): List<RuleEntity>

    @Query("SELECT * FROM rule ORDER BY hitCount DESC, id DESC")
    fun observeAll(): Flow<List<RuleEntity>>

    @Query("SELECT * FROM rule ORDER BY id ASC")
    suspend fun allForExport(): List<RuleEntity>

    @Query("UPDATE rule SET hitCount = hitCount + 1, lastUsedAt = :now WHERE id = :id")
    suspend fun recordHit(id: Long, now: Long)

    @Query("UPDATE rule SET missCount = missCount + 1 WHERE id = :id")
    suspend fun recordMiss(id: Long)

    @Query("DELETE FROM rule WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM rule")
    suspend fun deleteAll()
}

@Dao
interface DedupSuppressionDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(suppression: DedupSuppressionEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM dedup_suppression WHERE pairKey = :pairKey)")
    suspend fun isSuppressed(pairKey: String): Boolean

    @Query("SELECT * FROM dedup_suppression ORDER BY id ASC")
    suspend fun allForExport(): List<DedupSuppressionEntity>

    @Query("DELETE FROM dedup_suppression")
    suspend fun deleteAll()
}
