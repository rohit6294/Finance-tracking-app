package com.guptafinance.app.ui.recurring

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
import com.guptafinance.app.data.entity.RecurringExpectedEntity
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.data.repo.PlanningRepository
import com.guptafinance.app.domain.model.CategoryKind
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.time.MonthKey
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

/** A bill, plus whether this month's payment has turned up yet. */
data class RecurringRowUi(
    val item: RecurringExpectedEntity,
    val category: CategoryEntity?,
    val paidTxnId: Long?,
    val isOverdue: Boolean,
) {
    val isPaid: Boolean get() = paidTxnId != null
    /** Overdue only matters while it is still unpaid — a late payment that arrived is just paid. */
    val needsAttention: Boolean get() = !isPaid && isOverdue
}

/** A repeated amount the ledger noticed, offered as a suggestion and nothing more. */
data class RecurringProposalUi(
    val categoryId: Long,
    val categoryName: String,
    val amountPaise: Long,
    val occurrences: Int,
)

data class RecurringUiState(
    val month: MonthKey = MonthKey.current(),
    val rows: List<RecurringRowUi> = emptyList(),
    val proposals: List<RecurringProposalUi> = emptyList(),
    val loading: Boolean = true,
) {
    val dueCount: Int get() = rows.count { !it.isPaid }
    val overdueCount: Int get() = rows.count { it.needsAttention }
    val expectedTotalPaise: Long get() = rows.sumOf { it.item.expectedAmountPaise }
    val unpaidTotalPaise: Long get() = rows.filter { !it.isPaid }.sumOf { it.item.expectedAmountPaise }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RecurringViewModel(
    private val planning: PlanningRepository,
    private val master: MasterDataRepository,
) : ViewModel() {

    private val month = MutableStateFlow(MonthKey.current())
    private val refresh = MutableStateFlow(0)
    private val proposals = MutableStateFlow<List<RecurringProposalUi>>(emptyList())

    val state: StateFlow<RecurringUiState> = combine(
        month,
        planning.observeRecurring(),
        master.observeCategoriesById(),
        proposals,
        refresh,
    ) { key, items, categories, proposed, _ ->
        Quad(key, items, categories, proposed)
    }.flatMapLatest { (key, items, categories, proposed) ->
        flow {
            // "Has this month's payment arrived" is a per-item query, so the whole list is
            // rebuilt in one suspend pass rather than through one observer per bill.
            val rows = items.map { item ->
                RecurringRowUi(
                    item = item,
                    category = item.categoryId?.let { categories[it] },
                    paidTxnId = planning.findRecurringPayment(item, key),
                    isOverdue = planning.isOverdue(item, key),
                )
            }
            emit(
                RecurringUiState(
                    month = key,
                    rows = rows.sortedWith(
                        compareBy({ it.isPaid }, { it.item.dueDayOfMonth }),
                    ),
                    proposals = proposed,
                    loading = false,
                ),
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecurringUiState())

    /** The four values the row builder needs, so the typed [combine] stays inside its limit. */
    private data class Quad(
        val month: MonthKey,
        val items: List<RecurringExpectedEntity>,
        val categories: Map<Long, CategoryEntity>,
        val proposals: List<RecurringProposalUi>,
    )

    fun showPreviousMonth() { month.value = month.value.previous() }

    fun showNextMonth() { month.value = month.value.next() }

    fun add(label: String, amountPaise: Long, dueDay: Int, categoryId: Long?) {
        if (label.isBlank() || amountPaise <= 0L) return
        viewModelScope.launch {
            planning.addRecurring(
                label = label.trim(),
                expectedAmountPaise = amountPaise,
                dueDayOfMonth = dueDay.coerceIn(1, 28),
                categoryId = categoryId,
            )
            refresh.value += 1
        }
    }

    fun update(item: RecurringExpectedEntity) {
        viewModelScope.launch {
            planning.updateRecurring(item)
            refresh.value += 1
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            planning.deleteRecurring(id)
            refresh.value += 1
        }
    }

    /**
     * Looks for amounts that repeated often enough to look like a bill.
     *
     * Nothing is created from this. An auto-created reminder for a subscription the user
     * cancelled would start reporting "missed" forever with no obvious origin, so the app
     * suggests and the user decides.
     */
    fun findSuggestions() {
        viewModelScope.launch {
            val rows = planning.proposeRecurring()
            // The query groups by (category, amount), so totalPaise / txnCount recovers the
            // repeated amount exactly — every row in a group has the same amount.
            proposals.value = rows.mapNotNull { row ->
                val categoryId = row.categoryId ?: return@mapNotNull null
                val amount = if (row.txnCount > 0) row.totalPaise / row.txnCount else 0L
                if (amount <= 0L) {
                    null
                } else {
                    RecurringProposalUi(
                        categoryId = categoryId,
                        categoryName = master.category(categoryId)?.name ?: "Uncategorised",
                        amountPaise = amount,
                        occurrences = row.txnCount,
                    )
                }
            }
        }
    }

    fun dismissSuggestions() { proposals.value = emptyList() }
}

/**
 * Bills that come back every month.
 *
 * The point is not the list — it is the "not paid yet" marker. Rent and an EMI both leave the
 * account whether or not they were remembered, and the month where one silently did not go out
 * is the month the balance looks better than it is.
 */
@Composable
fun RecurringScreen(modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val vm: RecurringViewModel = viewModel(
        factory = vmFactory {
            RecurringViewModel(container.planning, container.masterData)
        },
    )
    val state by vm.state.collectAsState()
    val categories by container.masterData
        .observeCategories(CategoryKind.EXPENSE)
        .collectAsState(initial = emptyList())

    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RecurringExpectedEntity?>(null) }
    var prefill by remember { mutableStateOf<RecurringProposalUi?>(null) }

    if (creating || prefill != null) {
        val suggestion = prefill
        RecurringEditorDialog(
            existing = null,
            categories = categories,
            initialLabel = suggestion?.categoryName.orEmpty(),
            initialAmountPaise = suggestion?.amountPaise ?: 0L,
            initialCategoryId = suggestion?.categoryId,
            onSave = { label, amount, day, categoryId ->
                vm.add(label, amount, day, categoryId)
                creating = false
                prefill = null
            },
            onDelete = null,
            onDismiss = {
                creating = false
                prefill = null
            },
        )
    }

    editing?.let { item ->
        RecurringEditorDialog(
            existing = item,
            categories = categories,
            initialLabel = item.label,
            initialAmountPaise = item.expectedAmountPaise,
            initialCategoryId = item.categoryId,
            onSave = { label, amount, day, categoryId ->
                vm.update(
                    item.copy(
                        label = label.trim(),
                        expectedAmountPaise = amount,
                        dueDayOfMonth = day.coerceIn(1, 28),
                        categoryId = categoryId,
                    ),
                )
                editing = null
            },
            onDelete = {
                vm.delete(item.id)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }

    LazyColumn(modifier.fillMaxSize()) {

        item(key = "stepper") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                TextButton(onClick = vm::showPreviousMonth) { Text("‹") }
                Text(
                    text = state.month.label(),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = vm::showNextMonth) { Text("›") }
            }
            if (state.rows.isNotEmpty()) {
                Text(
                    text = buildString {
                        append("${state.dueCount} of ${state.rows.size} still to go")
                        if (state.unpaidTotalPaise > 0L) {
                            append(" · ${Money.format(state.unpaidTotalPaise)} expected")
                        }
                        if (state.overdueCount > 0) append(" · ${state.overdueCount} overdue")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        item(key = "actions") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                AssistChip(onClick = { creating = true }, label = { Text("Add a bill") })
                AssistChip(
                    onClick = vm::findSuggestions,
                    label = { Text("Find repeats") },
                )
            }
            HorizontalDivider()
        }

        if (state.proposals.isNotEmpty()) {
            item(key = "proposals-header") { SectionHeader("Looks like a bill") }
            items(state.proposals, key = { "prop-${it.categoryId}-${it.amountPaise}" }) { proposal ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { prefill = proposal }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "${Money.format(proposal.amountPaise)} in " +
                                proposal.categoryName,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = "seen ${proposal.occurrences} times recently",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("Add", color = MaterialTheme.colorScheme.primary)
                }
            }
            item(key = "proposals-dismiss") {
                TextButton(
                    onClick = vm::dismissSuggestions,
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) { Text("Hide suggestions") }
                HorizontalDivider()
            }
        }

        if (state.rows.isEmpty() && !state.loading) {
            item(key = "empty") {
                EmptyState(
                    emoji = "🔁",
                    title = "No recurring bills",
                    body = "Add rent, an EMI or a subscription and the app will tell you when " +
                        "this month's payment has not shown up yet.",
                )
            }
        } else {
            items(state.rows, key = { it.item.id }) { row ->
                RecurringRow(row = row, onClick = { editing = row.item })
            }
        }

        item(key = "note") {
            Text(
                text = "A bill counts as paid when a matching amount appears in the same month, " +
                    "within its tolerance. Nothing is created automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
            )
        }

        item(key = "tail") { Spacer(Modifier.height(96.dp)) }
    }
}

@Composable
private fun RecurringRow(row: RecurringRowUi, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = if (row.isPaid) "✅" else if (row.needsAttention) "⚠️" else "⏳",
            style = MaterialTheme.typography.titleMedium,
        )
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(text = row.item.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = buildList {
                    add("due on the ${row.item.dueDayOfMonth}")
                    row.category?.let { add("${it.emoji} ${it.name}") }
                    add(
                        when {
                            row.isPaid -> "paid"
                            row.needsAttention -> "overdue"
                            else -> "not yet"
                        },
                    )
                }.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = if (row.needsAttention) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        Text(
            text = Money.format(row.item.expectedAmountPaise),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun RecurringEditorDialog(
    existing: RecurringExpectedEntity?,
    categories: List<CategoryEntity>,
    initialLabel: String,
    initialAmountPaise: Long,
    initialCategoryId: Long?,
    onSave: (String, Long, Int, Long?) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var label by remember { mutableStateOf(initialLabel) }
    var amountText by remember {
        mutableStateOf(if (initialAmountPaise > 0L) (initialAmountPaise / 100L).toString() else "")
    }
    var dayText by remember { mutableStateOf((existing?.dueDayOfMonth ?: 1).toString()) }
    var categoryId by remember { mutableStateOf(initialCategoryId) }
    var pickingCategory by remember { mutableStateOf(false) }

    val amountPaise = Money.fromRupeeString(amountText) ?: 0L
    val day = dayText.toIntOrNull() ?: 0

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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "New recurring bill" else "Edit bill") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("What is it?") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Usual amount (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = dayText,
                    onValueChange = { dayText = it.filter { c -> c.isDigit() }.take(2) },
                    label = { Text("Day of the month (1–28)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { pickingCategory = true }
                        .padding(vertical = 10.dp),
                ) {
                    Text(
                        text = "Category",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    val chosen = categories.firstOrNull { it.id == categoryId }
                    Text(
                        text = chosen?.let { "${it.emoji}  ${it.name}" } ?: "Not set",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "Capped at 28 so a bill never skips February.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                onDelete?.let { delete ->
                    TextButton(onClick = delete) {
                        Text("Delete this bill", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(label, amountPaise, day, categoryId) },
                enabled = label.isNotBlank() && amountPaise > 0L && day in 1..28,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
