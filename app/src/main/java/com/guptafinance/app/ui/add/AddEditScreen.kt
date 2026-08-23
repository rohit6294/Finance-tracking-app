package com.guptafinance.app.ui.add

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.Routes
import com.guptafinance.app.ui.common.AccountPickerDialog
import com.guptafinance.app.ui.common.CategoryPickerDialog
import com.guptafinance.app.ui.common.PersonPickerDialog
import com.guptafinance.app.ui.common.TypePickerDialog
import com.guptafinance.app.ui.common.moneyColorFor
import com.guptafinance.app.ui.common.showDateTimePicker
import com.guptafinance.app.ui.review.kindFor
import com.guptafinance.app.ui.theme.AmountStyles
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * What is being typed. Held as a string, not a number.
 *
 * The pad appends characters, so the in-progress value has states no number can hold: "1", "1."
 * and "1.0" are three different things to a person mid-entry and all equal to 1 as a Double.
 * It becomes paise once, at save, through [Money.fromRupeeString].
 */
data class AddUiState(
    val amountText: String = "",
    val type: TxnType = TxnType.EXPENSE,
    val categoryId: Long? = null,
    val personId: Long? = null,
    val accountId: Long? = null,
    val occurredAt: Long = 0L,
    val note: String = "",
    val categories: List<CategoryEntity> = emptyList(),
    val people: List<PersonEntity> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val isEdit: Boolean = false,
    val loading: Boolean = true,
    val saved: Boolean = false,
) {
    val amountPaise: Long get() = Money.fromRupeeString(amountText) ?: 0L
    val canSave: Boolean get() = amountPaise > 0L
}

class AddEditViewModel(
    private val txnId: Long,
    private val ledger: LedgerRepository,
    private val master: MasterDataRepository,
) : ViewModel() {

    private val form = MutableStateFlow(
        AddUiState(
            occurredAt = System.currentTimeMillis(),
            isEdit = txnId != Routes.NEW_ENTRY,
        ),
    )

    val state: StateFlow<AddUiState> = combine(
        form,
        master.observeCategories(),
        master.observeAllPeople(),
        master.observeAccountsById(),
    ) { current, categories, people, accountsById ->
        current.copy(
            categories = categories,
            people = people,
            accounts = accountsById.values.sortedBy { it.sortOrder },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), form.value)

    init {
        viewModelScope.launch {
            if (txnId != Routes.NEW_ENTRY) {
                val existing = ledger.findById(txnId)
                if (existing != null) {
                    form.value = form.value.copy(
                        // Whole rupees when there are no paise, so the pad does not open on
                        // "500.00" and make the user delete three characters to type 5000.
                        amountText = rupeeText(existing.amountPaise),
                        type = existing.type,
                        categoryId = existing.categoryId,
                        personId = existing.personId,
                        accountId = existing.accountId,
                        occurredAt = existing.occurredAt,
                        note = existing.note.orEmpty(),
                        loading = false,
                    )
                    return@launch
                }
            } else {
                // Cash is the sensible default for a hand-typed entry: anything from a bank or
                // card would have arrived as an SMS instead of being typed.
                form.value = form.value.copy(accountId = master.cashAccountId())
            }
            form.value = form.value.copy(loading = false)
        }
    }

    fun press(key: String) {
        val current = form.value.amountText
        val next = when {
            key == "." && current.contains('.') -> current
            key == "." && current.isEmpty() -> "0."
            // Two decimal places and no more: paise are the smallest unit that exists.
            current.contains('.') && current.substringAfter('.').length >= 2 -> current
            current == "0" && key != "." -> key
            current.length >= MAX_DIGITS -> current
            else -> current + key
        }
        form.value = form.value.copy(amountText = next)
    }

    fun backspace() {
        form.value = form.value.copy(amountText = form.value.amountText.dropLast(1))
    }

    fun setType(type: TxnType) {
        // Clearing the category on a type change is deliberate: a "Groceries" category makes no
        // sense on an entry the user just changed to INVESTMENT, and silently keeping it would
        // put grocery spending in the investment charts.
        val keep = kindFor(type) == kindFor(form.value.type)
        form.value = form.value.copy(
            type = type,
            categoryId = if (keep) form.value.categoryId else null,
        )
    }

    fun setCategory(id: Long?) { form.value = form.value.copy(categoryId = id) }

    fun setPerson(id: Long?) { form.value = form.value.copy(personId = id) }

    fun setAccount(id: Long?) { form.value = form.value.copy(accountId = id) }

    fun setOccurredAt(millis: Long) { form.value = form.value.copy(occurredAt = millis) }

    fun setNote(text: String) { form.value = form.value.copy(note = text) }

    fun addPerson(name: String, onCreated: (Long) -> Unit) {
        viewModelScope.launch { onCreated(master.addPerson(name)) }
    }

    fun save() {
        val snapshot = form.value
        if (!snapshot.canSave) return
        viewModelScope.launch {
            if (txnId == Routes.NEW_ENTRY) {
                ledger.addManual(
                    amountPaise = snapshot.amountPaise,
                    type = snapshot.type,
                    occurredAt = snapshot.occurredAt,
                    categoryId = snapshot.categoryId,
                    personId = snapshot.personId,
                    accountId = snapshot.accountId,
                    note = snapshot.note.takeIf { it.isNotBlank() },
                )
            } else {
                val existing = ledger.findById(txnId) ?: return@launch
                ledger.save(
                    existing.copy(
                        amountPaise = snapshot.amountPaise,
                        type = snapshot.type,
                        categoryId = snapshot.categoryId,
                        personId = snapshot.personId,
                        accountId = snapshot.accountId,
                        occurredAt = snapshot.occurredAt,
                        note = snapshot.note.takeIf { it.isNotBlank() },
                    ),
                )
            }
            form.value = form.value.copy(saved = true)
        }
    }

    private fun rupeeText(paise: Long): String =
        if (paise % 100L == 0L) (paise / 100L).toString() else Money.toRupees(paise).toString()

    private companion object {
        /** ₹99,99,99,999 is more than anyone enters by hand and stays clear of Long overflow. */
        const val MAX_DIGITS = 12
    }
}

