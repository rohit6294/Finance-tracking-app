package com.guptafinance.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.guptafinance.app.data.entity.AccountEntity
import com.guptafinance.app.data.entity.CategoryEntity
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.repo.CaptureRepository
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.data.repo.PlanningRepository
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.domain.model.MonthEnvelope
import com.guptafinance.app.domain.time.MonthKey
import com.guptafinance.app.ui.common.TxnRowUi
import com.guptafinance.app.ui.common.toRowUi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Everything the home screen shows, in one snapshot.
 *
 * A single state object rather than a dozen flows collected in the composable: the screen's
 * numbers have to agree with each other. If "left this month" and "spent" arrived as separate
 * emissions, confirming one transaction would repaint them a frame apart and the arithmetic on
 * screen would briefly be wrong — which, for the one number this app exists to show, is worse
 * than being a frame late.
 */
data class HomeUiState(
    val month: MonthKey,
    val isCurrentMonth: Boolean,
    val envelope: MonthEnvelope,
    /** Null when the month is already overspent — see [MonthEnvelope.dailyAllowancePaise]. */
    val dailyAllowancePaise: Long?,
    val daysLeft: Int,
    val rows: List<TxnRowUi>,
    val pendingCount: Int,
    val unrecognizedCount: Int,
    val receivablePaise: Long,
    val payablePaise: Long,
    val loading: Boolean,
) {
    companion object {
        fun initial(month: MonthKey = MonthKey.current()) = HomeUiState(
            month = month,
            isCurrentMonth = true,
            envelope = MonthEnvelope.empty(),
            dailyAllowancePaise = null,
            daysLeft = 0,
            rows = emptyList(),
            pendingCount = 0,
            unrecognizedCount = 0,
            receivablePaise = 0,
            payablePaise = 0,
            loading = true,
        )
    }
}

/** The id lookups a row needs, resolved once per emission rather than once per row. */
private data class Refs(
    val categories: Map<Long, CategoryEntity>,
    val people: Map<Long, PersonEntity>,
    val accounts: Map<Long, AccountEntity>,
)

/** The three badge numbers, kept together so `combine` stays inside its typed arity. */
private data class Counts(
    val pending: Int,
    val unrecognized: Int,
    val receivablePaise: Long,
    val payablePaise: Long,
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val ledger: LedgerRepository,
    private val master: MasterDataRepository,
    private val planning: PlanningRepository,
    private val capture: CaptureRepository,
) : ViewModel() {

    private val month = MutableStateFlow(MonthKey.current())

    private val refs = combine(
        master.observeCategoriesById(),
        master.observeAllPeople(),
        master.observeAccountsById(),
    ) { categories, people, accounts ->
        Refs(categories, people.associateBy { it.id }, accounts)
    }

    /**
     * The envelope depends on the selected month, so it has to be rebuilt when that changes —
     * `flatMapLatest` rather than `combine`, so switching months cancels the old month's
     * database subscription instead of leaving one open per month ever visited.
     */
    private val envelope = month.flatMapLatest { key ->
        combine(
            planning.observePeriod(key),
            ledger.observeMonthTotals(key),
        ) { period, totals ->
            MonthEnvelope(
                declaredIncomePaise = period?.declaredIncomePaise ?: 0L,
                carryOverPaise = period?.openingCarryOverPaise ?: 0L,
                totals = totals,
            )
        }
    }

    private val monthTxns = month.flatMapLatest { ledger.observeMonth(it) }

    private val counts = combine(
        ledger.observePendingCount(),
        capture.observeUnrecognizedCount(),
        ledger.observeAllDues(),
    ) { pending, unrecognized, dues ->
        Counts(
            pending = pending,
            unrecognized = unrecognized,
            receivablePaise = dues.sumOf { it.receivablePaise }.coerceAtLeast(0L),
            payablePaise = dues.sumOf { it.payablePaise }.coerceAtLeast(0L),
        )
    }

    val state: StateFlow<HomeUiState> = combine(
        month,
        envelope,
        monthTxns,
        refs,
        counts,
    ) { key, env, txns, resolved, badges ->
        val today = MonthKey.current()
        val elapsed = key.dayOfMonthElapsed()
        HomeUiState(
            month = key,
            isCurrentMonth = key == today,
            envelope = env,
            dailyAllowancePaise = env.dailyAllowancePaise(elapsed, key.lengthInDays),
            daysLeft = (key.lengthInDays - elapsed + 1).coerceAtLeast(0),
            rows = txns.take(RECENT_ROWS).map {
                it.toRowUi(resolved.categories, resolved.people, resolved.accounts)
            },
            pendingCount = badges.pending,
            unrecognizedCount = badges.unrecognized,
            receivablePaise = badges.receivablePaise,
            payablePaise = badges.payablePaise,
            loading = false,
        )
    }.stateIn(
        scope = viewModelScope,
        // Kept alive across a configuration change and a quick trip to another screen, but
        // released if the user actually leaves — five open database subscriptions are not
        // free, and re-collecting costs one query.
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState.initial(),
    )

    init {
        viewModelScope.launch {
            // Both are idempotent. Seeding gives a first-run install its default categories
            // and a Cash account; opening the month creates the row the declared-income field
            // writes into, and carries forward last month's leftover if there was one.
            master.seedIfEmpty()
            planning.openMonth(month.value)
        }
    }

    fun showPreviousMonth() = changeMonth(month.value.previous())

    fun showNextMonth() {
        // No forward travel past the current month: there is nothing to see, and an empty
        // future month reads as data loss.
        if (month.value < MonthKey.current()) changeMonth(month.value.next())
    }

    fun showCurrentMonth() = changeMonth(MonthKey.current())

    private fun changeMonth(target: MonthKey) {
        if (target == month.value) return
        month.value = target
        viewModelScope.launch { planning.openMonth(target) }
    }

    fun setDeclaredIncome(rupeeText: String) {
        val paise = Money.fromRupeeString(rupeeText) ?: return
        val target = month.value
        viewModelScope.launch { planning.setDeclaredIncome(target, paise.coerceAtLeast(0L)) }
    }

    private companion object {
        /**
         * Home is a summary, not the ledger. Thirty rows is roughly two screens of scrolling,
         * which is where "recent" stops being recent; the full month lives in Analysis.
         */
        const val RECENT_ROWS = 30
    }
}
