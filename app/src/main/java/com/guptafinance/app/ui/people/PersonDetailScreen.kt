package com.guptafinance.app.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import com.guptafinance.app.data.entity.PersonAliasEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.query.PersonDueRow
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.common.SectionHeader
import com.guptafinance.app.ui.common.TxnRow
import com.guptafinance.app.ui.common.TxnRowUi
import com.guptafinance.app.ui.common.toRowUi
import com.guptafinance.app.ui.theme.AmountStyles
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

data class PersonDetailUiState(
    val person: PersonEntity? = null,
    val due: PersonDueRow? = null,
    val rows: List<TxnRowUi> = emptyList(),
    val aliases: List<PersonAliasEntity> = emptyList(),
    val loading: Boolean = true,
) {
    val netPaise: Long get() = due?.netPaise ?: 0L

    /** What "settle up" would record, and in which direction. */
    val settleType: TxnType?
        get() = when {
            netPaise > 0L -> TxnType.REPAYMENT_IN
            netPaise < 0L -> TxnType.REPAYMENT_OUT
            else -> null
        }
}

class PersonDetailViewModel(
    private val personId: Long,
    private val ledger: LedgerRepository,
    private val master: MasterDataRepository,
) : ViewModel() {

    val state: StateFlow<PersonDetailUiState> = combine(
        master.observeAllPeople(),
        ledger.observeForPerson(personId),
        ledger.observeAllDues(),
        master.observeAliases(personId),
        combine(
            master.observeCategoriesById(),
            master.observeAccountsById(),
        ) { categories, accounts -> categories to accounts },
    ) { people, txns, dues, aliases, refs ->
        val person = people.firstOrNull { it.id == personId }
        val peopleById = people.associateBy { it.id }
        PersonDetailUiState(
            person = person,
            due = dues.firstOrNull { it.personId == personId },
            rows = txns.map { it.toRowUi(refs.first, peopleById, refs.second) },
            aliases = aliases,
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PersonDetailUiState())

    fun rename(name: String, phone: String?) {
        val current = state.value.person ?: return
        if (name.isBlank()) return
        viewModelScope.launch {
            master.updatePerson(
                current.copy(
                    name = name.trim(),
                    phone = phone?.trim()?.takeIf { it.isNotBlank() },
                ),
            )
        }
    }

    fun setArchived(archived: Boolean) {
        viewModelScope.launch { master.archivePerson(personId, archived) }
    }

    /**
     * Forgets a learned alias.
     *
     * Aliases are how "PAYTM-KARAN@YBL" on a future message becomes "Karan" without asking
     * again. Deleting one is the fix when the app attached somebody else's UPI handle to this
     * person — leaving it would keep misfiling every payment that handle sends.
     */
    fun forgetAlias(aliasId: Long) {
        viewModelScope.launch { master.deleteAlias(aliasId) }
    }

    /**
     * Records a repayment.
     *
     * Deliberately a normal ledger row rather than a flag on the old loan: the money genuinely
     * moved on the day it was repaid, and a month's inflow total that omits repayments received
     * would not match the bank.
     */
    fun settle(amountPaise: Long, type: TxnType) {
        if (amountPaise <= 0L) return
        viewModelScope.launch {
            ledger.addManual(
                amountPaise = amountPaise,
                type = type,
                occurredAt = System.currentTimeMillis(),
                personId = personId,
                note = "Settled up",
            )
        }
    }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            master.deletePerson(personId)
            onDeleted()
        }
    }
}

/**
 * One person: what stands between you, and every entry you have with them.
 *
 * The balance at the top is the point of the screen. It is netted deliberately — holding
 * "₹2,000 lent" and "₹1,500 repaid" as two separate figures is accurate and useless, because
 * the only thing anybody wants to know is that ₹500 is still out.
 */
