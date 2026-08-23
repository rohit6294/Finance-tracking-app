package com.guptafinance.app.ui.split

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
import androidx.compose.material3.Checkbox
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
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.entity.SplitBillEntity
import com.guptafinance.app.data.entity.SplitShareEntity
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.data.repo.PlanningRepository
import com.guptafinance.app.domain.model.CategoryKind
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.SplitMode
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.CategoryPickerDialog
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.common.SectionHeader
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One share of a bill, with the person's name already attached. */
data class ShareRowUi(
    val share: SplitShareEntity,
    val name: String,
)

/** An open bill and everybody's share of it. */
data class SplitBillUi(
    val bill: SplitBillEntity,
    val shares: List<ShareRowUi>,
) {
    val unpaid: List<ShareRowUi> get() = shares.filter { !it.share.isPaid }
    val outstandingPaise: Long get() = unpaid.sumOf { it.share.sharePaise }
    val isClosed: Boolean get() = bill.settledAt != null
}

data class SplitUiState(
    val bills: List<SplitBillUi> = emptyList(),
    val people: List<PersonEntity> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val loading: Boolean = true,
) {
    val totalOutstandingPaise: Long get() = bills.sumOf { it.outstandingPaise }
    val openCount: Int get() = bills.count { !it.isClosed }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SplitViewModel(
    private val planning: PlanningRepository,
    master: MasterDataRepository,
) : ViewModel() {

    private val refresh = MutableStateFlow(0)

    val state: StateFlow<SplitUiState> = combine(
        planning.observeOpenSplits(),
        master.observeAllPeople(),
        master.observeCategories(CategoryKind.EXPENSE),
        refresh,
    ) { bills, people, categories, _ ->
        Triple(bills, people, categories)
    }.flatMapLatest { (bills, people, categories) ->
        flow {
            val names = people.associate { it.id to it.name }
            // Shares are fetched per bill rather than observed: an open bill's share list only
            // changes when this screen changes it, and the refresh counter already covers that.
            val rows = bills.map { bill ->
                SplitBillUi(
                    bill = bill,
                    shares = planning.sharesFor(bill.id).map { share ->
                        ShareRowUi(share, names[share.personId] ?: "Someone (removed)")
                    },
                )
            }
            emit(
                SplitUiState(
                    bills = rows.sortedByDescending { it.bill.createdAt },
                    people = people.filter { !it.isArchived },
                    categories = categories,
                    loading = false,
                ),
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SplitUiState())

    /**
     * Records a bill you paid and everybody's share of it.
     *
     * The shares must add up to the total exactly, own share included — the repository refuses
     * anything else. A split that lost ₹1 to rounding would leave a rupee owed forever by
     * nobody, which is the sort of thing that makes a ledger stop being trusted.
     */
    fun record(
        totalPaise: Long,
        participantIds: List<Long>,
        categoryId: Long?,
        note: String?,
        onDone: () -> Unit,
    ) {
        if (totalPaise <= 0L || participantIds.isEmpty()) return
        viewModelScope.launch {
            // Splitting between the others *and me*: evenShares over participants + 1 puts any
            // leftover paise in the first slots, which is taken as own share so the person who
            // paid absorbs the rounding.
            val parts = planning.evenShares(totalPaise, participantIds.size + 1)
            val ownShare = parts.first()
            val shares = participantIds.zip(parts.drop(1)).toMap()
            planning.recordSplit(
                totalPaise = totalPaise,
                ownSharePaise = ownShare,
                shares = shares,
                mode = SplitMode.EQUAL,
                categoryId = categoryId,
                accountId = null,
                occurredAt = System.currentTimeMillis(),
                note = note?.takeIf { it.isNotBlank() },
            )
            refresh.value += 1
            onDone()
        }
    }

    /** Marks one person's share as paid, which closes the bill once the last one is in. */
    fun settle(shareId: Long, billId: Long) {
        viewModelScope.launch {
            planning.settleShare(shareId, billId)
            refresh.value += 1
        }
    }
}

/**
 * Bills you paid for the table, and who still owes you for them.
 *
 * The split itself is not the interesting part — dividing by four is easy. What the app is for is
 * remembering, three weeks later, that two of the four never paid you back.
 */
@Composable
fun SplitScreen(modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val vm: SplitViewModel = viewModel(
        factory = vmFactory { SplitViewModel(container.planning, container.masterData) },
    )
    val state by vm.state.collectAsState()

    var creating by remember { mutableStateOf(false) }

    if (creating) {
        NewSplitDialog(
            people = state.people,
            categories = state.categories,
            evenShares = { total, count -> container.planning.evenShares(total, count) },
            onRecord = { total, ids, categoryId, note ->
                vm.record(total, ids, categoryId, note) { creating = false }
            },
            onDismiss = { creating = false },
        )
    }

    LazyColumn(modifier.fillMaxSize()) {

        item(key = "header") {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    text = if (state.totalOutstandingPaise > 0L) {
                        "${Money.format(state.totalOutstandingPaise)} still to come back to you"
                    } else {
                        "Nothing outstanding from a split"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "${state.openCount} open ${if (state.openCount == 1) "bill" else "bills"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                AssistChip(onClick = { creating = true }, label = { Text("Split a bill") })
            }
            HorizontalDivider()
        }

        if (state.bills.isEmpty() && !state.loading) {
            item(key = "empty") {
                EmptyState(
                    emoji = "🧾",
                    title = "No split bills",
                    body = "Paid for dinner for the group? Record it here and each person's " +
                        "share is added to what they owe you.",
                )
            }
        }

        state.bills.forEach { bill ->
            item(key = "bill-${bill.bill.id}") {
                SectionHeader(
                    bill.bill.note?.takeIf { it.isNotBlank() }
                        ?: "${Money.format(bill.bill.totalPaise)} on ${Days.header(bill.bill.createdAt)}",
                )
                Text(
                    text = "${Money.format(bill.bill.totalPaise)} total · your share " +
                        "${Money.format(bill.bill.ownSharePaise)} · " +
                        "${Money.format(bill.outstandingPaise)} outstanding",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
            items(bill.shares, key = { "share-${it.share.id}" }) { row ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(text = row.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = if (row.share.isPaid) "paid" else "owes you",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = Money.format(row.share.sharePaise),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (row.share.isPaid) {
                        Text(
                            text = "  ✅  ",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    } else {
                        TextButton(onClick = { vm.settle(row.share.id, bill.bill.id) }) {
                            Text("Settle")
                        }
                    }
                }
            }
        }

        item(key = "note") {
            Text(
                text = "The whole bill is recorded as your spending, and each share is recorded " +
                    "as money lent — so the month's total matches your bank while the dues " +
                    "screen still shows who has to pay you.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }

        item(key = "tail") { Spacer(Modifier.height(96.dp)) }
    }
}

@Composable
private fun NewSplitDialog(
    people: List<PersonEntity>,
    categories: List<CategoryEntity>,
    evenShares: (Long, Int) -> List<Long>,
    onRecord: (Long, List<Long>, Long?, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var amountText by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var categoryId by remember { mutableStateOf<Long?>(null) }
    var pickingCategory by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val chosen = remember { mutableStateOf(setOf<Long>()) }

    val totalPaise = Money.fromRupeeString(amountText) ?: 0L
    val participants = chosen.value.toList()
    val perHead = if (totalPaise > 0L && participants.isNotEmpty()) {
        evenShares(totalPaise, participants.size + 1)
    } else {
        emptyList()
    }

    if (pickingCategory) {
        CategoryPickerDialog(
            categories = categories,
            current = categoryId,
            kind = CategoryKind.EXPENSE,
            onPick = {
                categoryId = it
                pickingCategory = false
            },
            onDismiss = { pickingCategory = false },
        )
    }

    val shown = remember(people, query) {
        if (query.isBlank()) people else people.filter { it.name.contains(query, true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Split a bill") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Total you paid (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("What was it? (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { pickingCategory = true }
                        .padding(vertical = 8.dp),
                ) {
                    Text(
                        text = "Category",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    val category = categories.firstOrNull { it.id == categoryId }
                    Text(
                        text = category?.let { "${it.emoji}  ${it.name}" } ?: "Not set",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Text("Who was in on it?", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search people") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.heightIn(max = 200.dp)) {
                    items(shown, key = { it.id }) { person ->
                        val selected = person.id in chosen.value
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    chosen.value = if (selected) {
                                        chosen.value - person.id
                                    } else {
                                        chosen.value + person.id
                                    }
                                },
                        ) {
                            Checkbox(checked = selected, onCheckedChange = null)
                            Text(
                                text = person.name,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }

                if (perHead.isNotEmpty()) {
                    Text(
                        text = "${participants.size + 1} ways · your share " +
                            "${Money.format(perHead.first())}, each of theirs about " +
                            Money.format(perHead.last()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Odd paise land on the first shares, starting with yours, so the " +
                            "split always adds back up to exactly what you paid.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onRecord(totalPaise, participants, categoryId, note) },
                enabled = totalPaise > 0L && participants.isNotEmpty(),
            ) { Text("Record") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
