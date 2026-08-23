package com.guptafinance.app.ui.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.data.repo.SettingsRepository
import com.guptafinance.app.domain.capture.DuplicateFinder
import com.guptafinance.app.domain.model.CategoryKind
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.TxnType
import com.guptafinance.app.domain.review.ReviewCoordinator
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.AccountPickerDialog
import com.guptafinance.app.ui.common.CategoryBadge
import com.guptafinance.app.ui.common.CategoryPickerDialog
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.common.MoneyText
import com.guptafinance.app.ui.common.PersonPickerDialog
import com.guptafinance.app.ui.common.SourceChip
import com.guptafinance.app.ui.common.TxnRowUi
import com.guptafinance.app.ui.common.TypePickerDialog
import com.guptafinance.app.ui.common.toRowUi
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * One captured payment awaiting a decision.
 *
 * [edited] is what will be written if the user confirms — the captured row with whatever the
 * user has changed on this screen applied on top. It is deliberately separate from what is in
 * the database: nothing is saved until confirm, so backing out of the screen changes nothing.
 */
data class ReviewCard(
    val edited: TxnEntity,
    val row: TxnRowUi,
    val duplicate: DuplicateFinder.Match?,
    val duplicateWording: String?,
    val autoMergeable: Boolean,
    /** Non-null when this row cannot be confirmed yet, e.g. "Choose who this was with". */
    val blockingIssue: String?,
    val hasUserEdits: Boolean,
)

data class ReviewUiState(
    val cards: List<ReviewCard> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val people: List<PersonEntity> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val loading: Boolean = true,
)

