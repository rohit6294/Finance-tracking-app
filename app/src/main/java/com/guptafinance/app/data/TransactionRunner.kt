package com.guptafinance.app.data

import androidx.room.RoomDatabase
import androidx.room.withTransaction

/**
 * Runs a block of database work atomically.
 *
 * This exists so the ingest and confirm flows can be atomic without importing Room into
 * the domain layer. Those flows write several tables in sequence and a partial write is
 * not merely untidy, it is unrecoverable: `captured_message` claims a message's hash to
 * guarantee it is never processed twice, so if the process dies after the hash is
 * claimed but before the transaction row is written, redelivery is a no-op and the
 * payment is gone with nothing to indicate it ever existed.
 *
 * A plain interface rather than a `fun interface` because the method is generic, and
 * Kotlin cannot SAM-convert a lambda into a generic method. Unit tests substitute an
 * implementation that just calls the block.
 */
interface TransactionRunner {
    suspend fun <T> inTransaction(block: suspend () -> T): T
}

/**
 * The real implementation.
 *
 * `withTransaction` rather than `runInTransaction` because the blocks are suspending: it
 * confines the whole block to Room's own transaction dispatcher, so a `suspend` call
 * inside cannot be resumed on a different thread than the one holding the transaction —
 * which is how a coroutine ends up deadlocked against its own database lock.
 */
class RoomTransactionRunner(private val database: RoomDatabase) : TransactionRunner {
    override suspend fun <T> inTransaction(block: suspend () -> T): T =
        database.withTransaction(block)
}