@Composable
fun PersonDetailScreen(
    personId: Long,
    onOpenTxn: (Long) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val vm: PersonDetailViewModel = viewModel(
        key = "person-$personId",
        factory = vmFactory {
            PersonDetailViewModel(
                personId = personId,
                ledger = container.ledger,
                master = container.masterData,
            )
        },
    )
    val state by vm.state.collectAsState()

    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val person = state.person
    if (person == null) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = modifier.fillMaxSize().padding(32.dp),
        ) {
            Text("This person is no longer here.", style = MaterialTheme.typography.bodyLarge)
            Button(onClick = onDone, modifier = Modifier.padding(top = 16.dp)) { Text("Go back") }
        }
        return
    }

    var editing by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }

    if (editing) {
        EditPersonDialog(
            person = person,
            onSave = { name, phone ->
                vm.rename(name, phone)
                editing = false
            },
            onDismiss = { editing = false },
        )
    }

    val settleType = state.settleType
    if (settling && settleType != null) {
        SettleDialog(
            suggestedPaise = abs(state.netPaise),
            type = settleType,
            personName = person.name,
            onSettle = { paise ->
                vm.settle(paise, settleType)
                settling = false
            },
            onDismiss = { settling = false },
        )
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete ${person.name}?") },
            text = {
                Text(
                    "Their ${state.rows.size} entries stay in the ledger but stop being linked " +
                        "to anybody. Archiving instead keeps the link and just hides the name " +
                        "from lists.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        vm.delete(onDone)
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") }
            },
        )
    }

    LazyColumn(modifier.fillMaxSize()) {

        item(key = "header") {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
            ) {
                Text(text = person.name, style = MaterialTheme.typography.headlineSmall)
                person.phone?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = when {
                        state.netPaise > 0L -> "Owes you"
                        state.netPaise < 0L -> "You owe"
                        else -> "All settled"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.netPaise != 0L) {
                    Text(
                        text = Money.format(abs(state.netPaise)),
                        style = AmountStyles.display,
                    )
                }
                state.due?.let { due ->
                    if (due.receivablePaise > 0L && due.payablePaise > 0L) {
                        // Both directions open at once is worth spelling out, because a netted
                        // figure alone hides that money is moving both ways.
                        Text(
                            text = "${Money.format(due.receivablePaise)} out · " +
                                "${Money.format(due.payablePaise)} owed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (settleType != null) {
                        AssistChip(
                            onClick = { settling = true },
                            label = { Text("Settle up") },
                        )
                    }
                    AssistChip(onClick = { editing = true }, label = { Text("Edit") })
                    AssistChip(
                        onClick = { vm.setArchived(!person.isArchived) },
                        label = { Text(if (person.isArchived) "Restore" else "Archive") },
                    )
                }
            }
            HorizontalDivider()
        }

        if (state.aliases.isNotEmpty()) {
            item(key = "alias-header") { SectionHeader("Names the app matches to them") }
            items(state.aliases, key = { "alias-${it.id}" }) { alias ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(text = alias.raw, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = alias.kind.name.lowercase() +
                                if (alias.isAutoLearned) " · learned" else " · added by you",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { vm.forgetAlias(alias.id) }) { Text("Forget") }
                }
            }
            item(key = "alias-divider") { HorizontalDivider(Modifier.padding(top = 8.dp)) }
        }

        item(key = "txn-header") { SectionHeader("Everything with ${person.name}") }

        if (state.rows.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    emoji = "📄",
                    title = "No entries yet",
                    body = "Anything you record with ${person.name} will show up here.",
                )
            }
        } else {
            items(state.rows, key = { it.id }) { row ->
                TxnRow(row = row, onClick = { onOpenTxn(row.id) })
            }
        }

        item(key = "danger") {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            ) {
                TextButton(
                    onClick = { confirmingDelete = true },
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    Text(
                        text = "Delete this person",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        item(key = "tail") { Spacer(Modifier.height(96.dp)) }
    }
}

@Composable
private fun EditPersonDialog(
    person: PersonEntity,
    onSave: (String, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(person.name) }
    var phone by remember { mutableStateOf(person.phone.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit person") },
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
                    label = { Text("Phone") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(name, phone) }, enabled = name.isNotBlank()) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun SettleDialog(
    suggestedPaise: Long,
    type: TxnType,
    personName: String,
    onSettle: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    // Prefilled with the full outstanding amount, editable because part payments are the norm.
    var text by remember {
        mutableStateOf(
            if (suggestedPaise % 100L == 0L) {
                (suggestedPaise / 100L).toString()
            } else {
                Money.toRupees(suggestedPaise).toString()
            },
        )
    }
    val paise = Money.fromRupeeString(text) ?: 0L
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (type == TxnType.REPAYMENT_IN) "They paid you back" else "You paid them back") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (type == TxnType.REPAYMENT_IN) {
                        "How much did $personName give you?"
                    } else {
                        "How much did you give $personName?"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Amount (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Recorded as a repayment on today's date, so the balance closes and " +
                        "the month's totals still match your bank.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSettle(paise) }, enabled = paise > 0L) { Text("Record") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
