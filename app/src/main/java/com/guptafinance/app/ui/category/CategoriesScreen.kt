package com.guptafinance.app.ui.category

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.model.CategoryKind
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.CategoryBadge
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The colours a category can be given.
 *
 * The same nineteen the seed data used, so a category the user creates cannot look out of place
 * next to the built-in ones, and so the donut chart keeps a consistent set of hues.
 */
private val CategoryColors: List<Long> = listOf(
    0xFFE53935L, 0xFFD81B60L, 0xFF8E24AAL, 0xFF5E35B1L, 0xFF3949ABL,
    0xFF1E88E5L, 0xFF039BE5L, 0xFF00ACC1L, 0xFF00897BL, 0xFF43A047L,
    0xFF7CB342L, 0xFFC0CA33L, 0xFFFDD835L, 0xFFFFB300L, 0xFFFB8C00L,
    0xFFF4511EL, 0xFF6D4C41L, 0xFF757575L, 0xFF546E7AL,
)

/** Quick picks, so creating a category does not mean hunting through the emoji keyboard. */
private val EmojiSuggestions: List<String> = listOf(
    "🍽️", "🛒", "🚕", "🏠", "💡", "📱", "👕", "🎬", "💊", "📚",
    "✈️", "🎁", "🐶", "🔧", "💇", "⛽", "🏦", "📈", "🪙", "🏗️",
    "💰", "🧾", "☕", "🍿", "🎮", "🚿", "🧴", "👶", "🎓", "📦",
)

data class CategoriesUiState(
    val kind: CategoryKind = CategoryKind.EXPENSE,
    val shown: List<CategoryEntity> = emptyList(),
    val showArchived: Boolean = false,
    /** Every category of the shown kind, archived or not — what a delete can reassign to. */
    val replacementChoices: List<CategoryEntity> = emptyList(),
    val loading: Boolean = true,
)

