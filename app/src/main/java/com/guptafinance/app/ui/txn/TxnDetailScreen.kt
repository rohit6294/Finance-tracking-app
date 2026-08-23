package com.guptafinance.app.ui.txn

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CapturedMessageEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.repo.CaptureRepository
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.CategoryBadge
import com.guptafinance.app.ui.common.MoneyText
import com.guptafinance.app.ui.common.SectionHeader
import com.guptafinance.app.ui.common.SourceChip
import com.guptafinance.app.ui.common.TxnRow
import com.guptafinance.app.ui.common.TxnRowUi
import com.guptafinance.app.ui.common.toRowUi
import com.guptafinance.app.ui.theme.AmountStyles
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TxnDetailUiState(
    val row: TxnRowUi? = null,
    val personName: String? = null,
    val categoryName: String? = null,
    val accountName: String? = null,
    /** Rows that were folded into this one as duplicates. */
    val mergedIn: List<TxnRowUi> = emptyList(),
    val message: CapturedMessageEntity? = null,
    val loading: Boolean = true,
    val gone: Boolean = false,
)

/** The three id→name maps every row needs, combined once instead of per row. */
private data class Refs(
    val categories: Map<Long, CategoryEntity>,
    val people: Map<Long, PersonEntity>,
    val accounts: Map<Long, AccountEntity>,
)

class TxnDetailViewModel(
    private val txnId: Long,
    private val ledger: LedgerRepository,
    master: MasterDataRepository,
    private val capture: CaptureRepository,
) : ViewModel() {

    private val message = MutableStateFlow<CapturedMessageEntity?>(null)

    private val refs = combine(
        master.observeCategoriesById(),
        master.observeAllPeople(),
        master.observeAccountsById(),
    ) { categories, people, accounts ->
        Refs(categories, people.associateBy { it.id }, accounts)
    }

    val state: StateFlow<TxnDetailUiState> = combine(
        ledger.observeById(txnId),
        ledger.observeMergedInto(txnId),
        refs,
        message,
    ) { txn, children, resolved, captured ->
        if (txn == null) {
            TxnDetailUiState(loading = false, gone = true)
        } else {
            val category = txn.categoryId?.let { resolved.categories[it] }
            TxnDetailUiState(
                row = txn.toRowUi(resolved.categories, resolved.people, resolved.accounts),
                personName = txn.personId?.let { resolved.people[it]?.name },
                categoryName = category?.let { "${it.emoji}  ${it.name}" },
                accountName = txn.accountId?.let { resolved.accounts[it]?.name },
                mergedIn = children.map {
                    it.toRowUi(resolved.categories, resolved.people, resolved.accounts)
                },
                message = captured,
                loading = false,
                gone = false,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TxnDetailUiState())

    init {
        // A one-shot lookup rather than a Flow: the message a transaction was parsed from never
        // changes once the row exists, so observing it would be a collector that never fires.
        viewModelScope.launch { message.value = capture.messageForTxn(txnId) }
    }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            ledger.delete(txnId)
            onDeleted()
        }
    }

    /** Splits a wrongly-merged duplicate back out into its own row. */
    fun unmerge(childId: Long) {
        viewModelScope.launch { ledger.unmerge(childId) }
    }
}

/**
 * One transaction, in full.
 *
 * The screen exists mostly for two questions the home list cannot answer: "why does the app
 * think this was ₹340 to Swiggy?" — answered by showing the original message verbatim — and
 * "where did the second copy of this payment go?" — answered by listing what was merged into
 * it, with a way to undo that.
 */
@Composable
fun TxnDetailScreen(
    txnId: Long,
    onEdit: () -> Unit,
    onDone: () -> Unit,
    onOpenPerson: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val vm: TxnDetailViewModel = viewModel(
        key = "txn-$txnId",
        factory = vmFactory {
            TxnDetailViewModel(
                txnId = txnId,
                ledger = container.ledger,
                master = container.masterData,
                capture = container.capture,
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

    val row = state.row
    if (row == null) {
        // Reached by deleting from this screen, and by opening a link to a row that has since
        // been removed. Either way there is nothing to show and nothing to act on.
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = modifier.fillMaxSize().padding(32.dp),
        ) {
            Text("This entry is no longer here.", style = MaterialTheme.typography.bodyLarge)
            Button(onClick = onDone, modifier = Modifier.padding(top = 16.dp)) { Text("Go back") }
        }
        return
    }

    var confirmingDelete by remember { mutableStateOf(false) }
    var showingMessage by remember { mutableStateOf(false) }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete this entry?") },
            text = {
                Text(
                    "${Money.format(row.amountPaise)} · ${row.title}\n\n" +
                        "This removes it from every total and chart. It cannot be undone.",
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
                TextButton(onClick = { confirmingDelete = false }) { Text("Keep it") }
            },
        )
    }

    val message = state.message
    if (showingMessage && message != null) {
        AlertDialog(
            onDismissRequest = { showingMessage = false },
            title = { Text("Original message") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${message.packageOrSender} · ${Days.stamp(message.receivedAt)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(text = message.body, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showingMessage = false }) { Text("Close") } },
        )
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        ) {
            CategoryBadge(emoji = row.emoji, colorArgb = row.colorArgb, size = 56)
            Spacer(Modifier.height(10.dp))
            MoneyText(paise = row.amountPaise, type = row.type, style = AmountStyles.display)
            Text(
                text = row.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                text = row.type.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            SourceChip(source = row.sourceKind)
        }

        HorizontalDivider()

        DetailRow(label = "When", value = Days.stamp(row.occurredAt))
        DetailRow(label = "Category", value = state.categoryName ?: "Not set")
        DetailRow(
            label = "Person",
            value = state.personName ?: "Not set",
            onClick = row.personId?.let { id -> { onOpenPerson(id) } },
        )
        DetailRow(label = "Account", value = state.accountName ?: "Not set")
        row.note?.takeIf { it.isNotBlank() }?.let { DetailRow(label = "Note", value = it) }

        if (row.sourceKind != SourceKind.MANUAL && message != null) {
            DetailRow(
                label = "Where it came from",
                value = "See the original message",
                onClick = { showingMessage = true },
            )
        }

        if (state.mergedIn.isNotEmpty()) {
            HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
            SectionHeader("Merged into this")
            Text(
                text = "The same payment, captured twice. These are hidden from every total so " +
                    "nothing is counted double.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            state.mergedIn.forEach { child ->
                TxnRow(
                    row = child,
                    onClick = { },
                    trailing = {
                        TextButton(onClick = { vm.unmerge(child.id) }) { Text("Separate") }
                    },
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Button(
            onClick = onEdit,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) { Text("Edit") }

        OutlinedButton(
            onClick = { confirmingDelete = true },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) { Text("Delete") }

        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun DetailRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                color = if (onClick != null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}
