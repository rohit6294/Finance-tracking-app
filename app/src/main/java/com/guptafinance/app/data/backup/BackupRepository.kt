package com.guptafinance.app.data.backup

import com.guptafinance.app.data.AppDatabase
import com.guptafinance.app.data.TransactionRunner
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.data.repo.SettingsRepository
import com.guptafinance.app.domain.model.Direction
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.domain.time.zone
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * Export and restore, which for this app is the entire disaster-recovery story.
 *
 * The user asked for three things that pull in the same direction: *"fully offline, no cloud"*,
 * *"fingerprint / PIN lock"*, and *"export / restore backup"*. The first two mean nothing leaves
 * the phone and nothing is recoverable from a server. `allowBackup="false"` in the manifest
 * closes the last door — Android's own auto-backup will not copy the database either. So a file
 * the user writes deliberately is the only copy of their ledger that can outlive the phone, and
 * everything here exists to make writing and reading that file boring and reliable.
 *
 * ### Two exports, for two different jobs
 *
 * [exportJson] is the backup: complete, restorable, and not meant to be read by a human.
 * [exportCsv] is the ledger as a spreadsheet, which is what someone actually wants when they
 * say "I'd like to look at my data" — sortable, pivotable, and openable on a laptop with
 * nothing installed. Trying to make one file serve both purposes would produce a JSON document
 * nobody can read and a CSV that cannot restore.
 *
 * ### Restore replaces, and only replaces
 *
 * There is no merge. Thirteen tables reference each other by primary key — a transaction points
 * at a category, a split share points at a person and a receivable transaction, a rule points at
 * both — and merging two ledgers means remapping every one of those ids consistently. Get one
 * wrong and the restore succeeds while quietly attaching a year of groceries to the wrong
 * category, or pointing a split share at a stranger. That failure is silent, and it is
 * discovered months later.
 *
 * Replace has none of that: ids are written back exactly as exported, so every reference still
 * points where it did. It answers the question a backup is actually for — *put my phone back the
 * way it was* — and it is honest about the cost, which is that whatever is on the device now is
 * gone. [inspect] exists so the user is told what they are about to trade before they trade it.
 *
 * ### The caller owns the stream
 *
 * Every method here writes or reads and then flushes, without closing. The streams come from the
 * Storage Access Framework, where the `Uri` and its lifetime belong to the screen that asked the
 * user to pick a file. Two notes for that caller: open output streams with mode **`"wt"`**, not
 * `"w"` — plain `"w"` is not required to truncate, so overwriting a previous larger backup can
 * leave trailing bytes and produce a file that no longer parses — and open a *fresh* stream for
 * [inspect] and [restore], since a consumed `InputStream` cannot be rewound.
 */
