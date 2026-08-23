package com.guptafinance.app.data.repo

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.guptafinance.app.domain.time.Days
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The DataStore backing [SettingsRepository]. One per process, as the delegate requires. */
internal val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Which colour scheme to use, when the user does not want to follow the system. */
enum class ThemeChoice {
    SYSTEM,
    LIGHT,
    DARK,
    ;

    companion object {
        fun from(name: String?): ThemeChoice =
            entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}

/**
 * Everything the settings screen can change, in one object.
 *
 * Exposed as a single snapshot rather than a dozen separate flows because almost every
 * consumer wants several of these at once — the home screen needs the theme and the review
 * reminder state, the lock gate needs two of them — and collecting six flows to build one
 * screen means six recompositions on startup instead of one.
 */
data class AppSettings(
    val smsCaptureEnabled: Boolean = true,
    val notificationCaptureEnabled: Boolean = true,
    val appLockEnabled: Boolean = false,
    val appLockGraceSeconds: Int = DEFAULT_LOCK_GRACE_SECONDS,
    val reviewReminderEnabled: Boolean = true,
    val reminderHour: Int = DEFAULT_REMINDER_HOUR,
    val reminderMinute: Int = DEFAULT_REMINDER_MINUTE,
    val budgetAlertsEnabled: Boolean = true,
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val hasCompletedSetup: Boolean = false,
    val lastReviewedAt: Long = 0L,
    val lastContactSyncAt: Long = 0L,
    val lastBackupAt: Long = 0L,
) {
    /** True when the review inbox has not been opened today. Drives the reminder copy. */
    fun reviewedToday(nowMillis: Long): Boolean =
        lastReviewedAt > 0L && Days.startOfDay(lastReviewedAt) == Days.startOfDay(nowMillis)

    companion object {
        /**
         * 9 pm. Late enough that the day's spending has happened, early enough that the
         * user is still awake to deal with it.
         */
        const val DEFAULT_REMINDER_HOUR = 21
        const val DEFAULT_REMINDER_MINUTE = 0

        /**
         * How long the app may be backgrounded before it locks again.
         *
         * Zero would be the strictest setting and the reason people turn app locks off:
         * switching to the SMS app to check an amount and coming back should not demand a
         * fingerprint. A minute covers that without leaving the ledger open on a desk.
         */
        const val DEFAULT_LOCK_GRACE_SECONDS = 60
    }
}

/**
 * User preferences, on disk, in this app only.
 *
 * DataStore rather than SharedPreferences because every read here happens on a screen that
 * is already collecting flows, and the migration cost is zero for a new app. Nothing in here
 * is a secret: there is no PIN, no password and no token.
 *
 * That last point is deliberate. [AppSettings.appLockEnabled] turns on a
 * `BiometricPrompt` with device-credential fallback, which authenticates against the
 * *device's* fingerprint and PIN. The app never sees, stores or verifies a credential of its
 * own — so there is nothing here to leak, nothing to hash, and no way for a forgotten
 * app-specific PIN to lock the user out of their own ledger.
 */
class SettingsRepository(
    private val store: DataStore<Preferences>,
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    private object Keys {
        val SMS_CAPTURE = booleanPreferencesKey("sms_capture_enabled")
        val NOTIFICATION_CAPTURE = booleanPreferencesKey("notification_capture_enabled")
        val APP_LOCK = booleanPreferencesKey("app_lock_enabled")
        val LOCK_GRACE = intPreferencesKey("app_lock_grace_seconds")
        val REVIEW_REMINDER = booleanPreferencesKey("review_reminder_enabled")
        val REMINDER_HOUR = intPreferencesKey("reminder_hour")
        val REMINDER_MINUTE = intPreferencesKey("reminder_minute")
        val BUDGET_ALERTS = booleanPreferencesKey("budget_alerts_enabled")
        val THEME = stringPreferencesKey("theme")
        val SETUP_DONE = booleanPreferencesKey("setup_complete")
        val LAST_REVIEWED = longPreferencesKey("last_reviewed_at")
        val LAST_CONTACT_SYNC = longPreferencesKey("last_contact_sync_at")
        val LAST_BACKUP = longPreferencesKey("last_backup_at")
    }

    val settings: Flow<AppSettings> = store.data.map { prefs ->
        val defaults = AppSettings()
        AppSettings(
            smsCaptureEnabled = prefs[Keys.SMS_CAPTURE] ?: defaults.smsCaptureEnabled,
            notificationCaptureEnabled =
                prefs[Keys.NOTIFICATION_CAPTURE] ?: defaults.notificationCaptureEnabled,
            appLockEnabled = prefs[Keys.APP_LOCK] ?: defaults.appLockEnabled,
            appLockGraceSeconds = prefs[Keys.LOCK_GRACE] ?: defaults.appLockGraceSeconds,
            reviewReminderEnabled = prefs[Keys.REVIEW_REMINDER] ?: defaults.reviewReminderEnabled,
            reminderHour = prefs[Keys.REMINDER_HOUR] ?: defaults.reminderHour,
            reminderMinute = prefs[Keys.REMINDER_MINUTE] ?: defaults.reminderMinute,
            budgetAlertsEnabled = prefs[Keys.BUDGET_ALERTS] ?: defaults.budgetAlertsEnabled,
            theme = ThemeChoice.from(prefs[Keys.THEME]),
            hasCompletedSetup = prefs[Keys.SETUP_DONE] ?: defaults.hasCompletedSetup,
            lastReviewedAt = prefs[Keys.LAST_REVIEWED] ?: defaults.lastReviewedAt,
            lastContactSyncAt = prefs[Keys.LAST_CONTACT_SYNC] ?: defaults.lastContactSyncAt,
            lastBackupAt = prefs[Keys.LAST_BACKUP] ?: defaults.lastBackupAt,
        )
    }

    /**
     * A one-shot read, for callers with no lifecycle to collect on.
     *
     * The reminder worker and the widget both need the current values once and then finish;
     * neither can hold a subscription open.
     */
    suspend fun current(): AppSettings = settings.first()

    suspend fun setSmsCapture(enabled: Boolean) = put(Keys.SMS_CAPTURE, enabled)

    suspend fun setNotificationCapture(enabled: Boolean) = put(Keys.NOTIFICATION_CAPTURE, enabled)

    suspend fun setAppLock(enabled: Boolean) = put(Keys.APP_LOCK, enabled)

    suspend fun setLockGraceSeconds(seconds: Int) =
        put(Keys.LOCK_GRACE, seconds.coerceIn(0, 3_600))

    suspend fun setReviewReminder(enabled: Boolean) = put(Keys.REVIEW_REMINDER, enabled)

    suspend fun setReminderTime(hour: Int, minute: Int) {
        store.edit { prefs ->
            prefs[Keys.REMINDER_HOUR] = hour.coerceIn(0, 23)
            prefs[Keys.REMINDER_MINUTE] = minute.coerceIn(0, 59)
        }
    }

    suspend fun setBudgetAlerts(enabled: Boolean) = put(Keys.BUDGET_ALERTS, enabled)

    suspend fun setTheme(choice: ThemeChoice) = put(Keys.THEME, choice.name)

    suspend fun setSetupComplete(complete: Boolean = true) = put(Keys.SETUP_DONE, complete)

    /**
     * Stamped when the user finishes working through the review inbox.
     *
     * Used to decide whether this evening's reminder is worth posting at all: nobody needs
     * to be told to review a list they cleared an hour ago.
     */
    suspend fun markReviewed(at: Long = now()) = put(Keys.LAST_REVIEWED, at)

    suspend fun markContactsSynced(at: Long = now()) = put(Keys.LAST_CONTACT_SYNC, at)

    suspend fun markBackedUp(at: Long = now()) = put(Keys.LAST_BACKUP, at)

    private suspend fun <T> put(key: Preferences.Key<T>, value: T) {
        store.edit { prefs -> prefs[key] = value }
    }
}
