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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import com.guptafinance.app.data.entity.CapturedMessageEntity
import com.guptafinance.app.data.repo.CaptureRepository
import com.guptafinance.app.domain.model.ParseStatus
import com.guptafinance.app.domain.time.Days
import com.guptafinance.app.ui.LocalAppContainer
import com.guptafinance.app.ui.common.EmptyState
import com.guptafinance.app.ui.common.SourceChip
import com.guptafinance.app.ui.vmFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MessagesUiState(
    val messages: List<CapturedMessageEntity> = emptyList(),
    val unrecognizedOnly: Boolean = false,
    val unrecognizedCount: Int = 0,
    val loading: Boolean = true,
)

@OptIn(ExperimentalCoroutinesApi::class)
class MessagesViewModel(
    private val capture: CaptureRepository,
) : ViewModel() {

    private val unrecognizedOnly = MutableStateFlow(false)

    val state: StateFlow<MessagesUiState> = unrecognizedOnly
        .flatMapLatest { onlyUnknown ->
            combine(
                if (onlyUnknown) {
                    capture.observeUnrecognized(limit = 100)
                } else {
                    capture.observeRecentMessages(limit = 200)
                },
                capture.observeUnrecognizedCount(),
            ) { rows, count ->
                MessagesUiState(
                    messages = rows,
                    unrecognizedOnly = onlyUnknown,
                    unrecognizedCount = count,
                    loading = false,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MessagesUiState())

    fun setUnrecognizedOnly(only: Boolean) { unrecognizedOnly.value = only }

    /**
     * Drops messages the parser decided were not about money at all.
     *
     * Only those: an unrecognised message is kept, because it is the evidence that the parser
     * has a gap, and a later version of the app can have another go at it.
     */
    fun pruneRejected() {
        viewModelScope.launch { capture.pruneRejected(olderThanDays = 14) }
    }

    fun forgetEverything() {
        viewModelScope.launch { capture.forgetAllMessages() }
    }
}

/**
 * Every message the app has looked at, and what it made of each one.
 *
 * This screen exists to make the capture answerable. When a payment does not turn up in the
 * review list, the question "did the app never see the message, or see it and misread it?" has
 * two very different answers, and only one of them is worth reporting as a parser bug.
 */
@Composable
fun MessagesScreen(modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val vm: MessagesViewModel = viewModel(
        factory = vmFactory { MessagesViewModel(container.capture) },
    )
    val state by vm.state.collectAsState()

    var opened by remember { mutableStateOf<CapturedMessageEntity?>(null) }
    var confirmForget by remember { mutableStateOf(false) }

    opened?.let { message ->
        MessageDetailDialog(message = message, onDismiss = { opened = null })
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Delete every stored message?") },
            text = {
                Text(
                    "Your transactions are not touched — only the raw SMS and notification text " +
                        "the app kept alongside them. Deleting it means the app can no longer " +
                        "show you what a captured entry came from, and cannot re-read anything.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.forgetEverything()
                        confirmForget = false
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmForget = false }) { Text("Cancel") }
            },
        )
    }

    Column(modifier.fillMaxSize()) {

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            FilterChip(
                selected = !state.unrecognizedOnly,
                onClick = { vm.setUnrecognizedOnly(false) },
                label = { Text("Everything") },
            )
            FilterChip(
                selected = state.unrecognizedOnly,
                onClick = { vm.setUnrecognizedOnly(true) },
                label = {
                    Text(
                        if (state.unrecognizedCount > 0) {
                            "Not understood (${state.unrecognizedCount})"
                        } else {
                            "Not understood"
                        },
                    )
                },
            )
        }
        HorizontalDivider()

        if (state.messages.isEmpty() && !state.loading) {
            EmptyState(
                emoji = if (state.unrecognizedOnly) "👍" else "📭",
                title = if (state.unrecognizedOnly) {
                    "Nothing was missed"
                } else {
                    "No messages seen yet"
                },
                body = if (state.unrecognizedOnly) {
                    "Every message that looked like a payment was read successfully."
                } else {
                    "Once SMS capture or notification access is on, everything the app reads " +
                        "shows up here — including the messages it decided to ignore."
                },
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.messages, key = { it.id }) { message ->
                    MessageRow(message = message, onClick = { opened = message })
                }
                item(key = "actions") {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = "Message text is stored only on this phone and is never sent " +
                                "anywhere. It is kept so an entry can be traced back to what " +
                                "produced it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = vm::pruneRejected) {
                            Text("Clear ignored messages older than 14 days")
                        }
                        TextButton(onClick = { confirmForget = true }) {
                            Text("Delete all stored messages", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                item(key = "tail") { Spacer(Modifier.height(96.dp)) }
            }
        }
    }
}

@Composable
private fun MessageRow(message: CapturedMessageEntity, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SourceChip(source = message.source)
            Text(
                text = message.packageOrSender,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            Text(
                text = Days.stamp(message.receivedAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = message.body.replace('\n', ' ').trim(),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            modifier = Modifier.padding(top = 2.dp),
        )
        Text(
            text = verdictOf(message),
            style = MaterialTheme.typography.labelSmall,
            color = colorFor(message.parseStatus),
            modifier = Modifier.padding(top = 2.dp),
        )
    }
    HorizontalDivider()
}

@Composable
private fun MessageDetailDialog(message: CapturedMessageEntity, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(message.packageOrSender) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            ) {
                Text(text = message.body, style = MaterialTheme.typography.bodyMedium)
                HorizontalDivider()
                DetailLine("Arrived", Days.stamp(message.receivedAt))
                DetailLine("Read as", verdictOf(message))
                message.matchedTemplate?.let { DetailLine("Matched", it) }
                message.parsedTxnId?.let { DetailLine("Entry", "#$it") }
                Text(
                    text = explain(message.parseStatus),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(text = value, style = MaterialTheme.typography.bodySmall)
    }
}

private fun verdictOf(message: CapturedMessageEntity): String = when (message.parseStatus) {
    ParseStatus.PARSED -> "read as a transaction"
    ParseStatus.NOT_A_TRANSACTION -> "ignored — not about money"
    ParseStatus.UNRECOGNIZED -> "looked like money, could not be read"
    ParseStatus.DUPLICATE -> "already captured from another source"
}

private fun explain(status: ParseStatus): String = when (status) {
    ParseStatus.PARSED ->
        "This produced an entry. Whether the category and person on it are right is a separate " +
            "question — that is what the review screen is for."
    ParseStatus.NOT_A_TRANSACTION ->
        "An OTP, a promotion, a balance summary or a reminder. Nothing was recorded."
    ParseStatus.UNRECOGNIZED ->
        "An amount was found but the rest of the message did not fit any known wording, so " +
            "nothing was recorded rather than guessing. Re-parse everything from settings after " +
            "an app update to give it another try."
    ParseStatus.DUPLICATE ->
        "The same payment arrived twice — usually once by SMS and once by app notification. " +
            "Only the first one became an entry."
}

@Composable
private fun colorFor(status: ParseStatus) = when (status) {
    ParseStatus.PARSED -> MaterialTheme.colorScheme.primary
    ParseStatus.UNRECOGNIZED -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
