package com.guptafinance.app.ui.settings

import android.Manifest
import android.app.TimePickerDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.BuildConfig
import com.guptafinance.app.capture.SmsReceiver
import com.guptafinance.app.data.backup.BackupRepository
import com.guptafinance.app.data.backup.BackupRepository.ExportResult
import com.guptafinance.app.data.backup.BackupRepository.Inspection
import com.guptafinance.app.data.backup.BackupRepository.RestoreResult
import com.guptafinance.app.data.contacts.ContactImporter
import com.guptafinance.app.data.repo.AppSettings
import com.guptafinance.app.data.repo.CaptureRepository
import com.guptafinance.app.data.repo.SettingsRepository
import com.guptafinance.app.data.repo.ThemeChoice
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.SectionHeader
import com.guptafinance.app.ui.vmFactory
import com.guptafinance.app.work.ReviewReminder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream

/** Transient screen state that is not a stored preference. */
data class SettingsScratch(
    val busy: Boolean = false,
    val message: String? = null,
    val pendingRestore: Inspection.Readable? = null,
    val reparseCandidates: Int = 0,
)

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val scratch: SettingsScratch = SettingsScratch(),
)

class SettingsViewModel(
    private val settingsRepo: SettingsRepository,
    private val capture: CaptureRepository,
    private val contacts: ContactImporter,
    private val backup: BackupRepository,
) : ViewModel() {

    private val scratch = MutableStateFlow(SettingsScratch())

    val state: StateFlow<SettingsUiState> = combine(
        settingsRepo.settings,
        scratch,
    ) { stored, transient ->
        SettingsUiState(settings = stored, scratch = transient)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    init {
        viewModelScope.launch {
            scratch.value = scratch.value.copy(reparseCandidates = capture.reparseCandidateCount())
        }
    }

    fun dismissMessage() { scratch.value = scratch.value.copy(message = null) }

    fun cancelRestore() { scratch.value = scratch.value.copy(pendingRestore = null) }

    fun setSmsCapture(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setSmsCapture(enabled) }
    }

    fun setNotificationCapture(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setNotificationCapture(enabled) }
    }

    fun setAppLock(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAppLock(enabled) }
    }

    fun setLockGrace(seconds: Int) {
        viewModelScope.launch { settingsRepo.setLockGraceSeconds(seconds) }
    }

    fun setReminder(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setReviewReminder(enabled) }
    }

    fun setReminderTime(hour: Int, minute: Int) {
        viewModelScope.launch { settingsRepo.setReminderTime(hour, minute) }
    }

    fun setBudgetAlerts(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setBudgetAlerts(enabled) }
    }

    fun setTheme(choice: ThemeChoice) {
        viewModelScope.launch { settingsRepo.setTheme(choice) }
    }

    fun syncContacts() {
        if (scratch.value.busy) return
        viewModelScope.launch {
            scratch.value = scratch.value.copy(busy = true)
            val text = when (val result = contacts.sync()) {
                is ContactImporter.SyncResult.Done -> {
                    settingsRepo.markContactsSynced()
                    "Added ${result.added}, updated ${result.updated}, learned " +
                        "${result.numbersLearned} numbers."
                }
                ContactImporter.SyncResult.PermissionDenied ->
                    "Contacts permission is needed to read your contact list."
                is ContactImporter.SyncResult.Failed ->
                    "Could not read contacts: ${result.reason}"
            }
            scratch.value = scratch.value.copy(busy = false, message = text)
        }
    }

    /**
     * Runs every stored message past the parser again.
     *
     * The point of keeping message text is that a parser gap found in July can be closed in
     * August and the July payments recovered. Nothing already confirmed is touched — only
     * messages that produced no entry are reconsidered.
     */
    fun reparseAll() {
        if (scratch.value.busy) return
        viewModelScope.launch {
            scratch.value = scratch.value.copy(busy = true)
            val summary = capture.reparseAll()
            scratch.value = scratch.value.copy(
                busy = false,
                reparseCandidates = capture.reparseCandidateCount(),
                message = if (summary.foundSomething) {
                    "Read ${summary.scanned} messages again and recovered " +
                        "${summary.recovered}. They are waiting in review. " +
                        "${summary.stillUnrecognized} still could not be read."
                } else {
                    "Read ${summary.scanned} messages again. Nothing new could be made sense " +
                        "of — ${summary.stillUnrecognized} are still unreadable and " +
                        "${summary.stillRejected} were not about money."
                },
            )
        }
    }

    fun exportJson(open: () -> OutputStream?) {
        runExport(open) { stream -> backup.exportJson(stream) }
    }

    fun exportCsv(open: () -> OutputStream?) {
        runExport(open) { stream -> backup.exportCsv(stream) }
    }

    private fun runExport(open: () -> OutputStream?, write: suspend (OutputStream) -> ExportResult) {
        if (scratch.value.busy) return
        viewModelScope.launch {
            scratch.value = scratch.value.copy(busy = true)
            val text = try {
                val stream = open()
                if (stream == null) {
                    "Could not open that file for writing."
                } else {
                    // use() closes the stream even when the writer throws, which matters here:
                    // a half-written backup left open would look like a complete one.
                    stream.use { out ->
                        when (val result = write(out)) {
                            is ExportResult.Done -> {
                                settingsRepo.markBackedUp()
                                "Saved ${result.rows} rows (${result.bytesWritten / 1024} KB)."
                            }
                            is ExportResult.Failed -> "Backup failed: ${result.reason}"
                        }
                    }
                }
            } catch (error: Exception) {
                "Backup failed: ${error.message ?: error.javaClass.simpleName}"
            }
            scratch.value = scratch.value.copy(busy = false, message = text)
        }
    }

    /** Reads a chosen file's header so the user can see what they are about to overwrite. */
    fun inspect(open: () -> InputStream?) {
        if (scratch.value.busy) return
        viewModelScope.launch {
            scratch.value = scratch.value.copy(busy = true)
            var readable: Inspection.Readable? = null
            val text = try {
                val stream = open()
                if (stream == null) {
                    "Could not open that file."
                } else {
                    when (val result = stream.use { backup.inspect(it) }) {
                        is Inspection.Readable -> {
                            readable = result
                            null
                        }
                        is Inspection.TooNew ->
                            "That backup was written by a newer version of the app " +
                                "(format ${result.fileFormatVersion}). Update the app first."
                        is Inspection.Unreadable ->
                            "That does not look like a Gupta Finance backup: ${result.reason}"
                    }
                }
            } catch (error: Exception) {
                "Could not read that file: ${error.message ?: error.javaClass.simpleName}"
            }
            scratch.value = scratch.value.copy(
                busy = false,
                message = text,
                pendingRestore = readable,
            )
        }
    }

    fun restore(open: () -> InputStream?) {
        if (scratch.value.busy) return
        viewModelScope.launch {
            scratch.value = scratch.value.copy(busy = true, pendingRestore = null)
            val text = try {
                val stream = open()
                if (stream == null) {
                    "Could not open that file."
                } else {
                    when (val result = stream.use { backup.restore(it) }) {
                        is RestoreResult.Done ->
                            "Restored ${result.transactionCount} entries from ${result.rows} rows."
                        is RestoreResult.TooNew ->
                            "That backup was written by a newer version of the app " +
                                "(format ${result.fileFormatVersion}). Nothing was changed."
                        is RestoreResult.Unreadable ->
                            "Could not restore: ${result.reason}. Nothing was changed."
                        RestoreResult.EmptyFile ->
                            "That backup has no rows in it, so it was refused. Nothing was changed."
                    }
                }
            } catch (error: Exception) {
                "Could not restore: ${error.message ?: error.javaClass.simpleName}"
            }
            scratch.value = scratch.value.copy(busy = false, message = text)
        }
    }

    fun suggestedJsonName(): String = backup.suggestedJsonName()

    fun suggestedCsvName(): String = backup.suggestedCsvName()
}