class ReviewViewModel(
    private val ledger: LedgerRepository,
    private val master: MasterDataRepository,
    private val review: ReviewCoordinator,
    private val settings: SettingsRepository,
) : ViewModel() {

    /**
     * Unsaved edits, keyed by transaction id.
     *
     * Held here rather than in composable state so that scrolling a long inbox — which recycles
     * the row composables — cannot lose a category the user has already picked.
     */
    private val edits = MutableStateFlow<Map<Long, TxnEntity>>(emptyMap())

    private val pendingWithDuplicates = ledger.observePending().map { pending ->
        // A suspend call per pending row. That is one indexed query each, and the inbox is a
        // day's captures — tens of rows, not thousands.
        pending.map { txn -> txn to review.duplicateOf(txn) }
    }

    val state: StateFlow<ReviewUiState> = combine(
        pendingWithDuplicates,
        edits,
        master.observeCategories(),
        master.observeAllPeople(),
        master.observeAccountsById(),
    ) { pending, overlay, categories, people, accountsById ->
        val categoriesById = categories.associateBy { it.id }
        val peopleById = people.associateBy { it.id }
        ReviewUiState(
            cards = pending.map { (captured, match) ->
                val edited = overlay[captured.id] ?: captured
                ReviewCard(
                    edited = edited,
                    row = edited.toRowUi(categoriesById, peopleById, accountsById),
                    duplicate = match,
                    duplicateWording = match?.let { wordingFor(it) },
                    autoMergeable = match?.strength?.isAutoMergeable == true,
                    blockingIssue = review.blockingIssue(edited),
                    hasUserEdits = overlay.containsKey(captured.id),
                )
            },
            categories = categories,
            people = people,
            accounts = accountsById.values.sortedBy { it.sortOrder },
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReviewUiState())

    init {
        // Stamped on open, not on finishing: the evening reminder exists to make sure the inbox
        // is looked at, and it has been.
        viewModelScope.launch { settings.markReviewed() }
    }

    private fun edit(txnId: Long, change: (TxnEntity) -> TxnEntity) {
        val current = state.value.cards.firstOrNull { it.edited.id == txnId }?.edited ?: return
        edits.value = edits.value + (txnId to change(current))
    }

    fun setType(txnId: Long, type: TxnType) = edit(txnId) { it.copy(type = type) }

    fun setCategory(txnId: Long, categoryId: Long?) = edit(txnId) { it.copy(categoryId = categoryId) }

    fun setPerson(txnId: Long, personId: Long?) = edit(txnId) { it.copy(personId = personId) }

    fun setAccount(txnId: Long, accountId: Long?) = edit(txnId) { it.copy(accountId = accountId) }

    fun setNote(txnId: Long, note: String?) =
        edit(txnId) { it.copy(note = note?.takeIf { text -> text.isNotBlank() }) }

    fun confirm(card: ReviewCard) {
        viewModelScope.launch {
            // learn = true only when the user actually corrected something. Confirming an
            // untouched suggestion teaches nothing, and writing a rule for it would inflate
            // the confidence of a guess that was never tested.
            review.confirm(card.edited, learn = card.hasUserEdits)
            edits.value = edits.value - card.edited.id
        }
    }

    fun confirmAll() {
        val batch = state.value.cards.filter { it.blockingIssue == null }.map { it.edited }
        if (batch.isEmpty()) return
        viewModelScope.launch {
            review.confirmAll(batch)
            edits.value = emptyMap()
        }
    }

    fun ignore(txnId: Long) {
        viewModelScope.launch {
            review.ignore(txnId)
            edits.value = edits.value - txnId
        }
    }

    fun discard(txnId: Long) {
        viewModelScope.launch {
            review.discard(txnId)
            edits.value = edits.value - txnId
        }
    }

    fun mergeDuplicate(card: ReviewCard) {
        val match = card.duplicate ?: return
        viewModelScope.launch {
            review.merge(duplicateId = match.duplicate.id, primaryId = match.primary.id)
            edits.value = edits.value - card.edited.id
        }
    }

    fun keepBoth(card: ReviewCard) {
        val match = card.duplicate ?: return
        viewModelScope.launch { review.keepBoth(match.primary.id, match.duplicate.id) }
    }

    private fun wordingFor(match: DuplicateFinder.Match): String = when (match.strength) {
        DuplicateFinder.Strength.EXACT_REFERENCE ->
            "Same bank reference number as an entry already recorded."
        DuplicateFinder.Strength.CROSS_CHANNEL_ECHO ->
            "The same payment already arrived from another source."
        DuplicateFinder.Strength.SAME_AMOUNT_AND_TIME ->
            "Same amount, within minutes of an entry already recorded."
        DuplicateFinder.Strength.NEARBY_WITH_MATCHING_PARTY ->
            "Same amount and the same person as a nearby entry."
    }
}

/**
 * The daily "did I get this right?" screen.
 *
 * The capture pipeline can prove that ₹500 left the account and that the counterparty string
 * was "KARAN". It cannot know whether that was a loan, Karan's share of a cab, or Karan being
 * paid back — so the type control sits on the face of every card, not behind an edit screen.
 * That single choice is the difference between this app's dues figures being real and being
 * decoration.
 */
@Composable
fun ReviewScreen(
    onOpenTxn: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val vm: ReviewViewModel = viewModel(
        factory = vmFactory {
            ReviewViewModel(
                ledger = container.ledger,
                master = container.masterData,
                review = container.review,
                settings = container.settings,
            )
        },
    )
    val state by vm.state.collectAsState()

    var confirmAllAsked by remember { mutableStateOf(false) }

    if (confirmAllAsked) {
        val ready = state.cards.count { it.blockingIssue == null }
        AlertDialog(
            onDismissRequest = { confirmAllAsked = false },
            title = { Text("Accept $ready as captured?") },
            text = {
                Text(
                    "The app's guesses will be saved as they are. Anything still missing a " +
                        "person stays in this list.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.confirmAll()
                        confirmAllAsked = false
                    },
                ) { Text("Accept all") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAllAsked = false }) { Text("Cancel") }
            },
        )
    }

    if (!state.loading && state.cards.isEmpty()) {
        EmptyState(
            emoji = "✅",
            title = "Nothing to review",
            body = "Everything the app picked up has been dealt with. New payments will show up " +
                "here as your bank and UPI apps report them.",
            modifier = modifier,
        )
        return
    }

    LazyColumn(modifier = modifier.fillMaxWidth()) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "${state.cards.size} to check",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Set what each one really was. Money going to a friend is not " +
                            "always a loan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { confirmAllAsked = true }) { Text("Accept all") }
            }
        }

        items(state.cards, key = { it.edited.id }) { card ->
            ReviewCardView(
                card = card,
                state = state,
                onSetType = { vm.setType(card.edited.id, it) },
                onSetCategory = { vm.setCategory(card.edited.id, it) },
                onSetPerson = { vm.setPerson(card.edited.id, it) },
                onSetAccount = { vm.setAccount(card.edited.id, it) },
                onConfirm = { vm.confirm(card) },
                onIgnore = { vm.ignore(card.edited.id) },
                onDiscard = { vm.discard(card.edited.id) },
                onMerge = { vm.mergeDuplicate(card) },
                onKeepBoth = { vm.keepBoth(card) },
                onOpenTxn = { onOpenTxn(card.edited.id) },
            )
        }

        item { Spacer(Modifier.height(96.dp)) }
    }
}

