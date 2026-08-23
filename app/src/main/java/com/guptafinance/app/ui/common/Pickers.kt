package com.guptafinance.app.ui.common

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.domain.model.CategoryKind
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.domain.time.zone
import java.time.Instant
import java.time.LocalDateTime

/**
 * The pickers behind every "who / what / which account" choice in the app.
 *
 * These are dialogs rather than bottom sheets, and that is a deliberate trade. `ModalBottomSheet`
 * is the more modern Material pattern, but it is still an experimental API in Material 3 and it
 * brings its own gesture and insets behaviour to debug; a dialog with a bounded scrolling list
 * is stable, keyboard-safe, and identical on every Android version this app supports. The
 * choice being made here is always a short one — pick a name, pick a category — so the extra
 * polish of a sheet buys very little.
 */

/** One selectable line in a picker. */
@Composable
private fun PickerRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leading: String? = null,
    supporting: String? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        if (leading != null) {
            Text(text = leading, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (supporting != null) {
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "selected",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * What kind of movement this was.
 *
 * This is the single most important control in the app. The capture pipeline can tell that
 * ₹500 left the account and that the counterparty string was "KARAN"; it cannot tell whether
 * that was a loan to Karan, Karan's share of a cab, or Karan being paid back. Only the user
 * knows, so the choice is made explicit and put one tap away on every pending row rather than
 * hidden behind an edit screen.
 */
@Composable
fun TypePickerDialog(
    current: TxnType,
    onPick: (TxnType) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("What kind of entry?") },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                TxnType.entries.forEach { type ->
                    PickerRow(
                        label = type.label,
                        supporting = explain(type),
                        leading = emojiForType(type),
                        selected = type == current,
                        onClick = { onPick(type) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun explain(type: TxnType): String = when (type) {
    TxnType.EXPENSE -> "Money spent and gone"
    TxnType.INCOME -> "Salary, refund, gift received"
    TxnType.LENT -> "They owe you this back"
    TxnType.BORROWED -> "You owe this back"
    TxnType.REPAYMENT_IN -> "Someone settled what they owed you"
    TxnType.REPAYMENT_OUT -> "You settled what you owed"
    TxnType.INVESTMENT -> "Set aside, not spent"
    TxnType.DIVESTMENT -> "Taken back out of an investment"
    TxnType.TRANSFER -> "Between your own accounts"
}

@Composable
fun CategoryPickerDialog(
    categories: List<CategoryEntity>,
    current: Long?,
    onPick: (Long?) -> Unit,
    onDismiss: () -> Unit,
    kind: CategoryKind? = null,
    onCreateNew: (() -> Unit)? = null,
) {
    val shown = remember(categories, kind) {
        categories.filter { kind == null || it.kind == kind }.sortedBy { it.sortOrder }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Category") },
        text = {
            if (shown.isEmpty()) {
                Text("No categories of this kind yet.")
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(shown, key = { it.id }) { category ->
                        PickerRow(
                            label = category.name,
                            leading = category.emoji,
                            selected = category.id == current,
                            onClick = { onPick(category.id) },
                        )
                    }
                }
            }
        },
        dismissButton = {
            Row {
                if (onCreateNew != null) {
                    TextButton(onClick = onCreateNew) { Text("New") }
                }
                TextButton(onClick = { onPick(null) }) { Text("Clear") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Pick a person, with a filter box.
 *
 * The filter is not optional polish: after a contact sync this list is however many people are
 * in the phone, which for most people is several hundred. A picker that only scrolls would be
 * unusable for the exact case it exists to serve.
 */
@Composable
fun PersonPickerDialog(
    people: List<PersonEntity>,
    current: Long?,
    onPick: (Long?) -> Unit,
    onDismiss: () -> Unit,
    onCreateNew: ((String) -> Unit)? = null,
) {
    var query by remember { mutableStateOf("") }
    val shown = remember(people, query) {
        if (query.isBlank()) {
            people
        } else {
            people.filter {
                it.name.contains(query, ignoreCase = true) ||
                    it.phone?.contains(query) == true
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Who was this with?") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.heightIn(max = 440.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (shown.isEmpty()) {
                    Text(
                        text = if (people.isEmpty()) {
                            "No people yet. Sync your contacts in Settings, or add one below."
                        } else {
                            "Nobody matches \"$query\"."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(shown, key = { it.id }) { person ->
                            PickerRow(
                                label = person.name,
                                supporting = person.phone,
                                selected = person.id == current,
                                onClick = { onPick(person.id) },
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            Row {
                if (onCreateNew != null && query.isNotBlank()) {
                    TextButton(onClick = { onCreateNew(query.trim()) }) { Text("Add \"$query\"") }
                }
                TextButton(onClick = { onPick(null) }) { Text("Clear") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
fun AccountPickerDialog(
    accounts: List<AccountEntity>,
    current: Long?,
    onPick: (Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Which account?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(accounts, key = { it.id }) { account ->
                    PickerRow(
                        label = account.name,
                        supporting = account.last4?.let { "ending $it" },
                        selected = account.id == current,
                        onClick = { onPick(account.id) },
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = { onPick(null) }) { Text("Clear") } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Date and time, using the platform's own dialogs.
 *
 * Material 3's `DatePicker` is still an experimental API, and this is a case where the
 * platform version is not a compromise: it is the picker the user already knows, it handles
 * locale and calendar settings without help, and it costs no Compose surface area.
 *
 * The time dialog is chained inside the date callback rather than shown alongside it, because
 * a transaction has one instant, not a date and a separate time — and asking for them in
 * sequence means the second dialog can start from the hour the user just implied.
 */
fun showDateTimePicker(
    context: Context,
    initialMillis: Long,
    onPicked: (Long) -> Unit,
) {
    val initial = Instant.ofEpochMilli(initialMillis).atZone(zone())
    DatePickerDialog(
        context,
        { _, year, monthIndex, dayOfMonth ->
            TimePickerDialog(
                context,
                { _, hour, minute ->
                    // monthIndex is 0-based in the platform dialog and 1-based in java.time.
                    val picked = LocalDateTime.of(year, monthIndex + 1, dayOfMonth, hour, minute)
                    onPicked(picked.atZone(zone()).toInstant().toEpochMilli())
                },
                initial.hour,
                initial.minute,
                false,
            ).show()
        },
        initial.year,
        initial.monthValue - 1,
        initial.dayOfMonth,
    ).show()
}
