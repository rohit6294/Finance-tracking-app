package com.guptafinance.app.ui.messages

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.entity.RuleEntity
import com.guptafinance.app.data.repo.CaptureRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.model.RuleMatchType
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.CategoryPickerDialog
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.common.PersonPickerDialog
import com.guptafinance.app.ui.common.SectionHeader
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A rule with its suggestions resolved to names, since ids mean nothing on screen. */
data class RuleRowUi(
    val rule: RuleEntity,
    val categoryName: String?,
    val personName: String?,
) {
    val isRetired: Boolean get() = !rule.isTrustworthy()
}

data class RulesUiState(
    val mine: List<RuleRowUi> = emptyList(),
    val learned: List<RuleRowUi> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val people: List<PersonEntity> = emptyList(),
    val loading: Boolean = true,
)

class RulesViewModel(
    private val capture: CaptureRepository,
    master: MasterDataRepository,
) : ViewModel() {

    val state: StateFlow<RulesUiState> = combine(
        capture.observeRules(),
        master.observeCategoriesById(),
        master.observeAllPeople(),
        master.observeCategories(),
    ) { rules, categoriesById, people, activeCategories ->
        val names = people.associate { it.id to it.name }
        val rows = rules.map { rule ->
            RuleRowUi(
                rule = rule,
                categoryName = rule.suggestedCategoryId?.let { categoriesById[it]?.name },
                personName = rule.suggestedPersonId?.let { names[it] },
            )
        }
        RulesUiState(
            mine = rows.filter { it.rule.isUserCreated }
                .sortedByDescending { it.rule.hitCount },
            learned = rows.filter { !it.rule.isUserCreated }
                .sortedByDescending { it.rule.hitCount },
            categories = activeCategories,
            people = people.filter { !it.isArchived },
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RulesUiState())

    fun save(
        matchType: RuleMatchType,
        pattern: String,
        categoryId: Long?,
        personId: Long?,
        type: TxnType?,
    ) {
        if (pattern.isBlank()) return
        viewModelScope.launch {
            capture.saveUserRule(matchType, pattern, categoryId, personId, type)
        }
    }

    /**
     * Rewrites an existing rule and clears its record.
     *
     * The counts described how the *previous* suggestion performed. Keeping a miss count against
     * a suggestion that has been changed would retire a rule that has never once been wrong.
     */
    fun update(
        rule: RuleEntity,
        matchType: RuleMatchType,
        pattern: String,
        categoryId: Long?,
        personId: Long?,
        type: TxnType?,
    ) {
        if (pattern.isBlank()) return
        viewModelScope.launch {
            capture.updateRule(
                rule.copy(
                    matchType = matchType,
                    pattern = pattern.trim().lowercase(),
                    suggestedCategoryId = categoryId,
                    suggestedPersonId = personId,
                    suggestedType = type,
                    hitCount = 0,
                    missCount = 0,
                    isUserCreated = true,
                ),
            )
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch { capture.deleteRule(id) }
    }

    fun forgetEverything() {
        viewModelScope.launch { capture.forgetAllRules() }
    }
}

/**
 * What the app has worked out about your payments, in plain sight.
 *
 * This is the whole of the app's "intelligence" — a list of patterns and what each one usually
 * means. It is deliberately a list you can read, edit and delete, rather than a model that
 * decides things for reasons nobody can inspect.
 */
@Composable
fun RulesScreen(modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val vm: RulesViewModel = viewModel(
        factory = vmFactory { RulesViewModel(container.capture, container.masterData) },
    )
    val state by vm.state.collectAsState()

    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RuleRowUi?>(null) }
    var confirmForget by remember { mutableStateOf(false) }

    if (creating) {
        RuleEditorDialog(
            existing = null,
            categories = state.categories,
            people = state.people,
            onSave = { matchType, pattern, categoryId, personId, type ->
                vm.save(matchType, pattern, categoryId, personId, type)
                creating = false
            },
            onDelete = null,
            onDismiss = { creating = false },
        )
    }

    editing?.let { row ->
        RuleEditorDialog(
            existing = row.rule,
            categories = state.categories,
            people = state.people,
            onSave = { matchType, pattern, categoryId, personId, type ->
                vm.update(row.rule, matchType, pattern, categoryId, personId, type)
                editing = null
            },
            onDelete = {
                vm.delete(row.rule.id)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Forget everything the app has learned?") },
            text = {
                Text(
                    "Your entries stay exactly as they are. Only the shortcuts go, so new " +
                        "payments arrive with no suggested category or person until the app " +
                        "picks the habits up again.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.forgetEverything()
                        confirmForget = false
                    },
                ) { Text("Forget", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmForget = false }) { Text("Cancel") }
            },
        )
    }

    LazyColumn(modifier.fillMaxSize()) {

        item(key = "top") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(
                    text = "When a payment matches one of these, the app fills in the same " +
                        "answer you gave last time. You can always change it in review.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                AssistChip(onClick = { creating = true }, label = { Text("Add a rule") })
            }
            HorizontalDivider()
        }

        if (state.mine.isEmpty() && state.learned.isEmpty() && !state.loading) {
            item(key = "empty") {
                EmptyState(
                    emoji = "🧠",
                    title = "Nothing learned yet",
                    body = "Confirm a few captured payments and the app starts remembering: " +
                        "the shop that is always groceries, the UPI id that is always your " +
                        "landlord.",
                )
            }
        }

        if (state.mine.isNotEmpty()) {
            item(key = "mine-header") { SectionHeader("Rules you wrote") }
            items(state.mine, key = { "mine-${it.rule.id}" }) { row ->
                RuleRow(row = row, onClick = { editing = row }, onDelete = { vm.delete(row.rule.id) })
            }
        }

        if (state.learned.isNotEmpty()) {
            item(key = "learned-header") { SectionHeader("Picked up from your corrections") }
            items(state.learned, key = { "auto-${it.rule.id}" }) { row ->
                RuleRow(row = row, onClick = { editing = row }, onDelete = { vm.delete(row.rule.id) })
            }
        }

        item(key = "note") {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = "A learned rule that keeps getting overridden stops applying by " +
                        "itself. A rule you wrote never does, because you can see it here and " +
                        "delete it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { confirmForget = true }) {
                    Text("Forget all rules", color = MaterialTheme.colorScheme.error)
                }
            }
        }

        item(key = "tail") { Spacer(Modifier.height(96.dp)) }
    }
}

