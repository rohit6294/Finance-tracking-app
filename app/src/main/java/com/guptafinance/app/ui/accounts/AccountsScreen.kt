package com.guptafinance.app.ui.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.model.AccountType
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AccountsUiState(
    val accounts: List<AccountEntity> = emptyList(),
    val loading: Boolean = true,
)

class AccountsViewModel(
    private val master: MasterDataRepository,
) : ViewModel() {

    val state: StateFlow<AccountsUiState> = master.observeAccounts()
        .map { AccountsUiState(accounts = it, loading = false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountsUiState())

    fun add(name: String, type: AccountType, last4: String?, senders: String?) {
        if (name.isBlank()) return
        viewModelScope.launch { master.addAccount(name, type, last4, senders) }
    }

    fun update(account: AccountEntity) {
        viewModelScope.launch { master.updateAccount(account) }
    }

    fun archive(id: Long) {
        viewModelScope.launch { master.archiveAccount(id, true) }
    }

    /**
     * Removes an account outright.
     *
     * Transactions that pointed at it keep their amount, date and category — they simply stop
     * naming an account. Nothing about the money changes, which is why this is allowed at all.
     */
    fun delete(id: Long) {
        viewModelScope.launch { master.deleteAccount(id) }
    }
}

/**
 * The accounts and cards money moves through.
 *
 * These exist mainly so a captured message can be attributed: the last four digits in an HDFC
 * alert are what tell the app which card it was, and the sender ID is what tells it which bank.
 */
@Composable
fun AccountsScreen(modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val vm: AccountsViewModel = viewModel(
        factory = vmFactory { AccountsViewModel(container.masterData) },
    )
    val state by vm.state.collectAsState()

    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AccountEntity?>(null) }

    if (creating) {
        AccountEditorDialog(
            existing = null,
            onSave = { name, type, last4, senders ->
                vm.add(name, type, last4, senders)
                creating = false
            },
            onArchive = null,
            onDelete = null,
            onDismiss = { creating = false },
        )
    }

    editing?.let { account ->
        AccountEditorDialog(
            existing = account,
            onSave = { name, type, last4, senders ->
                vm.update(
                    account.copy(
                        name = name.trim(),
                        type = type,
                        last4 = last4?.filter { it.isDigit() }?.takeLast(4)?.takeIf { it.isNotEmpty() },
                        smsSenderIds = senders?.trim()?.takeIf { it.isNotEmpty() },
                    ),
                )
                editing = null
            },
            onArchive = {
                vm.archive(account.id)
                editing = null
            },
            onDelete = {
                vm.delete(account.id)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }

    Column(modifier.fillMaxSize()) {

        AssistChip(
            onClick = { creating = true },
            label = { Text("Add an account") },
            modifier = Modifier.padding(16.dp),
        )
        HorizontalDivider()

        if (state.accounts.isEmpty() && !state.loading) {
            EmptyState(
                emoji = "🏦",
                title = "No accounts yet",
                body = "Add your bank and cards so captured messages can be matched to the " +
                    "right one.",
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.accounts, key = { it.id }) { account ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { editing = account }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text(text = emojiFor(account.type), style = MaterialTheme.typography.titleMedium)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(text = account.name, style = MaterialTheme.typography.bodyLarge)
                            val detail = listOfNotNull(
                                labelFor(account.type),
                                account.last4?.let { "ending $it" },
                                account.smsSenderIds?.let { "SMS: $it" },
                            ).joinToString(" · ")
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item(key = "note") {
                    Text(
                        text = "Nothing here reads a balance. The last four digits and sender IDs " +
                            "are only used to work out which account a message is about.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                item(key = "tail") { Spacer(Modifier.height(96.dp)) }
            }
        }
    }
}

private fun labelFor(type: AccountType): String = when (type) {
    AccountType.BANK -> "Bank account"
    AccountType.CARD -> "Card"
    AccountType.CASH -> "Cash"
    AccountType.WALLET -> "Wallet"
}

private fun emojiFor(type: AccountType): String = when (type) {
    AccountType.BANK -> "🏦"
    AccountType.CARD -> "💳"
    AccountType.CASH -> "💵"
    AccountType.WALLET -> "📱"
}

@Composable
private fun AccountEditorDialog(
    existing: AccountEntity?,
    onSave: (String, AccountType, String?, String?) -> Unit,
    onArchive: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var type by remember { mutableStateOf(existing?.type ?: AccountType.BANK) }
    var last4 by remember { mutableStateOf(existing?.last4.orEmpty()) }
    var senders by remember { mutableStateOf(existing?.smsSenderIds.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "New account" else "Edit account") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AccountType.entries.forEach { candidate ->
                        FilterChip(
                            selected = type == candidate,
                            onClick = { type = candidate },
                            label = { Text(labelFor(candidate).substringBefore(" ")) },
                        )
                    }
                }
                OutlinedTextField(
                    value = last4,
                    onValueChange = { last4 = it.filter { c -> c.isDigit() }.take(4) },
                    label = { Text("Last 4 digits (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = senders,
                    onValueChange = { senders = it },
                    label = { Text("SMS senders (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Sender IDs are the short codes your bank texts from, like " +
                        "HDFCBK or SBIUPI. Separate several with commas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                onArchive?.let { archive ->
                    TextButton(onClick = archive) { Text("Archive this account") }
                }
                onDelete?.let { delete ->
                    TextButton(onClick = delete) {
                        Text("Delete this account", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, type, last4, senders) },
                enabled = name.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
