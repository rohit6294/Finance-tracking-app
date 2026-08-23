package com.guptafinance.app.data.backup

import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.BudgetEntity
import com.guptafinance.app.data.entity.CapturedMessageEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.DedupSuppressionEntity
import com.guptafinance.app.data.entity.MonthlyPeriodEntity
import com.guptafinance.app.data.entity.PersonAliasEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.entity.RecurringExpectedEntity
import com.guptafinance.app.data.entity.RuleEntity
import com.guptafinance.app.data.entity.SplitBillEntity
import com.guptafinance.app.data.entity.SplitShareEntity
import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.data.repo.AppSettings
import com.guptafinance.app.data.repo.ThemeChoice
import kotlinx.serialization.Serializable

/**
 * The on-disk backup format: one JSON document holding every table.
 *
 * The app is offline by design — there is no `INTERNET` permission and no account — and
 * `allowBackup="false"` means Android's own cloud backup will never touch it either. That
 * makes this file the *only* way a ledger survives a lost phone, a factory reset or a
 * reinstall, so it carries everything rather than a curated subset.
 *
 * ### Why the Room entities are serialized directly
 *
 * The obvious alternative is a set of DTOs with mapping functions in both directions. For
 * thirteen tables that is several hundred lines of purely mechanical code, and every one of
 * those lines is a place to forget a field — which does not fail the build, does not fail a
 * test that only checks the fields you remembered, and shows up as a column of silently
 * missing data the day someone actually restores a backup. Serializing the entities removes
 * that whole class of bug.
 *
 * The cost is real and worth stating: **this file format is coupled to the database schema.**
 * Renaming an entity property renames a JSON key, so a file written by an older build would
 * quietly lose that column on restore. [formatVersion] is the guard. Any schema change that
 * alters an existing property's name or meaning must bump it, and the reader must then handle
 * the older shape explicitly instead of relying on kotlinx's defaults to paper over it.
 *
 * Adding a *new* property with a default is safe in both directions and needs no bump: an old
 * file simply omits it and the default applies.
 */
@Serializable
data class BackupFile(
    /**
     * Identifies the file as this app's backup, and it has no default on purpose.
     *
     * Every table below defaults to empty, which makes an otherwise-valid `{}` decode into a
     * perfectly well-formed backup containing nothing at all — and since restore replaces the
     * database, restoring that would erase the ledger and put nothing back. Requiring this
     * field means an unrelated JSON file fails to parse instead of parsing into a wipe.
     */
    val app: String,
    val formatVersion: Int,
    val exportedAt: Long,

    /** Room's schema version at export time, so a future reader knows what it is looking at. */
    val schemaVersion: Int = 0,
    val appVersionName: String = "",

    /**
     * Whether [messages] carries the raw SMS and notification text.
     *
     * Recorded because a file without it is not a full restore — the re-parse sweep has
     * nothing to re-read — and the user should be able to tell which kind they are holding.
     */
    val includesMessages: Boolean = false,

    val people: List<PersonEntity> = emptyList(),
    val aliases: List<PersonAliasEntity> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val transactions: List<TxnEntity> = emptyList(),
    val periods: List<MonthlyPeriodEntity> = emptyList(),
    val budgets: List<BudgetEntity> = emptyList(),
    val recurring: List<RecurringExpectedEntity> = emptyList(),
    val splitBills: List<SplitBillEntity> = emptyList(),
    val splitShares: List<SplitShareEntity> = emptyList(),
    val rules: List<RuleEntity> = emptyList(),
    val suppressions: List<DedupSuppressionEntity> = emptyList(),
    val messages: List<CapturedMessageEntity> = emptyList(),

    val settings: SettingsSnapshot? = null,
) {

    /**
     * Total rows in the file.
     *
     * A computed property with no backing field, so kotlinx does not serialize it — a stored
     * count could disagree with the lists beside it, and then which one is the truth?
     */
    val rowCount: Int
        get() = people.size + aliases.size + categories.size + accounts.size +
            transactions.size + periods.size + budgets.size + recurring.size +
            splitBills.size + splitShares.size + rules.size + suppressions.size + messages.size

    val isEmpty: Boolean get() = rowCount == 0

    companion object {
        const val MAGIC = "gupta-finance"

        /** Bumped only by a schema change that renames or repurposes an existing column. */
        const val FORMAT_VERSION = 1
    }
}

/**
 * The preferences worth carrying to a new phone.
 *
 * Deliberately not all of [AppSettings]. The timestamps in there — when the inbox was last
 * reviewed, when contacts were last synced, when the last backup ran — describe the history of
 * *a device*, not the user's data. Restoring "last backed up three months ago" onto a phone
 * that was set up ten minutes ago would be a lie the settings screen then repeats.
 *
 * [theme] is a plain string rather than the [ThemeChoice] enum so a value written by a later
 * version, with a case this build has never heard of, falls back to SYSTEM instead of failing
 * the whole restore over a colour scheme.
 */
@Serializable
data class SettingsSnapshot(
    val smsCaptureEnabled: Boolean = true,
    val notificationCaptureEnabled: Boolean = true,
    val appLockEnabled: Boolean = false,
    val appLockGraceSeconds: Int = AppSettings.DEFAULT_LOCK_GRACE_SECONDS,
    val reviewReminderEnabled: Boolean = true,
    val reminderHour: Int = AppSettings.DEFAULT_REMINDER_HOUR,
    val reminderMinute: Int = AppSettings.DEFAULT_REMINDER_MINUTE,
    val budgetAlertsEnabled: Boolean = true,
    val theme: String = ThemeChoice.SYSTEM.name,
    val hasCompletedSetup: Boolean = false,
) {
    fun themeChoice(): ThemeChoice = ThemeChoice.from(theme)

    companion object {
        fun of(settings: AppSettings): SettingsSnapshot = SettingsSnapshot(
            smsCaptureEnabled = settings.smsCaptureEnabled,
            notificationCaptureEnabled = settings.notificationCaptureEnabled,
            appLockEnabled = settings.appLockEnabled,
            appLockGraceSeconds = settings.appLockGraceSeconds,
            reviewReminderEnabled = settings.reviewReminderEnabled,
            reminderHour = settings.reminderHour,
            reminderMinute = settings.reminderMinute,
            budgetAlertsEnabled = settings.budgetAlertsEnabled,
            theme = settings.theme.name,
            hasCompletedSetup = settings.hasCompletedSetup,
        )
    }
}
