package com.guptafinance.app

import android.app.Application
import android.content.Context
import com.guptafinance.app.data.AppDatabase
import com.guptafinance.app.data.RoomTransactionRunner
import com.guptafinance.app.data.TransactionRunner
import com.guptafinance.app.data.backup.BackupRepository
import com.guptafinance.app.data.contacts.ContactImporter
import com.guptafinance.app.data.repo.CaptureRepository
import com.guptafinance.app.data.repo.LedgerRepository
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.data.repo.PlanningRepository
import com.guptafinance.app.data.repo.SettingsRepository
import com.guptafinance.app.data.repo.settingsDataStore
import com.guptafinance.app.domain.capture.CaptureIngestor
import com.guptafinance.app.domain.review.ReviewCoordinator
import com.guptafinance.app.notify.Notifications
import com.guptafinance.app.work.ReviewReminder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The app's dependency graph, assembled by hand.
 *
 * There is no Hilt here, and that is a decision rather than an omission. This app has one
 * database, a handful of repositories and a single process; the entire graph is the file
 * you are reading. Hilt would add an annotation processor to every build, move that graph
 * into generated code, and turn a wiring mistake from a red line in the editor into a
 * build failure that quotes a generated class nobody wrote. Manual construction is
 * strictly easier to follow at this size, and easier to substitute in tests — a fake DAO
 * is passed to a constructor instead of installed into a test component.
 *
 * Everything is `by lazy` so nothing is built during `Application.onCreate()`. That
 * matters more than it looks: the SMS receiver and the notification listener can both be
 * started by the system with no Activity involved, and building the database eagerly would
 * put disk I/O on the main thread of every cold start, whether or not anything needed it.
 */
class AppContainer(private val context: Context) {

    val database: AppDatabase by lazy { AppDatabase.build(context) }

    val transactionRunner: TransactionRunner by lazy { RoomTransactionRunner(database) }

    /**
     * Scope for work that belongs to the process rather than to a screen.
     *
     * Used by the capture receivers, which have no lifecycle of their own to hang a
     * coroutine on. [SupervisorJob] so one failed ingest cannot cancel the scope and take
     * every later capture down with it — a single malformed message must not silently stop
     * the app from recording anything again until it is restarted.
     */
    val applicationScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    val captureIngestor: CaptureIngestor by lazy {
        CaptureIngestor(
            messages = database.capturedMessageDao(),
            txns = database.txnDao(),
            rules = database.ruleDao(),
            aliases = database.personAliasDao(),
            accounts = database.accountDao(),
            transactions = transactionRunner,
        )
    }

    // ------------------------------------------------------------------- repositories

    val ledger: LedgerRepository by lazy {
        LedgerRepository(
            txns = database.txnDao(),
            suppressions = database.dedupSuppressionDao(),
            transactions = transactionRunner,
        )
    }

    val masterData: MasterDataRepository by lazy {
        MasterDataRepository(
            people = database.personDao(),
            aliases = database.personAliasDao(),
            categories = database.categoryDao(),
            accounts = database.accountDao(),
            budgets = database.budgetDao(),
            ledger = ledger,
            transactions = transactionRunner,
        )
    }

    val planning: PlanningRepository by lazy {
        PlanningRepository(
            periods = database.monthlyPeriodDao(),
            budgets = database.budgetDao(),
            recurring = database.recurringDao(),
            splits = database.splitDao(),
            txns = database.txnDao(),
            ledger = ledger,
            transactions = transactionRunner,
        )
    }

    val capture: CaptureRepository by lazy {
        CaptureRepository(
            messages = database.capturedMessageDao(),
            rules = database.ruleDao(),
            ingestor = captureIngestor,
        )
    }

    /**
     * Preferences, on the application context.
     *
     * `settingsDataStore` is a property delegate, which means exactly one DataStore may exist
     * per file per process — creating a second one throws. Going through the application
     * context rather than whatever Context happened to build this container is what guarantees
     * that: an Activity context would produce a different receiver for the same delegate.
     */
    val settings: SettingsRepository by lazy {
        SettingsRepository(context.applicationContext.settingsDataStore)
    }

    val review: ReviewCoordinator by lazy {
        ReviewCoordinator(
            ledger = ledger,
            master = masterData,
            rules = database.ruleDao(),
            transactions = transactionRunner,
        )
    }

    val contacts: ContactImporter by lazy {
        ContactImporter(
            context = context.applicationContext,
            people = database.personDao(),
            aliases = database.personAliasDao(),
            master = masterData,
            transactions = transactionRunner,
        )
    }

    val backup: BackupRepository by lazy {
        BackupRepository(
            db = database,
            settings = settings,
            transactions = transactionRunner,
            appVersionName = BuildConfig.VERSION_NAME,
        )
    }
}

class GuptaFinanceApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // Cheap and synchronous — creating a channel that already exists is a no-op, and doing it
        // here means a notification can never be posted into a channel that does not yet exist.
        Notifications.ensureChannels(this)

        // Reading settings touches DataStore, so it goes on the IO scope rather than blocking
        // startup. Re-scheduling on every launch is intentional: it recomputes the delay to the
        // next reminder time, which repairs the schedule if the chain was ever broken by a force
        // stop, and costs one enqueue otherwise.
        container.applicationScope.launch {
            runCatching {
                ReviewReminder.syncFrom(this@GuptaFinanceApp, container.settings.current())
            }
        }
    }
}

/**
 * Reaches the container from a component that only has a Context.
 *
 * `applicationContext` rather than the receiver itself, because a `BroadcastReceiver` is
 * handed a `ReceiverRestrictedContext` and a `Service` is its own Context — neither can be
 * cast to the Application.
 */
val Context.appContainer: AppContainer
    get() = (applicationContext as GuptaFinanceApp).container
