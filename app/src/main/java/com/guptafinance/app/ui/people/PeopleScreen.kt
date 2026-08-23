package com.guptafinance.app.ui.people

import android.Manifest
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.data.contacts.ContactImporter
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.query.PersonDueRow
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.data.repo.SettingsRepository
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.common.SectionHeader
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

/** A person plus what they owe or are owed, which is the only reason to look at this list. */
data class PersonRowUi(
    val person: PersonEntity,
    val due: PersonDueRow?,
) {
    val netPaise: Long get() = due?.netPaise ?: 0L
    val hasOpenBalance: Boolean get() = netPaise != 0L
}

data class PeopleUiState(
    val rows: List<PersonRowUi> = emptyList(),
    val showArchived: Boolean = false,
    val query: String = "",
    val syncMessage: String? = null,
    val syncing: Boolean = false,
    val loading: Boolean = true,
)

class PeopleViewModel(
    private val master: MasterDataRepository,
    ledger: LedgerRepository,
    private val contacts: ContactImporter,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val query = MutableStateFlow("")
    private val showArchived = MutableStateFlow(false)
    private val syncMessage = MutableStateFlow<String?>(null)
    private val syncing = MutableStateFlow(false)

    val state: StateFlow<PeopleUiState> = combine(
        master.observeAllPeople(),
        ledger.observeAllDues(),
        query,
        showArchived,
        combine(syncMessage, syncing) { message, busy -> message to busy },
    ) { people, dues, text, archived, sync ->
        val duesById = dues.associateBy { it.personId }
        val rows = people
            .filter { archived || !it.isArchived }
            .filter {
                text.isBlank() ||
                    it.name.contains(text, ignoreCase = true) ||
                    it.phone?.contains(text) == true
            }
            .map { PersonRowUi(it, duesById[it.id]) }
            // Anyone with money outstanding floats to the top; the rest stay alphabetical,
            // which is the order the DAO already returns.
            .sortedByDescending { if (it.hasOpenBalance) 1 else 0 }
        PeopleUiState(
            rows = rows,
            showArchived = archived,
            query = text,
            syncMessage = sync.first,
            syncing = sync.second,
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PeopleUiState())

    fun setQuery(text: String) { query.value = text }

    fun setShowArchived(show: Boolean) { showArchived.value = show }

    fun dismissSyncMessage() { syncMessage.value = null }

    fun hasContactsPermission(): Boolean = contacts.hasPermission()

    fun addPerson(name: String, phone: String?) {
        if (name.isBlank()) return
        viewModelScope.launch { master.addPerson(name.trim(), phone?.trim()?.takeIf { it.isNotBlank() }) }
    }

    fun setArchived(id: Long, archived: Boolean) {
        viewModelScope.launch { master.archivePerson(id, archived) }
    }

    /**
     * Pulls names and numbers in from the phone's contacts.
     *
     * Nothing is sent anywhere — the importer reads the contacts provider and writes rows to the
     * local database, which is why this is a button the user presses rather than something the
     * app does on its own at first launch.
     */
    fun syncContacts() {
        if (syncing.value) return
        viewModelScope.launch {
            syncing.value = true
            syncMessage.value = when (val result = contacts.sync()) {
                is ContactImporter.SyncResult.Done -> {
                    settings.markContactsSynced()
                    buildString {
                        append("Added ${result.added}")
                        if (result.updated > 0) append(", updated ${result.updated}")
                        if (result.numbersLearned > 0) {
                            append(", learned ${result.numbersLearned} numbers")
                        }
                        append(".")
                    }
                }
                ContactImporter.SyncResult.PermissionDenied ->
                    "Contacts permission is needed to read your contact list."
                is ContactImporter.SyncResult.Failed ->
                    "Could not read contacts: ${result.reason}"
            }
            syncing.value = false
        }
    }
}

/**
 * Everyone the ledger knows about.
 *
 * Sorted so that anybody with an open balance appears first: the question this screen answers
 * most often is "who still has to pay me back", not "who is in my contacts".
 */
@Composable
fun PeopleScreen(
    onOpenPerson: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val vm: PeopleViewModel = viewModel(
        factory = vmFactory {
            PeopleViewModel(
                master = container.masterData,
                ledger = container.ledger,
                contacts = container.contacts,
                settings = container.settings,
            )
        },
    )
    val state by vm.state.collectAsState()

    var adding by remember { mutableStateOf(false) }

    // Asking for the permission and doing the sync are one user action but two system steps.
    // The launcher's callback runs the sync only if permission was actually granted, so a
    // denied prompt does not produce a confusing "0 contacts added".
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) vm.syncContacts() }

    if (adding) {
        AddPersonDialog(
            onAdd = { name, phone ->
                vm.addPerson(name, phone)
                adding = false
            },
            onDismiss = { adding = false },
        )
    }

    state.syncMessage?.let { message ->
        AlertDialog(
            onDismissRequest = vm::dismissSyncMessage,
            title = { Text("Contacts") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = vm::dismissSyncMessage) { Text("OK") } },
        )
    }

    Column(modifier.fillMaxSize()) {

        OutlinedTextField(
            value = state.query,
            onValueChange = vm::setQuery,
            label = { Text("Search people") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            AssistChip(
                onClick = { adding = true },
                label = { Text("Add person") },
            )
            AssistChip(
                enabled = !state.syncing,
                onClick = {
                    if (vm.hasContactsPermission()) {
                        vm.syncContacts()
                    } else {
                        permissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                    }
                },
                label = { Text(if (state.syncing) "Syncing…" else "Sync contacts") },
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Text(
                text = "Show archived",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = state.showArchived, onCheckedChange = vm::setShowArchived)
        }

        HorizontalDivider()

        if (state.rows.isEmpty() && !state.loading) {
            EmptyState(
                emoji = "🧑‍🤝‍🧑",
                title = if (state.query.isBlank()) "Nobody here yet" else "No match",
                body = if (state.query.isBlank()) {
                    "Sync your contacts, or add the two or three people you actually lend to."
                } else {
                    "Nobody matches \"${state.query}\"."
                },
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                val open = state.rows.filter { it.hasOpenBalance }
                val settled = state.rows.filter { !it.hasOpenBalance }

                if (open.isNotEmpty()) {
                    item(key = "header-open") { SectionHeader("Money outstanding") }
                    items(open, key = { "open-${it.person.id}" }) { row ->
                        PersonRow(
                            row = row,
                            onClick = { onOpenPerson(row.person.id) },
                            onArchive = { vm.setArchived(row.person.id, !row.person.isArchived) },
                        )
                    }
                }
                if (settled.isNotEmpty()) {
                    item(key = "header-all") { SectionHeader("Everyone else") }
                    items(settled, key = { "all-${it.person.id}" }) { row ->
                        PersonRow(
                            row = row,
                            onClick = { onOpenPerson(row.person.id) },
                            onArchive = { vm.setArchived(row.person.id, !row.person.isArchived) },
                        )
                    }
                }
                item(key = "tail") { Spacer(Modifier.height(96.dp)) }
            }
        }
    }
}

@Composable
private fun PersonRow(
    row: PersonRowUi,
    onClick: () -> Unit,
    onArchive: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = row.person.name + if (row.person.isArchived) "  (archived)" else "",
                style = MaterialTheme.typography.bodyLarge,
            )
            val subtitle = listOfNotNull(
                row.person.phone,
                row.due?.lastActivityAt?.takeIf { it > 0L }?.let { "last · ${Days.header(it)}" },
            ).joinToString(" · ")
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onSurfaceVariant,
                )
            }
        }
        if (row.hasOpenBalance) {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = Money.format(abs(row.netPaise)),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = if (row.netPaise > 0) "owes you" else "you owe",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
            }
        }
        TextButton(onClick = onArchive) {
            Text(if (row.person.isArchived) "Restore" else "Archive")
        }
    }
}

@Composable
private fun AddPersonDialog(
    onAdd: (String, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a person") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "A number helps the app match this person to UPI messages later.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(name, phone) },
                enabled = name.isNotBlank(),
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
