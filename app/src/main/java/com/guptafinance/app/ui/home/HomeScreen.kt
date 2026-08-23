package com.guptafinance.app.ui.home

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.domain.model.Direction
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.DayHeader
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.common.SectionHeader
import com.guptafinance.app.ui.common.StatTile
import com.guptafinance.app.ui.common.TxnRow
import com.guptafinance.app.ui.theme.AmountStyles
import com.guptafinance.app.ui.theme.MoneyColors
import com.guptafinance.app.ui.vmFactory

/**
 * The screen the app opens on, answering one question: **how much of this month is left?**
 *
 * Everything else on it is either a reason that number is what it is (spent, invested, lent) or
 * a reason it might be wrong (unreviewed captures, undeclared salary). The order top-to-bottom
 * is the order those matter: the figure, then what is blocking its accuracy, then the detail.
 */
@Composable
fun HomeScreen(
    onOpenReview: () -> Unit,
    onOpenTxn: (Long) -> Unit,
    onOpenDues: () -> Unit,
    onOpenAnalysis: () -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenRecurring: () -> Unit,
    onOpenSplit: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val vm: HomeViewModel = viewModel(
        factory = vmFactory {
            HomeViewModel(
                ledger = container.ledger,
                master = container.masterData,
                planning = container.planning,
                capture = container.capture,
            )
        },
    )
    val state by vm.state.collectAsState()

    var editingIncome by remember { mutableStateOf(false) }

    if (editingIncome) {
        DeclareIncomeDialog(
            monthLabel = state.month.label(),
            currentPaise = state.envelope.declaredIncomePaise,
            recordedPaise = state.envelope.recordedIncomePaise,
            onSave = {
                vm.setDeclaredIncome(it)
                editingIncome = false
            },
            onDismiss = { editingIncome = false },
        )
    }

    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    // Grouped here rather than in the ViewModel: it is a purely visual concern (the same list
    // ungrouped is what the widget wants), and the list is already capped at 30 rows.
    val grouped = remember(state.rows) { state.rows.groupBy { Days.startOfDay(it.occurredAt) } }

    LazyColumn(modifier = modifier.fillMaxWidth()) {

        item {
            MonthStepper(
                label = state.month.label(),
                canGoForward = !state.isCurrentMonth,
                onPrevious = vm::showPreviousMonth,
                onNext = vm::showNextMonth,
                onToday = vm::showCurrentMonth,
                showToday = !state.isCurrentMonth,
            )
        }

        item {
            LeftThisMonthCard(
                state = state,
                onDeclareIncome = { editingIncome = true },
            )
        }

        if (state.pendingCount > 0) {
            item {
                ActionBanner(
                    emoji = "📥",
                    title = "${state.pendingCount} to review",
                    body = "Captured from SMS and notifications. Confirm what they were so the " +
                        "totals above are right.",
                    actionLabel = "Review now",
                    onAction = onOpenReview,
                )
            }
        }

        if (state.envelope.incomeMismatch) {
            item {
                ActionBanner(
                    emoji = "🧾",
                    title = "Income looks higher than declared",
                    body = "You declared ${Money.format(state.envelope.declaredIncomePaise)} but " +
                        "${Money.format(state.envelope.recordedIncomePaise)} was recorded as " +
                        "coming in. Update the declared figure if it is out of date.",
                    actionLabel = "Update",
                    onAction = { editingIncome = true },
                )
            }
        }

        if (state.unrecognizedCount > 0) {
            item {
                ActionBanner(
                    emoji = "❓",
                    title = "${state.unrecognizedCount} messages not understood",
                    body = "Some bank messages did not match any known format. Nothing was lost — " +
                        "they can be read again later.",
                    actionLabel = "Open settings",
                    onAction = onOpenSettings,
                )
            }
        }

        item { SectionHeader("This month") }

        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                StatTile(
                    label = "Spent",
                    paise = state.envelope.totals.spentPaise,
                    color = MoneyColors.outflow,
                    onClick = onOpenAnalysis,
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = "Invested",
                    paise = state.envelope.totals.investedPaise,
                    color = MoneyColors.investment,
                    onClick = onOpenAnalysis,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                StatTile(
                    label = "To get back",
                    paise = state.receivablePaise,
                    color = MoneyColors.inflow,
                    caption = "all time",
                    onClick = onOpenDues,
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = "You owe",
                    paise = state.payablePaise,
                    color = MoneyColors.outflow,
                    caption = "all time",
                    onClick = onOpenDues,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item {
            QuickLinks(
                onOpenBudgets = onOpenBudgets,
                onOpenRecurring = onOpenRecurring,
                onOpenSplit = onOpenSplit,
                onOpenAnalysis = onOpenAnalysis,
            )
        }

        item { SectionHeader("Recent") }

        if (state.rows.isEmpty()) {
            item {
                EmptyState(
                    emoji = "🌱",
                    title = "Nothing recorded yet",
                    body = "Payments picked up from your bank SMS will appear here for review. " +
                        "You can also tap + to enter one yourself.",
                )
            }
        } else {
            grouped.forEach { (dayStart, rows) ->
                item(key = "day-$dayStart") {
                    DayHeader(
                        epochMillis = dayStart,
                        // Only the day's outflow, not a net figure: a day with ₹5,000 salary
                        // and ₹500 of food is not a "₹4,500 day" in any useful sense.
                        totalPaise = rows
                            .filter { it.type.direction == Direction.OUT }
                            .sumOf { it.amountPaise },
                    )
                }
                items(rows, key = { it.id }) { row ->
                    TxnRow(row = row, onClick = { onOpenTxn(row.id) })
                }
            }
        }

        item { Spacer(Modifier.height(96.dp)) } // clear of the FAB and bottom bar
    }
}

@Composable
private fun MonthStepper(
    label: String,
    canGoForward: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
    showToday: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        IconButton(onClick = onPrevious) {
            Icon(Icons.Default.ChevronLeft, contentDescription = "Previous month")
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (showToday) {
            TextButton(onClick = onToday) { Text("Today") }
        }
        IconButton(onClick = onNext, enabled = canGoForward) {
            Icon(Icons.Default.ChevronRight, contentDescription = "Next month")
        }
    }
}

/**
 * The headline card.
 *
 * When no salary has been declared this card does not show a "left" figure computed from
 * captured credits alone — it asks for the number instead. That is the one input the whole
 * envelope depends on, and guessing it silently would make every figure below wrong in a way
 * the user could not see.
 */
@Composable
private fun LeftThisMonthCard(
    state: HomeUiState,
    onDeclareIncome: () -> Unit,
) {
    val envelope = state.envelope
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(
                text = if (envelope.isOverspent) "Over budget by" else "Left this month",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = Money.format(
                    if (envelope.isOverspent) -envelope.leftPaise else envelope.leftPaise,
                ),
                style = AmountStyles.headline,
                color = if (envelope.isOverspent) MoneyColors.outflow else MoneyColors.inflow,
            )
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { envelope.usedFraction },
                color = if (envelope.isOverspent) {
                    MoneyColors.outflow
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                Text(
                    text = "${Money.format(envelope.totalOutPaise)} used",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "of ${Money.format(envelope.totalInPaise)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (envelope.carryOverPaise != 0L) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Includes ${Money.format(envelope.carryOverPaise)} carried over " +
                        "from last month",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!envelope.isDeclared) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Tell the app what came in this month and it can work out what is " +
                        "safe to spend.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = onDeclareIncome) { Text("Enter this month's income") }
            } else {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val allowance = state.dailyAllowancePaise
                    Text(
                        text = when {
                            !state.isCurrentMonth ->
                                "Income declared: ${Money.format(envelope.declaredIncomePaise)}"
                            allowance != null ->
                                "About ${Money.format(allowance)} a day for the " +
                                    "${state.daysLeft} days left"
                            else -> "Nothing left for the ${state.daysLeft} days remaining"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDeclareIncome) { Text("Edit") }
                }
            }
        }
    }
}