class BackupRepository(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val transactions: TransactionRunner,
    private val appVersionName: String,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    sealed interface ExportResult {
        data class Done(val bytesWritten: Long, val rows: Int) : ExportResult
        data class Failed(val reason: String) : ExportResult
    }

    /** What a file says about itself, read before anything is destroyed. */
    sealed interface Inspection {
        data class Readable(
            val exportedAt: Long,
            val appVersionName: String,
            val rows: Int,
            val transactionCount: Int,
            val peopleCount: Int,
            val includesMessages: Boolean,
        ) : Inspection

        /** Written by a newer build whose format this one does not understand. */
        data class TooNew(val fileFormatVersion: Int) : Inspection

        data class Unreadable(val reason: String) : Inspection
    }

    sealed interface RestoreResult {
        data class Done(val rows: Int, val transactionCount: Int) : RestoreResult
        data class TooNew(val fileFormatVersion: Int) : RestoreResult
        data class Unreadable(val reason: String) : RestoreResult

        /**
         * The file parsed but holds no rows.
         *
         * Refused rather than applied. Restoring nothing over something is indistinguishable
         * from a wipe, and a user who wanted a wipe would have asked for one.
         */
        data object EmptyFile : RestoreResult
    }

    // ------------------------------------------------------------------------ export

    /**
     * Writes the whole database as JSON.
     *
     * @param includeMessages carry the verbatim SMS and notification bodies. Off by default,
     *   and both reasons matter: those bodies are the most sensitive text the app holds — bank
     *   names, account digits, who was paid — and they are also the bulk of its size. A backup
     *   without them restores every rupee of history; what it loses is the ability to re-run a
     *   future parser fix over old messages.
     */
    suspend fun exportJson(
        out: OutputStream,
        includeMessages: Boolean = false,
    ): ExportResult = withContext(io) {
        try {
            val file = snapshot(includeMessages)
            // Encoded to a String rather than streamed: a personal ledger is thousands of rows,
            // so the document is measured in megabytes at worst, and holding it briefly costs
            // less than depending on an experimental streaming API for the one code path that
            // absolutely must not fail.
            val bytes = json.encodeToString(file).toByteArray(Charsets.UTF_8)
            out.write(bytes)
            out.flush()
            settings.markBackedUp(now())
            ExportResult.Done(bytes.size.toLong(), file.rowCount)
        } catch (e: IOException) {
            ExportResult.Failed(e.message ?: "could not write the backup file")
        } catch (e: SerializationException) {
            ExportResult.Failed(e.message ?: "could not encode the backup")
        }
    }

    /**
     * Writes the ledger as a spreadsheet-ready CSV.
     *
     * Every row is included, PENDING and IGNORED alike, with a Status column — filtering is
     * something a spreadsheet does well, and an export that silently dropped rows would make
     * the totals disagree with the app for reasons the user cannot see.
     */
    suspend fun exportCsv(out: OutputStream): ExportResult = withContext(io) {
        try {
            val document = buildCsv()
            val bytes = document.text.toByteArray(Charsets.UTF_8)
            // The BOM is there for Excel, which otherwise reads a UTF-8 CSV as the system
            // codepage and turns every ₹ and every category emoji into mojibake.
            out.write(UTF8_BOM)
            out.write(bytes)
            out.flush()
            ExportResult.Done((bytes.size + UTF8_BOM.size).toLong(), document.rows)
        } catch (e: IOException) {
            ExportResult.Failed(e.message ?: "could not write the CSV file")
        }
    }

    /**
     * Reads every table inside one transaction.
     *
     * Without it an SMS arriving mid-export could be written into the transactions list after
     * the captured-message list had already been read past, producing a file whose transaction
     * refers to a message that is not in it. Consistency of a backup is not negotiable; a few
     * hundred milliseconds of a held read lock is.
     */
    private suspend fun snapshot(includeMessages: Boolean): BackupFile {
        val current = settings.current()
        return transactions.inTransaction {
            BackupFile(
                app = BackupFile.MAGIC,
                formatVersion = BackupFile.FORMAT_VERSION,
                exportedAt = now(),
                schemaVersion = AppDatabase.SCHEMA_VERSION,
                appVersionName = appVersionName,
                includesMessages = includeMessages,
                people = db.personDao().allForExport(),
                aliases = db.personAliasDao().allForExport(),
                categories = db.categoryDao().allForExport(),
                accounts = db.accountDao().allForExport(),
                transactions = db.txnDao().allForExport(),
                periods = db.monthlyPeriodDao().allForExport(),
                budgets = db.budgetDao().allForExport(),
                recurring = db.recurringDao().allForExport(),
                splitBills = db.splitDao().allBillsForExport(),
                splitShares = db.splitDao().allSharesForExport(),
                rules = db.ruleDao().allForExport(),
                suppressions = db.dedupSuppressionDao().allForExport(),
                messages = if (includeMessages) {
                    db.capturedMessageDao().allForExport()
                } else {
                    emptyList()
                },
                settings = SettingsSnapshot.of(current),
            )
        }
    }

    // ------------------------------------------------------------------------ inspect

    /**
     * Reads a file's header without touching the database.
     *
     * The restore screen needs this. "Replace everything with a backup" is a destructive,
     * irreversible action, and the only way to make it safe is to let the user see what is in
     * the file first — 412 transactions from last Tuesday is a different decision from 3
     * transactions from a test export.
     */
    suspend fun inspect(input: InputStream): Inspection = withContext(io) {
        val text = readText(input) ?: return@withContext Inspection.Unreadable("could not read the file")
        when (val parsed = parse(text)) {
            is Parsed.Bad -> Inspection.Unreadable(parsed.reason)
            is Parsed.TooNew -> Inspection.TooNew(parsed.fileFormatVersion)
            is Parsed.Ok -> Inspection.Readable(
                exportedAt = parsed.file.exportedAt,
                appVersionName = parsed.file.appVersionName,
                rows = parsed.file.rowCount,
                transactionCount = parsed.file.transactions.size,
                peopleCount = parsed.file.people.size,
                includesMessages = parsed.file.includesMessages,
            )
        }
    }

    // ------------------------------------------------------------------------ restore

    /**
     * Replaces the entire database with the contents of [input].
     *
     * The wipe and the reinsert are one transaction, which is the only arrangement that cannot
     * leave a half-restored ledger. A crash, a killed process or a malformed row anywhere in
     * the file rolls the whole thing back and the user still has what they had — a worse outcome
     * than a successful restore, and a far better one than a database containing the categories
     * from the backup and the transactions from before it.
     *
     * Preferences are applied after the transaction commits, because DataStore is a separate
     * file with its own atomicity and cannot join a SQLite transaction. If the process dies in
     * that gap the ledger is correct and the reminder time is stale, which is the right way
     * round for those two to fail.
     */
    suspend fun restore(input: InputStream): RestoreResult = withContext(io) {
        val text = readText(input) ?: return@withContext RestoreResult.Unreadable("could not read the file")

        val file = when (val parsed = parse(text)) {
            is Parsed.Bad -> return@withContext RestoreResult.Unreadable(parsed.reason)
            is Parsed.TooNew -> return@withContext RestoreResult.TooNew(parsed.fileFormatVersion)
            is Parsed.Ok -> parsed.file
        }

        if (file.isEmpty) return@withContext RestoreResult.EmptyFile

        transactions.inTransaction {
            wipe()
            insert(file)
        }

        file.settings?.let { applySettings(it) }

        RestoreResult.Done(rows = file.rowCount, transactionCount = file.transactions.size)
    }

    /**
     * Empties every table, children before parents.
     *
     * `person_alias` is the only real foreign key in the schema, so it is the only ordering
     * constraint that SQLite will enforce. The rest of the order is for a reader's benefit
     * rather than the engine's.
     */
    private suspend fun wipe() {
        db.personAliasDao().deleteAll()
        db.splitDao().deleteAllShares()
        db.splitDao().deleteAllBills()
        db.txnDao().deleteAll()
        db.budgetDao().deleteAll()
        db.recurringDao().deleteAll()
        db.monthlyPeriodDao().deleteAll()
        db.capturedMessageDao().deleteAll()
        db.ruleDao().deleteAll()
        db.dedupSuppressionDao().deleteAll()
        db.categoryDao().deleteAll()
        db.accountDao().deleteAll()
        db.personDao().deleteAll()
    }

    /**
     * Writes every row back with the id it was exported under.
     *
     * That is the whole reason this is a replace rather than a merge: an `@Insert` with a
     * non-zero primary key inserts *at* that key, so every soft reference in the file —
     * `txn.categoryId`, `split_share.personId`, `rule.suggestedPersonId` — still resolves to
     * the same row it did on the old phone, with nothing remapped and nothing to get wrong.
     *
     * People come first because the alias table has a foreign key to them. The single-row loops
     * are not an oversight: those DAOs have no list insert, and adding one purely for a restore
     * would mean a method on the day-to-day interface that only this file ever calls.
     */
    private suspend fun insert(file: BackupFile) {
        val people = db.personDao()
        for (person in file.people) people.insert(person)
        db.personAliasDao().insertAll(file.aliases)
        db.categoryDao().insertAll(file.categories)
        db.accountDao().insertAll(file.accounts)
        db.txnDao().insertAll(file.transactions)

        val periods = db.monthlyPeriodDao()
        for (period in file.periods) periods.insertIfNew(period)

        val budgets = db.budgetDao()
        for (budget in file.budgets) budgets.upsert(budget)

        val recurring = db.recurringDao()
        for (item in file.recurring) recurring.insert(item)

        val splits = db.splitDao()
        for (bill in file.splitBills) splits.insertBill(bill)
        splits.insertShares(file.splitShares)

        val rules = db.ruleDao()
        for (rule in file.rules) rules.upsert(rule)

        val suppressions = db.dedupSuppressionDao()
        for (suppression in file.suppressions) suppressions.insert(suppression)

        val messages = db.capturedMessageDao()
        for (message in file.messages) messages.insertIfNew(message)
    }

    private suspend fun applySettings(snapshot: SettingsSnapshot) {
        settings.setSmsCapture(snapshot.smsCaptureEnabled)
        settings.setNotificationCapture(snapshot.notificationCaptureEnabled)
        settings.setAppLock(snapshot.appLockEnabled)
        settings.setLockGraceSeconds(snapshot.appLockGraceSeconds)
        settings.setReviewReminder(snapshot.reviewReminderEnabled)
        settings.setReminderTime(snapshot.reminderHour, snapshot.reminderMinute)
        settings.setBudgetAlerts(snapshot.budgetAlertsEnabled)
        settings.setTheme(snapshot.themeChoice())
        // Restored onto a fresh install, this is what stops onboarding from running over a
        // ledger that already has five years in it.
        settings.setSetupComplete(snapshot.hasCompletedSetup)
    }

    // ------------------------------------------------------------------------ parsing

    private sealed interface Parsed {
        data class Ok(val file: BackupFile) : Parsed
        data class TooNew(val fileFormatVersion: Int) : Parsed
        data class Bad(val reason: String) : Parsed
    }

    private fun parse(text: String): Parsed {
        val file = try {
            json.decodeFromString<BackupFile>(text)
        } catch (e: SerializationException) {
            // Covers a truncated file, a different app's JSON, and anything that is not JSON
            // at all. The user-facing wording stays vague on purpose: the exception message is
            // about character offsets and discriminators, which tells them nothing they can act
            // on, and the only useful next step is "pick a different file".
            return Parsed.Bad("this does not look like a Gupta Finance backup")
        } catch (e: IllegalArgumentException) {
            return Parsed.Bad("this backup file is damaged")
        }

        if (file.app != BackupFile.MAGIC) {
            return Parsed.Bad("this file was written by a different app")
        }
        if (file.formatVersion > BackupFile.FORMAT_VERSION) {
            return Parsed.TooNew(file.formatVersion)
        }
        return Parsed.Ok(file)
    }

    private fun readText(input: InputStream): String? = try {
        input.bufferedReader(Charsets.UTF_8).readText().removePrefix(BOM_CHAR)
    } catch (e: IOException) {
        null
    }

    // ---------------------------------------------------------------------------- csv

    private suspend fun buildCsv(): CsvDocument {
        // Lookup maps rather than a join: the whole point of a CSV is readable labels, and
        // resolving three ids per row against a few dozen categories in memory is cheaper than
        // teaching the DAO a reporting query that exists for one export.
        val (rows, people, categories, accounts) = transactions.inTransaction {
            CsvSource(
                rows = db.txnDao().allForExport(),
                people = db.personDao().allForExport().associateBy { it.id },
                categories = db.categoryDao().allForExport().associateBy { it.id },
                accounts = db.accountDao().allForExport().associateBy { it.id },
            )
        }

        // Chronological, not by id. The insert order of a captured ledger is the order messages
        // arrived, which is close to but not the same as the order the money moved.
        val ordered = rows.sortedBy { it.occurredAt }

        val text = buildString {
            append(CSV_HEADER.joinToString(","))
            append(CSV_LINE_END)
            for (txn in ordered) {
                append(csvRow(txn, people, categories, accounts))
                append(CSV_LINE_END)
            }
        }
        return CsvDocument(text, ordered.size)
    }

    private data class CsvDocument(val text: String, val rows: Int)

    private data class CsvSource(
        val rows: List<TxnEntity>,
        val people: Map<Long, PersonEntity>,
        val categories: Map<Long, CategoryEntity>,
        val accounts: Map<Long, AccountEntity>,
    )

    private fun csvRow(
        txn: TxnEntity,
        people: Map<Long, PersonEntity>,
        categories: Map<Long, CategoryEntity>,
        accounts: Map<Long, AccountEntity>,
    ): String {
        val signed = if (txn.type.direction == Direction.OUT) -txn.amountPaise else txn.amountPaise
        return listOf(
            csvDate.format(Instant.ofEpochMilli(txn.occurredAt).atZone(zone())),
            txn.type.label,
            txn.type.direction.name,
            rupees(txn.amountPaise),
            rupees(signed),
            txn.categoryId?.let { categories[it]?.name }.orEmpty(),
            txn.personId?.let { people[it]?.name }.orEmpty(),
            txn.accountId?.let { accounts[it]?.name }.orEmpty(),
            txn.note.orEmpty(),
            txn.counterpartyRaw.orEmpty(),
            txn.refNumber.orEmpty(),
            txn.status.name,
            txn.sourceKind.name,
        ).joinToString(",") { field -> csvField(field) }
    }

    /**
     * Rupees as a plain decimal: `1234.56`, never `₹1,234.56`.
     *
     * Built from integer division rather than formatted from a Double, for the same reason the
     * app stores paise in the first place. Grouping separators and currency symbols are left
     * out because this column exists to be summed — a spreadsheet reading a comma-separated
     * file will not reliably parse a number containing commas, whatever the quoting.
     */
    private fun rupees(paise: Long): String {
        val sign = if (paise < 0) "-" else ""
        val magnitude = abs(paise)
        val whole = magnitude / 100
        val fraction = (magnitude % 100).toString().padStart(2, '0')
        return "$sign$whole.$fraction"
    }

    /**
     * One CSV field: quoted per RFC 4180, and defanged for spreadsheets.
     *
     * The leading apostrophe on a field starting with `=`, `+`, `-` or `@` is not paranoia
     * about the user's own notes. Counterparty text comes from SMS, which means it comes from
     * whoever sent the message — a spam sender can put `=HYPERLINK(...)` in a message body,
     * and without this that string is a live formula the moment the export is opened in Excel.
     * Only text fields go through here; the amount columns are generated numerically.
     */
    private fun csvField(value: String): String {
        val defanged = if (value.isNotEmpty() && value.first() in FORMULA_TRIGGERS) {
            "'$value"
        } else {
            value
        }
        val needsQuoting = defanged.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuoting) "\"${defanged.replace("\"", "\"\"")}\"" else defanged
    }
    // ----------------------------------------------------------------------- filenames

    /**
     * A dated default filename, so a folder of backups sorts chronologically and one export
     * never silently overwrites yesterday's.
     */
    fun suggestedJsonName(): String = "gupta-finance-backup-${today()}.json"

    fun suggestedCsvName(): String = "gupta-finance-transactions-${today()}.csv"

    private fun today(): String = Days.localDate(now()).toString()

    private companion object {
        val json = Json {
            // Not pretty-printed. Indentation would multiply the size of a document nobody
            // reads by hand, and the CSV export is what exists for looking at.
            prettyPrint = false
            // A field equal to its default is omitted, which on entities that are mostly
            // nullable columns is most of them.
            encodeDefaults = false
            explicitNulls = false
            // A file from a later version that added a column still restores everything this
            // version understands, instead of refusing outright.
            ignoreUnknownKeys = true
        }

        val CSV_HEADER = listOf(
            "Date", "Type", "Direction", "Amount", "Signed Amount",
            "Category", "Person", "Account", "Note", "Counterparty",
            "Reference", "Status", "Source",
        )

        /** RFC 4180 says CRLF, and it is also what keeps Excel from running lines together. */
        const val CSV_LINE_END = "\r\n"

        /**
         * Sortable and unambiguous, unlike the app's own "Yesterday, 7:32 pm" labels. A
         * spreadsheet has to be able to parse this column back into a date.
         */
        val csvDate: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        /**
         * The same bytes as [UTF8_BOM], as the single character a Reader decodes them into.
         *
         * Written as an escape rather than the literal character, which is invisible in an
         * editor and would look like an empty string to anyone reading this file.
         */
        const val BOM_CHAR = "\uFEFF"

        /**
         * Leading characters a spreadsheet reads as the start of a formula.
         *
         * A String rather than a CharArray so `in` resolves to plain
         * [CharSequence.contains] — no array-membership overload to get wrong.
         */
        const val FORMULA_TRIGGERS = "=+-@\t\r"
    }
}
