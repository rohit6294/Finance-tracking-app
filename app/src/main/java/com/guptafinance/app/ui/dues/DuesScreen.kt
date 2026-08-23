package com.guptafinance.app.ui.dues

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import com.guptafinance.app.data.query.PersonDueRow
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.common.SectionHeader
import com.guptafinance.app.ui.common.StatTile
import com.guptafinance.app.ui.theme.LocalMoneyPalette
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlin.math.abs

/** One open balance, with the name already resolved. */
data class DueRowUi(
    val personId: Long,
    val name: String,
    val netPaise: Long,
    val grossReceivablePaise: Long,
    val grossPayablePaise: Long,
    val lastActivityAt: Long,
) {
    /** True when money is open in both directions, which is worth showing rather than hiding. */
    val isTwoWay: Boolean get() = grossReceivablePaise > 0L && grossPayablePaise > 0L
}

data class DuesUiState(
    val owedToMe: List<DueRowUi> = emptyList(),
    val owedByMe: List<DueRowUi> = emptyList(),
    val loading: Boolean = true,
) {
    val receivablePaise: Long get() = owedToMe.sumOf { it.netPaise }
    val payablePaise: Long get() = owedByMe.sumOf { abs(it.netPaise) }
    val netPaise: Long get() = receivablePaise - payablePaise
    val isEmpty: Boolean get() = owedToMe.isEmpty() && owedByMe.isEmpty()
}

class DuesViewModel(
    ledger: LedgerRepository,
    master: MasterDataRepository,
) : ViewModel() {

    val state: StateFlow<DuesUiState> = combine(
        ledger.observeAllDues(),
        master.observeAllPeople(),
    ) { dues, people ->
        val names = people.associate { it.id to it.name }
        // Rows are netted per person before being split into the two lists. Someone you lent
        // ₹2,000 and who has repaid ₹1,500 belongs in one list at ₹500, not in both at once.
        val rows = dues
            .filter { it.netPaise != 0L }
            .map { it.toRowUi(names[it.personId]) }
        DuesUiState(
            owedToMe = rows.filter { it.netPaise > 0L }.sortedByDescending { it.netPaise },
            owedByMe = rows.filter { it.netPaise < 0L }.sortedBy { it.netPaise },
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DuesUiState())

    private fun PersonDueRow.toRowUi(name: String?) = DueRowUi(
        personId = personId,
        // A due with no matching person row can only come from a deleted contact; showing the
        // amount under a placeholder is better than dropping money out of the total silently.
        name = name ?: "Someone (removed)",
        netPaise = netPaise,
        grossReceivablePaise = receivablePaise,
        grossPayablePaise = payablePaise,
        lastActivityAt = lastActivityAt,
    )
}

/**
 * Who owes what, both directions.
 *
 * This is the screen the whole app was asked for: "checking I am yet to get money from whom and
 * how much, and how much I have to give". It is intentionally two flat lists and one net figure
 * — no charts, no history — because the question is always "how much, from whom, right now".
 */
@Composable
fun DuesScreen(
    onOpenPerson: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val vm: DuesViewModel = viewModel(
        factory = vmFactory { DuesViewModel(container.ledger, container.masterData) },
    )
    val state by vm.state.collectAsState()
    val palette = LocalMoneyPalette.current

    LazyColumn(modifier.fillMaxSize()) {

        item(key = "summary") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                StatTile(
                    label = "To get back",
                    paise = state.receivablePaise,
                    color = palette.inflow,
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = "You owe",
                    paise = state.payablePaise,
                    color = palette.outflow,
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = "Net",
                    paise = abs(state.netPaise),
                    caption = when {
                        state.netPaise > 0L -> "in your favour"
                        state.netPaise < 0L -> "against you"
                        else -> "level"
                    },
                    color = if (state.netPaise >= 0L) palette.inflow else palette.outflow,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider()
        }

        if (state.isEmpty && !state.loading) {
            item(key = "empty") {
                EmptyState(
                    emoji = "🤝",
                    title = "Nothing outstanding",
                    body = "When you mark an entry as lent or borrowed, the running balance " +
                        "with that person shows up here until it is settled.",
                )
            }
        }

        if (state.owedToMe.isNotEmpty()) {
            item(key = "in-header") { SectionHeader("They owe you") }
            items(state.owedToMe, key = { "in-${it.personId}" }) { row ->
                DueRow(
                    row = row,
                    tint = palette.inflow,
                    onClick = { onOpenPerson(row.personId) },
                )
            }
        }

        if (state.owedByMe.isNotEmpty()) {
            item(key = "out-header") { SectionHeader("You owe them") }
            items(state.owedByMe, key = { "out-${it.personId}" }) { row ->
                DueRow(
                    row = row,
                    tint = palette.outflow,
                    onClick = { onOpenPerson(row.personId) },
                )
            }
        }

        item(key = "note") {
            Text(
                text = "Tap anyone to see every entry with them, or to record a repayment.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
            )
        }

        item(key = "tail") { Spacer(Modifier.height(96.dp)) }
    }
}

@Composable
private fun DueRow(
    row: DueRowUi,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(text = row.name, style = MaterialTheme.typography.bodyLarge)
                val detail = buildList {
                    if (row.lastActivityAt > 0L) add("last ${Days.header(row.lastActivityAt)}")
                    if (row.isTwoWay) {
                        add(
                            "${Money.format(row.grossReceivablePaise)} out · " +
                                "${Money.format(row.grossPayablePaise)} owed",
                        )
                    }
                }.joinToString(" · ")
                if (detail.isNotBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = Money.format(abs(row.netPaise)),
                style = MaterialTheme.typography.titleMedium,
                color = tint,
            )
        }
    }
}