@Composable
private fun ActionBanner(
    emoji: String,
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier.padding(14.dp),
        ) {
            Text(text = emoji, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Spacer(Modifier.height(4.dp))
                OutlinedButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}

@Composable
private fun QuickLinks(
    onOpenBudgets: () -> Unit,
    onOpenRecurring: () -> Unit,
    onOpenSplit: () -> Unit,
    onOpenAnalysis: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        QuickLink("🎯", "Budgets", onOpenBudgets, Modifier.weight(1f))
        QuickLink("🔔", "Bills", onOpenRecurring, Modifier.weight(1f))
        QuickLink("🧮", "Split", onOpenSplit, Modifier.weight(1f))
        QuickLink("📊", "Charts", onOpenAnalysis, Modifier.weight(1f))
    }
}

@Composable
private fun QuickLink(
    emoji: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        ) {
            Text(text = emoji, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DeclareIncomeDialog(
    monthLabel: String,
    currentPaise: Long,
    recordedPaise: Long,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Pre-filled with the current figure in plain rupees — no grouping separators, because the
    // field is about to be edited and a comma is one more character to delete.
    var text by remember {
        mutableStateOf(if (currentPaise > 0L) (currentPaise / 100L).toString() else "")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Income for $monthLabel") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Salary and anything else that came in. The app never reads your bank " +
                        "balance — this is the figure it works from.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { input -> text = input.filter { it.isDigit() || it == '.' } },
                    label = { Text("Amount in ₹") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (recordedPaise > 0L) {
                    Text(
                        text = "For reference, ${Money.format(recordedPaise)} of income was " +
                            "captured this month.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
