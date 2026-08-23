package com.guptafinance.app.ui.budget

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
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.data.repo.PlanningRepository
import com.guptafinance.app.domain.model.CategoryKind
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.time.MonthKey
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.CategoryBadge
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.common.SectionHeader
import com.guptafinance.app.ui.common.StatTile
import com.guptafinance.app.ui.theme.LocalMoneyPalette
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

/** One spending category with its limit and what has gone through it this month. */
data class BudgetRowUi(
    val category: CategoryEntity,
    val limitPaise: Long,
    val spentPaise: Long,
) {
    val hasLimit: Boolean get() = limitPaise > 0L
    val remainingPaise: Long get() = limitPaise - spentPaise
    val isOver: Boolean get() = hasLimit && spentPaise > limitPaise
    val fraction: Float
        get() = if (!hasLimit) {
            0f
        } else {
            (spentPaise.toFloat() / limitPaise.toFloat()).coerceIn(0f, 1f)
        }
}

data class BudgetsUiState(
    val month: MonthKey = MonthKey.current(),
    val withLimits: List<BudgetRowUi> = emptyList(),
    val withoutLimits: List<BudgetRowUi> = emptyList(),
    val loading: Boolean = true,
) {
    val totalLimitPaise: Long get() = withLimits.sumOf { it.limitPaise }
    val totalSpentPaise: Long get() = withLimits.sumOf { it.spentPaise }
    val overCount: Int get() = withLimits.count { it.isOver }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BudgetsViewModel(
    private val ledger: LedgerRepository,
    master: MasterDataRepository,
    private val planning: PlanningRepository,
) : ViewModel() {

    private val month = MutableStateFlow(MonthKey.current())

    /**
     * Bumped after every write so the spend figures refetch.
     *
     * The limits arrive as a Flow, but "spent in this category this month" is a suspend query
     * per category rather than an observable one — recomputing it on a ticker is what keeps the
     * bars honest without adding thirteen more DAO observers.
     */
    private val refresh = MutableStateFlow(0)

    val state: StateFlow<BudgetsUiState> = combine(
        month,
        master.observeCategories(CategoryKind.EXPENSE),
        planning.observeBudgets(),
        refresh,
    ) { key, categories, budgets, _ ->
        Triple(key, categories, budgets)
    }.flatMapLatest { (key, categories, budgets) ->
        val limits = budgets.associate { it.categoryId to it.monthlyLimitPaise }
        flow {
            val rows = categories.map { category ->
                BudgetRowUi(
                    category = category,
                    limitPaise = limits[category.id] ?: 0L,
                    spentPaise = ledger.spentInCategory(category.id, key),
                )
            }
            emit(
                BudgetsUiState(
                    month = key,
                    withLimits = rows.filter { it.hasLimit }
                        .sortedByDescending { it.fraction },
                    withoutLimits = rows.filter { !it.hasLimit }
                        .sortedByDescending { it.spentPaise },
                    loading = false,
                ),
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BudgetsUiState())

    fun showPreviousMonth() { month.value = month.value.previous() }

    fun showNextMonth() {
        val target = month.value.next()
        if (target <= MonthKey.current()) month.value = target
    }

    /** A limit of zero removes it, which is how the repository already reads the value. */
    fun setLimit(categoryId: Long, limitPaise: Long) {
        viewModelScope.launch {
            planning.setBudget(categoryId, limitPaise)
            refresh.value += 1
        }
    }
}

/**
 * Monthly limits, per spending category.
 *
 * Deliberately not a single "budget" figure. A month where ₹9,000 went on food and ₹200 on
 * travel is a completely different month from the reverse, and one total hides both.
 */
@Composable
fun BudgetsScreen(modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val vm: BudgetsViewModel = viewModel(
        factory = vmFactory {
            BudgetsViewModel(container.ledger, container.masterData, container.planning)
        },
    )
    val state by vm.state.collectAsState()
    val palette = LocalMoneyPalette.current

    var editing by remember { mutableStateOf<BudgetRowUi?>(null) }

    editing?.let { row ->
        LimitDialog(
            row = row,
            onSave = { paise ->
                vm.setLimit(row.category.id, paise)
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
                TextButton(
                    onClick = vm::showNextMonth,
                    enabled = state.month < MonthKey.current(),
                ) { Text("›") }
            }
        }

        if (state.withLimits.isNotEmpty()) {
            item(key = "summary") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                ) {
                    StatTile(
                        label = "Limits set",
                        paise = state.totalLimitPaise,
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "Used",
                        paise = state.totalSpentPaise,
                        color = if (state.totalSpentPaise > state.totalLimitPaise) {
                            palette.outflow
                        } else {
                            null
                        },
                        caption = if (state.overCount > 0) {
                            "${state.overCount} over limit"
                        } else {
                            "within limits"
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                HorizontalDivider(Modifier.padding(top = 12.dp))
            }
        }

        if (state.withLimits.isEmpty() && !state.loading) {
            item(key = "empty") {
                EmptyState(
                    emoji = "🎯",
                    title = "No limits yet",
                    body = "Pick a category below and set what you want to keep it under. " +
                        "The app warns you once you cross it — it never blocks anything.",
                )
            }
        } else {
            item(key = "limits-header") { SectionHeader("With a limit") }
            items(state.withLimits, key = { "lim-${it.category.id}" }) { row ->
                BudgetRow(row = row, tint = palette.outflow, onClick = { editing = row })
            }
        }

        item(key = "others-header") { SectionHeader("No limit set") }
        items(state.withoutLimits, key = { "no-${it.category.id}" }) { row ->
            BudgetRow(row = row, tint = palette.outflow, onClick = { editing = row })
        }

        item(key = "note") {
            Text(
                text = "Limits apply to every month, not just this one. Entries with no category " +
                    "are not counted against any limit.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
            )
        }

        item(key = "tail") { Spacer(Modifier.height(96.dp)) }
    }
}

@Composable
private fun BudgetRow(row: BudgetRowUi, tint: Color, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryBadge(emoji = row.category.emoji, colorArgb = row.category.colorArgb, size = 32)
            Text(
                text = row.category.name,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f).padding(start = 10.dp),
            )
            Text(
                text = if (row.hasLimit) {
                    "${Money.format(row.spentPaise)} / ${Money.format(row.limitPaise)}"
                } else {
                    Money.format(row.spentPaise)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (row.isOver) tint else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (row.hasLimit) {
            LinearProgressIndicator(
                progress = { row.fraction },
                color = if (row.isOver) tint else MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            Text(
                text = if (row.isOver) {
                    "${Money.format(-row.remainingPaise)} over"
                } else {
                    "${Money.format(row.remainingPaise)} left"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (row.isOver) tint else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun LimitDialog(
    row: BudgetRowUi,
    onSave: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember {
        mutableStateOf(if (row.hasLimit) (row.limitPaise / 100L).toString() else "")
    }
    val paise = Money.fromRupeeString(text) ?: 0L
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${row.category.emoji}  ${row.category.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Monthly limit (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "${Money.format(row.spentPaise)} has gone through this category so far " +
                        "this month.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Leave it empty, or set it to zero, to remove the limit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { Button(onClick = { onSave(paise) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