@Composable
private fun ReviewCardView(
    card: ReviewCard,
    state: ReviewUiState,
    onSetType: (TxnType) -> Unit,
    onSetCategory: (Long?) -> Unit,
    onSetPerson: (Long?) -> Unit,
    onSetAccount: (Long?) -> Unit,
    onConfirm: () -> Unit,
    onIgnore: () -> Unit,
    onDiscard: () -> Unit,
    onMerge: () -> Unit,
    onKeepBoth: () -> Unit,
    onOpenTxn: () -> Unit,
) {
    var picking by remember { mutableStateOf(Picking.NONE) }
    var showRaw by remember { mutableStateOf(false) }
    val txn = card.edited

    when (picking) {
        Picking.TYPE -> TypePickerDialog(
            current = txn.type,
            onPick = {
                onSetType(it)
                picking = Picking.NONE
            },
            onDismiss = { picking = Picking.NONE },
        )
        Picking.CATEGORY -> CategoryPickerDialog(
            categories = state.categories,
            current = txn.categoryId,
            kind = kindFor(txn.type),
            onPick = {
                onSetCategory(it)
                picking = Picking.NONE
            },
            onDismiss = { picking = Picking.NONE },
        )
        Picking.PERSON -> PersonPickerDialog(
            people = state.people,
            current = txn.personId,
            onPick = {
                onSetPerson(it)
                picking = Picking.NONE
            },
            onDismiss = { picking = Picking.NONE },
        )
        Picking.ACCOUNT -> AccountPickerDialog(
            accounts = state.accounts,
            current = txn.accountId,
            onPick = {
                onSetAccount(it)
                picking = Picking.NONE
            },
            onDismiss = { picking = Picking.NONE },
        )
        Picking.NONE -> Unit
    }

    if (showRaw && txn.rawText != null) {
        AlertDialog(
            onDismissRequest = { showRaw = false },
            title = { Text("What the app read") },
            text = { Text(txn.rawText, style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { showRaw = false }) { Text("Close") } },
        )
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp)) {

            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryBadge(emoji = card.row.emoji, colorArgb = card.row.colorArgb, size = 44)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = card.row.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = Days.stamp(txn.occurredAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                MoneyText(
                    paise = txn.amountPaise,
                    type = txn.type,
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                SourceChip(txn.sourceKind)
                if (txn.rawText != null) {
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = { showRaw = true }) { Text("See message") }
                }
            }

            if (card.duplicateWording != null) {
                Spacer(Modifier.height(8.dp))
                DuplicateNotice(
                    wording = card.duplicateWording,
                    otherAmountPaise = card.duplicate?.primary?.amountPaise ?: 0L,
                    onMerge = onMerge,
                    onKeepBoth = onKeepBoth,
                )
            }

            Spacer(Modifier.height(10.dp))

            // Type first, and always visible: it is the one field the app cannot infer and the
            // one that decides whether this row lands in Dues or in Spending.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { picking = Picking.TYPE },
                    label = { Text(txn.type.label) },
                )
                AssistChip(
                    onClick = { picking = Picking.CATEGORY },
                    label = {
                        Text(
                            state.categories.firstOrNull { it.id == txn.categoryId }?.name
                                ?: "Category",
                        )
                    },
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { picking = Picking.PERSON },
                    label = {
                        Text(
                            state.people.firstOrNull { it.id == txn.personId }?.name ?: "Person",
                        )
                    },
                )
                AssistChip(
                    onClick = { picking = Picking.ACCOUNT },
                    label = {
                        Text(
                            state.accounts.firstOrNull { it.id == txn.accountId }?.name
                                ?: "Account",
                        )
                    },
                )
            }

            if (card.blockingIssue != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = card.blockingIssue,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onConfirm, enabled = card.blockingIssue == null) {
                    Text(if (card.hasUserEdits) "Save" else "Looks right")
                }
                TextButton(onClick = onIgnore) { Text("Not mine") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDiscard) { Text("Delete") }
            }

            if (card.hasUserEdits) {
                Text(
                    text = "The app will remember this for next time.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DuplicateNotice(
    wording: String,
    otherAmountPaise: Long,
    onMerge: () -> Unit,
    onKeepBoth: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = "Possible duplicate",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Text(
                text = "$wording (${Money.format(otherAmountPaise)})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onMerge) { Text("Merge") }
                TextButton(onClick = onKeepBoth) { Text("Two different payments") }
            }
        }
    }
}

private enum class Picking { NONE, TYPE, CATEGORY, PERSON, ACCOUNT }

/**
 * Which category list to offer for a given movement.
 *
 * Returning null means "all of them" — a transfer or a repayment has no natural category kind,
 * and filtering to one would hide the list the user wanted.
 */
internal fun kindFor(type: TxnType): CategoryKind? = when (type) {
    TxnType.EXPENSE -> CategoryKind.EXPENSE
    TxnType.INCOME -> CategoryKind.INCOME
    TxnType.INVESTMENT, TxnType.DIVESTMENT -> CategoryKind.INVESTMENT
    else -> null
}