@Composable
private fun RuleRow(row: RuleRowUi, onClick: () -> Unit, onDelete: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "${labelFor(row.rule.matchType)} “${row.rule.pattern}”",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                )
                Text(
                    text = suggestionOf(row),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = record(row),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (row.isRetired) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            TextButton(onClick = onDelete) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    HorizontalDivider()
}

private fun labelFor(matchType: RuleMatchType): String = when (matchType) {
    RuleMatchType.CONTAINS -> "Message contains"
    RuleMatchType.VPA -> "UPI id"
    RuleMatchType.SENDER -> "Sender"
}

private fun hintFor(matchType: RuleMatchType): String = when (matchType) {
    RuleMatchType.CONTAINS ->
        "Matches when the message text contains this anywhere — a shop name like SWIGGY or " +
            "BIGBASKET works well."
    RuleMatchType.VPA ->
        "Matches a UPI id exactly, like karan@okhdfcbank. The most reliable kind, because a " +
            "UPI id belongs to one person."
    RuleMatchType.SENDER ->
        "Matches the SMS sender code or the app the notification came from, like HDFCBK. Broad, " +
            "so use it for something that is always the same, such as your salary credit."
}

private fun suggestionOf(row: RuleRowUi): String {
    val parts = listOfNotNull(
        row.rule.suggestedType?.label,
        row.categoryName,
        row.personName,
    )
    return if (parts.isEmpty()) "no suggestion set" else "suggests ${parts.joinToString(" · ")}"
}

private fun record(row: RuleRowUi): String {
    val base = "${row.rule.hitCount} accepted · ${row.rule.missCount} overridden"
    return if (row.isRetired) "$base — stopped applying" else base
}

@Composable
private fun RuleEditorDialog(
    existing: RuleEntity?,
    categories: List<CategoryEntity>,
    people: List<PersonEntity>,
    onSave: (RuleMatchType, String, Long?, Long?, TxnType?) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var matchType by remember { mutableStateOf(existing?.matchType ?: RuleMatchType.CONTAINS) }
    var pattern by remember { mutableStateOf(existing?.pattern.orEmpty()) }
    var categoryId by remember { mutableStateOf(existing?.suggestedCategoryId) }
    var personId by remember { mutableStateOf(existing?.suggestedPersonId) }
    var type by remember { mutableStateOf(existing?.suggestedType) }
    var pickingCategory by remember { mutableStateOf(false) }
    var pickingPerson by remember { mutableStateOf(false) }

    if (pickingCategory) {
        CategoryPickerDialog(
            categories = categories,
            current = categoryId,
            onPick = {
                categoryId = it
                pickingCategory = false
            },
            onDismiss = { pickingCategory = false },
        )
    }

    if (pickingPerson) {
        PersonPickerDialog(
            people = people,
            current = personId,
            onPick = {
                personId = it
                pickingPerson = false
            },
            onDismiss = { pickingPerson = false },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "New rule" else "Edit rule") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RuleMatchType.entries.forEach { candidate ->
                        FilterChip(
                            selected = matchType == candidate,
                            onClick = { matchType = candidate },
                            label = { Text(shortLabelFor(candidate)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { pattern = it },
                    label = { Text("Text to match") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = hintFor(matchType),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider()
                Text("Then suggest", style = MaterialTheme.typography.labelLarge)

                PickRow(
                    label = "Category",
                    value = categories.firstOrNull { it.id == categoryId }
                        ?.let { "${it.emoji}  ${it.name}" },
                    onClick = { pickingCategory = true },
                )
                PickRow(
                    label = "Person",
                    value = people.firstOrNull { it.id == personId }?.name,
                    onClick = { pickingPerson = true },
                )

                Text("Kind of entry", style = MaterialTheme.typography.labelLarge)
                LazyColumn(Modifier.heightIn(max = 180.dp)) {
                    item(key = "none") {
                        TypeChoiceRow(
                            label = "Leave it to the parser",
                            selected = type == null,
                            onClick = { type = null },
                        )
                    }
                    items(TxnType.entries, key = { it.name }) { candidate ->
                        TypeChoiceRow(
                            label = candidate.label,
                            selected = type == candidate,
                            onClick = { type = candidate },
                        )
                    }
                }

                onDelete?.let { delete ->
                    TextButton(onClick = delete) {
                        Text("Delete this rule", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(matchType, pattern, categoryId, personId, type) },
                enabled = pattern.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun shortLabelFor(matchType: RuleMatchType): String = when (matchType) {
    RuleMatchType.CONTAINS -> "Text"
    RuleMatchType.VPA -> "UPI id"
    RuleMatchType.SENDER -> "Sender"
}

@Composable
private fun TypeChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = if (selected) "●  " else "○  ",
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A tappable "label … value" line that opens whichever picker the caller wires up. */
@Composable
private fun PickRow(label: String, value: String?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value ?: "Not set",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