class CategoriesViewModel(
    private val master: MasterDataRepository,
) : ViewModel() {

    private val kind = MutableStateFlow(CategoryKind.EXPENSE)
    private val showArchived = MutableStateFlow(false)

    val state: StateFlow<CategoriesUiState> = combine(
        // observeCategoriesById is the only observer that includes archived rows, which is
        // exactly what a management screen needs: you cannot un-archive something you
        // cannot see.
        master.observeCategoriesById(),
        kind,
        showArchived,
    ) { byId, which, archived ->
        val ofKind = byId.values.filter { it.kind == which }.sortedBy { it.sortOrder }
        CategoriesUiState(
            kind = which,
            shown = ofKind.filter { archived || !it.isArchived },
            showArchived = archived,
            replacementChoices = ofKind,
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CategoriesUiState())

    fun setKind(which: CategoryKind) { kind.value = which }

    fun setShowArchived(show: Boolean) { showArchived.value = show }

    fun add(name: String, emoji: String, colorArgb: Long, kind: CategoryKind) {
        if (name.isBlank()) return
        viewModelScope.launch { master.addCategory(name, emoji, colorArgb, kind) }
    }

    fun update(category: CategoryEntity) {
        if (category.name.isBlank()) return
        viewModelScope.launch { master.updateCategory(category) }
    }

    fun setArchived(id: Long, archived: Boolean) {
        viewModelScope.launch { master.archiveCategory(id, archived) }
    }

    /**
     * Deletes a category, moving anything filed under it to [replacementId] first.
     *
     * A null replacement leaves those entries uncategorised rather than deleting them — the
     * money still left the account, and dropping the rows to tidy up a list would quietly
     * change every month total the user has already looked at.
     */
    fun delete(id: Long, replacementId: Long?) {
        viewModelScope.launch { master.deleteCategory(id, replacementId) }
    }
}

/**
 * The categories the user spends, earns and invests under.
 *
 * Split by kind rather than shown as one long list, because "Groceries" and "Mutual funds" are
 * never alternatives to each other — every place the app asks for a category already knows which
 * of the three kinds it wants.
 */
@Composable
fun CategoriesScreen(modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val vm: CategoriesViewModel = viewModel(
        factory = vmFactory { CategoriesViewModel(container.masterData) },
    )
    val state by vm.state.collectAsState()

    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CategoryEntity?>(null) }
    var deleting by remember { mutableStateOf<CategoryEntity?>(null) }

    if (creating) {
        CategoryEditorDialog(
            existing = null,
            kind = state.kind,
            onSave = { name, emoji, color ->
                vm.add(name, emoji, color, state.kind)
                creating = false
            },
            onDismiss = { creating = false },
        )
    }

    editing?.let { category ->
        CategoryEditorDialog(
            existing = category,
            kind = category.kind,
            onSave = { name, emoji, color ->
                vm.update(category.copy(name = name.trim(), emoji = emoji, colorArgb = color))
                editing = null
            },
            onDismiss = { editing = null },
        )
    }

    deleting?.let { category ->
        DeleteCategoryDialog(
            category = category,
            choices = state.replacementChoices.filter { it.id != category.id },
            onDelete = { replacementId ->
                vm.delete(category.id, replacementId)
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }

    Column(modifier.fillMaxSize()) {

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            CategoryKind.entries.forEach { which ->
                FilterChip(
                    selected = state.kind == which,
                    onClick = { vm.setKind(which) },
                    label = { Text(labelFor(which)) },
                )
            }
        }

        AssistChip(
            onClick = { creating = true },
            label = { Text("New ${labelFor(state.kind).lowercase()} category") },
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Text(
                text = "Show archived",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = state.showArchived, onCheckedChange = vm::setShowArchived)
        }

        HorizontalDivider()

        if (state.shown.isEmpty() && !state.loading) {
            EmptyState(
                emoji = "🗂️",
                title = "No categories here",
                body = "Add one and it shows up everywhere the app asks where money went.",
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                item(key = "hint") {
                    Text(
                        text = "Tap a category to rename it or change its colour.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(state.shown, key = { it.id }) { category ->
                    CategoryRow(
                        category = category,
                        onClick = { editing = category },
                        onArchive = { vm.setArchived(category.id, !category.isArchived) },
                        onDelete = { deleting = category },
                    )
                }
                item(key = "tail") { Spacer(Modifier.height(96.dp)) }
            }
        }
    }
}

private fun labelFor(kind: CategoryKind): String = when (kind) {
    CategoryKind.EXPENSE -> "Spending"
    CategoryKind.INCOME -> "Income"
    CategoryKind.INVESTMENT -> "Investing"
}

@Composable
private fun CategoryRow(
    category: CategoryEntity,
    onClick: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
    ) {
        CategoryBadge(emoji = category.emoji, colorArgb = category.colorArgb)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(text = category.name, style = MaterialTheme.typography.bodyLarge)
            if (category.isArchived) {
                Text(
                    text = "archived",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextButton(onClick = onArchive) {
            Text(if (category.isArchived) "Restore" else "Archive")
        }
        TextButton(onClick = onDelete) {
            Text("Delete", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun CategoryEditorDialog(
    existing: CategoryEntity?,
    kind: CategoryKind,
    onSave: (String, String, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var emoji by remember { mutableStateOf(existing?.emoji ?: "📦") }
    var color by remember { mutableStateOf(existing?.colorArgb ?: CategoryColors.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "New category" else "Edit category") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CategoryBadge(emoji = emoji, colorArgb = color, size = 48)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).padding(start = 12.dp),
                    )
                }

                if (existing == null) {
                    Text(
                        text = "Filed under ${labelFor(kind).lowercase()}. A category's kind is " +
                            "fixed once it exists, because moving one would move every entry in " +
                            "it to a different chart.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Text("Icon", style = MaterialTheme.typography.labelLarge)
                EmojiSuggestions.chunked(10).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { candidate ->
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clickable { emoji = candidate },
                            ) {
                                Text(candidate, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = emoji,
                    onValueChange = { emoji = it.take(4) },
                    label = { Text("Or type any emoji") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Colour", style = MaterialTheme.typography.labelLarge)
                CategoryColors.chunked(7).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { candidate ->
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(32.dp)
                                    .background(Color(candidate.toInt()), CircleShape)
                                    .clickable { color = candidate },
                            ) {
                                if (candidate == color) {
                                    Text("✓", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, emoji.ifBlank { "📦" }, color) },
                enabled = name.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DeleteCategoryDialog(
    category: CategoryEntity,
    choices: List<CategoryEntity>,
    onDelete: (Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    var replacementId by remember { mutableStateOf<Long?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete ${category.name}?") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.heightIn(max = 400.dp),
            ) {
                Text(
                    text = "Entries filed here are kept. Choose where they should go instead:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                LazyColumn(Modifier.heightIn(max = 260.dp)) {
                    item(key = "none") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { replacementId = null }
                                .padding(vertical = 10.dp),
                        ) {
                            Text(
                                text = if (replacementId == null) "●  " else "○  ",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text("Leave them uncategorised")
                        }
                    }
                    items(choices, key = { it.id }) { choice ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { replacementId = choice.id }
                                .padding(vertical = 10.dp),
                        ) {
                            Text(
                                text = if (replacementId == choice.id) "●  " else "○  ",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text("${choice.emoji}  ${choice.name}")
                        }
                    }
                }
                Text(
                    text = "Any monthly limit set on this category is removed too.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onDelete(replacementId) }) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