/**
 * Everything the user can change, and every switch that decides what the app is allowed to read.
 *
 * The capture switches are deliberately at the top and worded as permissions rather than
 * features: this app reads bank SMS, and the person using it should never have to go looking for
 * where that is turned off.
 */
@Composable
fun SettingsScreen(
    onOpenCategories: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenMessages: () -> Unit,
    onOpenRules: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val vm: SettingsViewModel = viewModel(
        factory = vmFactory {
            SettingsViewModel(
                settingsRepo = container.settings,
                capture = container.capture,
                contacts = container.contacts,
                backup = container.backup,
            )
        },
    )
    val state by vm.state.collectAsState()
    val settings = state.settings
    val scratch = state.scratch

    // The chosen file has to be reopened for the actual restore: inspect() consumes the stream
    // it is given, and a consumed stream cannot be rewound.
    var restoreUri by remember { mutableStateOf<Uri?>(null) }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            setSmsReceiverEnabled(context, true)
            vm.setSmsCapture(true)
        }
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) vm.syncContacts() }

    // Android 13+ leaves notifications off until this runtime permission is granted.
    // Ask only when a feature that needs the daily worker has just been enabled.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val jsonExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            vm.exportJson { context.contentResolver.openOutputStream(uri, "wt") }
        }
    }

    val csvExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri != null) {
            vm.exportCsv { context.contentResolver.openOutputStream(uri, "wt") }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            restoreUri = uri
            vm.inspect { context.contentResolver.openInputStream(uri) }
        }
    }

    scratch.message?.let { message ->
        AlertDialog(
            onDismissRequest = vm::dismissMessage,
            title = { Text("Gupta Finance") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = vm::dismissMessage) { Text("OK") } },
        )
    }

    scratch.pendingRestore?.let { inspection ->
        AlertDialog(
            onDismissRequest = vm::cancelRestore,
            title = { Text("Replace everything with this backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Taken on ${Days.stamp(inspection.exportedAt)} by app version " +
                            "${inspection.appVersionName}.",
                    )
                    Text(
                        "${inspection.transactionCount} entries · ${inspection.peopleCount} " +
                            "people · ${inspection.rows} rows in total" +
                            if (inspection.includesMessages) " · includes message text" else "",
                    )
                    Text(
                        text = "Everything currently in the app is deleted and replaced. This " +
                            "cannot be undone, so export a backup of what you have now if you " +
                            "are not sure.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val uri = restoreUri
                        if (uri != null) {
                            vm.restore { context.contentResolver.openInputStream(uri) }
                        }
                    },
                ) { Text("Replace", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = vm::cancelRestore) { Text("Cancel") } },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {

        if (scratch.busy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                CircularProgressIndicator()
                Text("Working…", modifier = Modifier.padding(start = 12.dp))
            }
        }

        SectionHeader("Automatic capture")

        SwitchRow(
            title = "Read bank SMS",
            subtitle = "Payment alerts from your bank are read on the phone and turned into " +
                "entries you confirm. Nothing is sent anywhere.",
            checked = settings.smsCaptureEnabled,
            onCheckedChange = { wanted ->
                if (!wanted) {
                    setSmsReceiverEnabled(context, false)
                    vm.setSmsCapture(false)
                } else if (hasSmsPermission(context)) {
                    setSmsReceiverEnabled(context, true)
                    vm.setSmsCapture(true)
                } else {
                    smsPermissionLauncher.launch(Manifest.permission.RECEIVE_SMS)
                }
            },
        )

        SwitchRow(
            title = "Read payment app notifications",
            subtitle = "PhonePe, Google Pay, Paytm and BHIM only. Needs notification access, " +
                "which Android only lets you grant in system settings.",
            checked = settings.notificationCaptureEnabled,
            onCheckedChange = vm::setNotificationCapture,
        )

        val listenerOn = hasNotificationAccess(context)
        ActionRow(
            title = if (listenerOn) "Notification access is on" else "Grant notification access",
            subtitle = if (listenerOn) {
                "Tap to review it in system settings."
            } else {
                "Without this, payments made inside a UPI app are only caught if your bank " +
                    "also sends an SMS."
            },
            onClick = {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                    )
                }
            },
        )

        ActionRow(
            title = "Read every message again",
            subtitle = if (scratch.reparseCandidates > 0) {
                "${scratch.reparseCandidates} stored messages produced no entry. Worth trying " +
                    "after an app update."
            } else {
                "Nothing is waiting — every stored message has already been understood."
            },
            onClick = vm::reparseAll,
        )

        HorizontalDivider()
        SectionHeader("Your lists")

        ActionRow("Categories", "Add, rename or remove where money goes", onOpenCategories)
        ActionRow("Accounts and cards", "Match messages to the right account", onOpenAccounts)
        ActionRow("Captured messages", "What the app read, and what it made of it", onOpenMessages)
        ActionRow("Learned rules", "The shortcuts the app has picked up", onOpenRules)

        ActionRow(
            title = "Sync phone contacts",
            subtitle = if (settings.lastContactSyncAt > 0L) {
                "Last synced ${Days.stamp(settings.lastContactSyncAt)}"
            } else {
                "Names and numbers are copied onto this phone only, never uploaded."
            },
            onClick = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    vm.syncContacts()
                } else {
                    contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                }
            },
        )

        HorizontalDivider()
        SectionHeader("Reminders")

        SwitchRow(
            title = "Evening review reminder",
            subtitle = "One notification a day, and only if you have not already reviewed.",
            checked = settings.reviewReminderEnabled,
            onCheckedChange = { enabled ->
                vm.setReminder(enabled)
                ReviewReminder.schedule(
                    context = context,
                    enabled = enabled || settings.budgetAlertsEnabled,
                    hour = settings.reminderHour,
                    minute = settings.reminderMinute,
                )
                if (enabled && needsNotificationPermission(context)) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
        )

        ActionRow(
            title = "Reminder time",
            subtitle = twoDigitTime(settings.reminderHour, settings.reminderMinute),
            onClick = {
                showTimePicker(context, settings.reminderHour, settings.reminderMinute) { h, m ->
                    vm.setReminderTime(h, m)
                    ReviewReminder.schedule(
                        context = context,
                        enabled = settings.reviewReminderEnabled || settings.budgetAlertsEnabled,
                        hour = h,
                        minute = m,
                    )
                }
            },
        )

        SwitchRow(
            title = "Budget alerts",
            subtitle = "Tells you once when a category goes past its monthly limit. It never " +
                "blocks anything.",
            checked = settings.budgetAlertsEnabled,
            onCheckedChange = { enabled ->
                vm.setBudgetAlerts(enabled)
                ReviewReminder.schedule(
                    context = context,
                    enabled = settings.reviewReminderEnabled || enabled,
                    hour = settings.reminderHour,
                    minute = settings.reminderMinute,
                )
                if (enabled && needsNotificationPermission(context)) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
        )

        HorizontalDivider()
        SectionHeader("Privacy and lock")

        SwitchRow(
            title = "Lock the app",
            subtitle = "Uses your phone's own fingerprint or screen lock. The app has no " +
                "separate PIN, so there is nothing extra to forget.",
            checked = settings.appLockEnabled,
            onCheckedChange = vm::setAppLock,
        )

        if (settings.appLockEnabled) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(
                    text = "Ask again after",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GraceChoices.forEach { (seconds, label) ->
                        FilterChip(
                            selected = settings.appLockGraceSeconds == seconds,
                            onClick = { vm.setLockGrace(seconds) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }

        HorizontalDivider()
        SectionHeader("Appearance")

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            ThemeChoice.entries.forEach { choice ->
                FilterChip(
                    selected = settings.theme == choice,
                    onClick = { vm.setTheme(choice) },
                    label = { Text(themeLabel(choice)) },
                )
            }
        }

        HorizontalDivider()
        SectionHeader("Backup")

        ActionRow(
            title = "Save a backup file",
            subtitle = if (settings.lastBackupAt > 0L) {
                "Last saved ${Days.stamp(settings.lastBackupAt)}"
            } else {
                "There is no copy of your data anywhere but this phone. Save one."
            },
            onClick = { jsonExportLauncher.launch(vm.suggestedJsonName()) },
        )

        ActionRow(
            title = "Export entries as a spreadsheet",
            subtitle = "A CSV of your transactions, for opening in Excel. Cannot be restored " +
                "from — use the backup file for that.",
            onClick = { csvExportLauncher.launch(vm.suggestedCsvName()) },
        )

        ActionRow(
            title = "Restore from a backup file",
            subtitle = "Replaces everything currently in the app.",
            onClick = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
        )

        Text(
            text = "Uninstalling the app deletes your ledger. There is no cloud copy and no " +
                "account to sign back into, which is the point — but it means the backup file " +
                "is the only way back.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )

        HorizontalDivider()

        Text(
            text = "Gupta Finance ${BuildConfig.VERSION_NAME} · works entirely offline",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )

        Spacer(Modifier.height(96.dp))
    }
}

/** Grace periods offered for the app lock, shortest first. */
private val GraceChoices: List<Pair<Int, String>> = listOf(
    0 to "Straight away",
    60 to "1 minute",
    300 to "5 minutes",
    900 to "15 minutes",
)

private fun themeLabel(choice: ThemeChoice): String = when (choice) {
    ThemeChoice.SYSTEM -> "Match phone"
    ThemeChoice.LIGHT -> "Light"
    ThemeChoice.DARK -> "Dark"
}

private fun twoDigitTime(hour: Int, minute: Int): String {
    val h = if (hour % 12 == 0) 12 else hour % 12
    val suffix = if (hour < 12) "am" else "pm"
    return "$h:${minute.toString().padStart(2, '0')} $suffix"
}

private fun hasSmsPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
        PackageManager.PERMISSION_GRANTED

private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED

/**
 * Turns the SMS receiver on or off at the component level.
 *
 * The stored preference alone would not be enough: a disabled component is never woken by the
 * broadcast at all, which is the difference between "the app ignores your texts" and "the app is
 * not handed your texts". For a switch that says the app stops reading SMS, only the second is
 * an honest implementation.
 */
private fun setSmsReceiverEnabled(context: Context, enabled: Boolean) {
    val state = if (enabled) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } else {
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }
    runCatching {
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, SmsReceiver::class.java),
            state,
            PackageManager.DONT_KILL_APP,
        )
    }
}

/**
 * Whether the user has granted notification access to this app.
 *
 * Read straight out of the secure setting Android maintains, because there is no callback and no
 * permission to check — the switch lives in system settings and the app can only observe it.
 */
private fun hasNotificationAccess(context: Context): Boolean {
    val enabled = runCatching {
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
    }.getOrNull().orEmpty()
    return enabled.split(':').any { it.startsWith("${context.packageName}/") }
}

private fun showTimePicker(
    context: Context,
    hour: Int,
    minute: Int,
    onPicked: (Int, Int) -> Unit,
) {
    TimePickerDialog(
        context,
        { _, pickedHour, pickedMinute -> onPicked(pickedHour, pickedMinute) },
        hour,
        minute,
        false,
    ).show()
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge)
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
