package com.guptafinance.app.ui.analysis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.data.query.MonthTotalsRow
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.domain.time.MonthKey
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.charts.ChartLegend
import com.guptafinance.app.ui.charts.ChartSlice
import com.guptafinance.app.ui.charts.DailyBarChart
import com.guptafinance.app.ui.charts.DonutChart
import com.guptafinance.app.ui.charts.sliceColor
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
import kotlinx.coroutines.flow.stateIn

/** Which of the three chartable kinds of movement the ring is showing. */
enum class AnalysisLens(val label: String, val type: TxnType) {
    SPENDING("Spending", TxnType.EXPENSE),
    INVESTMENT("Investing", TxnType.INVESTMENT),
    INCOME("Income", TxnType.INCOME),
}

data class AnalysisUiState(
    val month: MonthKey = MonthKey.current(),
    val lens: AnalysisLens = AnalysisLens.SPENDING,
    val slices: List<ChartSlice> = emptyList(),
    /** Paise per day, index 0 = the 1st, always the month's full length. */
    val daily: List<Long> = emptyList(),
    val totals: MonthTotalsRow = MonthTotalsRow.EMPTY,
    val loading: Boolean = true,
) {
    val lensTotalPaise: Long get() = slices.sumOf { it.valuePaise }
    val isCurrentMonth: Boolean get() = month == MonthKey.current()
    val busiestDayPaise: Long get() = daily.maxOrNull() ?: 0L
    val averagePerDayPaise: Long
        get() {
            val days = month.dayOfMonthElapsed().coerceAtLeast(1)
            return totals.spentPaise / days
        }

    /**
     * Spending the ring cannot show, because those entries have no category.
     *
     * Only meaningful under the Spending lens — that is the only one whose total has a
     * month-total counterpart to compare against. Zero or negative means nothing is missing.
     */
    val uncategorisedSpendPaise: Long
        get() = if (lens == AnalysisLens.SPENDING) {
            (totals.spentPaise - lensTotalPaise).coerceAtLeast(0L)
        } else {
            0L
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AnalysisViewModel(
    private val ledger: LedgerRepository,
    private val master: MasterDataRepository,
) : ViewModel() {

    private val month = MutableStateFlow(MonthKey.current())
    private val lens = MutableStateFlow(AnalysisLens.SPENDING)

    /**
     * Recombined whenever the month or the lens changes.
     *
     * `flatMapLatest` on the pair rather than on each separately: the category totals query is
     * keyed by both, so a month change while the Investing lens is active must not briefly
     * re-run the expense query for the new month and flash the wrong ring.
     */
    private val slices = combine(month, lens) { key, which -> key to which }
        .flatMapLatest { (key, which) ->
            combine(
                ledger.observeCategoryTotals(which.type, key),
                master.observeCategoriesById(),
            ) { totals, categories ->
                totals
                    .sortedByDescending { it.totalPaise }
                    .mapIndexed { index, row ->
                        val category = categories[row.categoryId]
                        ChartSlice(
                            label = category?.name ?: "Uncategorised",
                            valuePaise = row.totalPaise,
                            color = sliceColor(category?.colorArgb, index),
                            emoji = category?.emoji.orEmpty(),
                        )
                    }
            }
        }

    private val monthShape = month.flatMapLatest { key ->
        combine(
            ledger.observeDailySpend(key),
            ledger.observeMonthTotals(key),
        ) { dailyRows, totals ->
            // The DAO returns only days that had spending. The chart needs one slot per real day
            // of the month, so the gaps are filled here rather than in the Canvas — a chart that
            // plots only non-empty days compresses a quiet fortnight into a smooth line.
            val perDay = LongArray(key.lengthInDays)
            dailyRows.forEach { row ->
                val dayOfMonth = Days.dayEpochToDayOfMonth(row.dayEpoch)
                if (dayOfMonth in 1..perDay.size) perDay[dayOfMonth - 1] = row.totalPaise
            }
            perDay.toList() to totals
        }
    }

    val state: StateFlow<AnalysisUiState> = combine(
        month,
        lens,
        slices,
        monthShape,
    ) { key, which, ring, shape ->
        AnalysisUiState(
            month = key,
            lens = which,
            slices = ring,
            daily = shape.first,
            totals = shape.second,
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnalysisUiState())

    fun setLens(which: AnalysisLens) { lens.value = which }

    fun showPreviousMonth() { month.value = month.value.previous() }

    /** Blocked past the current month: there is nothing to analyse in a month that has not begun. */
    fun showNextMonth() {
        val target = month.value.next()
        if (target <= MonthKey.current()) month.value = target
    }
}

/**
 * Where the money went, by category and by day.
 *
 * Two charts, because they answer different questions. The ring answers "what am I spending on",
 * which is a proportion. The bars answer "when did it go", which is what makes a single ₹8,000
 * Saturday visible instead of averaged away across the month.
 */
@Composable
fun AnalysisScreen(
    onOpenBudgets: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val vm: AnalysisViewModel = viewModel(
        factory = vmFactory { AnalysisViewModel(container.ledger, container.masterData) },
    )
    val state by vm.state.collectAsState()
    val palette = LocalMoneyPalette.current

    val lensColor: Color = when (state.lens) {
        AnalysisLens.SPENDING -> palette.outflow
        AnalysisLens.INVESTMENT -> palette.investment
        AnalysisLens.INCOME -> palette.inflow
    }

    LazyColumn(modifier.fillMaxSize()) {

        item(key = "stepper") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            ) {
                IconButton(onClick = vm::showPreviousMonth) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "Previous month")
                }
                Text(
                    text = state.month.label(),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = vm::showNextMonth,
                    enabled = !state.isCurrentMonth,
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "Next month")
                }
            }
        }

        item(key = "lens") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                AnalysisLens.entries.forEach { which ->
                    FilterChip(
                        selected = state.lens == which,
                        onClick = { vm.setLens(which) },
                        label = { Text(which.label) },
                    )
                }
            }
        }

        if (state.slices.isEmpty() && !state.loading) {
            item(key = "empty") {
                EmptyState(
                    emoji = "📊",
                    title = "Nothing to chart yet",
                    body = "Once ${state.month.label()} has a few categorised entries, the split " +
                        "shows up here. Entries with no category are left out of the ring.",
                )
            }
        } else {
            item(key = "donut") {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    DonutChart(
                        slices = state.slices,
                        centerLabel = state.lens.label,
                        centerValuePaise = state.lensTotalPaise,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    ChartLegend(slices = state.slices, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        item(key = "daily") {
            HorizontalDivider()
            SectionHeader("Spending by day")
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                DailyBarChart(
                    dailyPaise = state.daily,
                    barColor = palette.outflow,
                    todayIndex = if (state.isCurrentMonth) {
                        state.month.dayOfMonthElapsed() - 1
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    Text(
                        text = "1",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = state.month.lengthInDays.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item(key = "totals") {
            SectionHeader("The month in figures")
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 16.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile(
                        label = "Spent",
                        paise = state.totals.spentPaise,
                        color = palette.outflow,
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "Invested",
                        paise = state.totals.investedPaise,
                        color = palette.investment,
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "Came in",
                        paise = state.totals.incomePaise,
                        color = palette.inflow,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile(
                        label = "Per day so far",
                        paise = state.averagePerDayPaise,
                        caption = "spending only",
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "Busiest day",
                        paise = state.busiestDayPaise,
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "Lent out",
                        paise = state.totals.lentPaise,
                        caption = "this month",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item(key = "budgets") {
            Column(Modifier.padding(16.dp)) {
                AssistChip(
                    onClick = onOpenBudgets,
                    label = { Text("Set monthly limits") },
                )
                if (state.uncategorisedSpendPaise > 0L) {
                    Text(
                        text = "${Money.format(state.uncategorisedSpendPaise)} of this month's " +
                            "spending has no category yet, so it is in the totals above but not " +
                            "in the ring. Review pending entries to place it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        }

        item(key = "tail") { Spacer(Modifier.height(96.dp)) }
    }
}