/**
 * Manual entry, amount first.
 *
 * The amount is the only field the user always knows and the only one they came here to type,
 * so it gets the top half of the screen and its own pad. Everything else is optional and sits
 * below — an entry with just "₹200, expense" is a useful record, and demanding a category
 * before it can be saved is how a tracking app stops being used by the second week.
 */
@Composable
fun AddEditScreen(
    txnId: Long,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val vm: AddEditViewModel = viewModel(
        key = "add-$txnId",
        factory = vmFactory {
            AddEditViewModel(
                txnId = txnId,
                ledger = container.ledger,
                master = container.masterData,
            )
        },
    )
    val state by vm.state.collectAsState()

    LaunchedEffect(state.saved) { if (state.saved) onDone() }

    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    var picking by remember { mutableStateOf(Field.NONE) }

    when (picking) {
        Field.TYPE -> TypePickerDialog(
            current = state.type,
            onPick = {
                vm.setType(it)
                picking = Field.NONE
            },
            onDismiss = { picking = Field.NONE },
        )
        Field.CATEGORY -> CategoryPickerDialog(
            categories = state.categories,
            current = state.categoryId,
            kind = kindFor(state.type),
            onPick = {
                vm.setCategory(it)
                picking = Field.NONE
            },
            onDismiss = { picking = Field.NONE },
        )
        Field.PERSON -> PersonPickerDialog(
            people = state.people,
            current = state.personId,
            onPick = {
                vm.setPerson(it)
                picking = Field.NONE
            },
            onCreateNew = { name ->
                vm.addPerson(name) { id -> vm.setPerson(id) }
                picking = Field.NONE
            },
            onDismiss = { picking = Field.NONE },
        )
        Field.ACCOUNT -> AccountPickerDialog(
            accounts = state.accounts,
            current = state.accountId,
            onPick = {
                vm.setAccount(it)
                picking = Field.NONE
            },
            onDismiss = { picking = Field.NONE },
        )
        Field.NONE -> Unit
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
        ) {
            Text(
                text = if (state.amountText.isEmpty()) "₹0" else "₹${state.amountText}",
                style = AmountStyles.display,
                color = moneyColorFor(state.type),
                textAlign = TextAlign.Center,
            )
            Text(
                text = state.type.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        AmountPad(onKey = vm::press, onBackspace = vm::backspace)

        Spacer(Modifier.height(12.dp))

        FieldRow(
            label = "Kind",
            value = state.type.label,
            onClick = { picking = Field.TYPE },
        )
        FieldRow(
            label = "Category",
            value = state.categories.firstOrNull { it.id == state.categoryId }?.let {
                "${it.emoji}  ${it.name}"
            } ?: "Not set",
            onClick = { picking = Field.CATEGORY },
        )
        FieldRow(
            label = "Person",
            value = state.people.firstOrNull { it.id == state.personId }?.name ?: "Not set",
            onClick = { picking = Field.PERSON },
        )
        FieldRow(
            label = "Account",
            value = state.accounts.firstOrNull { it.id == state.accountId }?.name ?: "Not set",
            onClick = { picking = Field.ACCOUNT },
        )
        FieldRow(
            label = "When",
            value = Days.stamp(state.occurredAt),
            onClick = {
                showDateTimePicker(context, state.occurredAt) { vm.setOccurredAt(it) }
            },
        )

        OutlinedTextField(
            value = state.note,
            onValueChange = vm::setNote,
            label = { Text("Note (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Button(
            onClick = vm::save,
            enabled = state.canSave,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(if (state.isEdit) "Save changes" else "Add entry")
        }

        TextButton(
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) { Text("Cancel") }

        Spacer(Modifier.height(32.dp))
    }
}

/**
 * A ten-key pad instead of the system keyboard.
 *
 * The system numeric keyboard covers half the screen and puts the digits in a layout that moves
 * between phones. Fixed large keys mean an amount can be entered without looking, which is the
 * difference between recording a payment at the counter and meaning to do it later.
 */
@Composable
private fun AmountPad(onKey: (String) -> Unit, onBackspace: () -> Unit) {
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf(".", "0", BACKSPACE),
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .clickable { if (key == BACKSPACE) onBackspace() else onKey(key) },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (key == BACKSPACE) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Backspace,
                                    contentDescription = "Delete last digit",
                                )
                            } else {
                                Text(text = key, style = MaterialTheme.typography.headlineSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldRow(label: String, value: String, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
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
            Text(text = value, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
        }
    }
}

private const val BACKSPACE = "⌫"

private enum class Field { NONE, TYPE, CATEGORY, PERSON, ACCOUNT }
