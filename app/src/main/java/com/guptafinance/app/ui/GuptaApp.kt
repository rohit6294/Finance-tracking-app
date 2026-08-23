package com.guptafinance.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.guptafinance.app.ui.accounts.AccountsScreen
import com.guptafinance.app.ui.add.AddEditScreen
import com.guptafinance.app.ui.analysis.AnalysisScreen
import com.guptafinance.app.ui.budget.BudgetsScreen
import com.guptafinance.app.ui.category.CategoriesScreen
import com.guptafinance.app.ui.dues.DuesScreen
import com.guptafinance.app.ui.home.HomeScreen
import com.guptafinance.app.ui.messages.MessagesScreen
import com.guptafinance.app.ui.messages.RulesScreen
import com.guptafinance.app.ui.people.PeopleScreen
import com.guptafinance.app.ui.people.PersonDetailScreen
import com.guptafinance.app.ui.recurring.RecurringScreen
import com.guptafinance.app.ui.review.ReviewScreen
import com.guptafinance.app.ui.settings.SettingsScreen
import com.guptafinance.app.ui.split.SplitScreen
import com.guptafinance.app.ui.txn.TxnDetailScreen

/**
 * The whole app's chrome and navigation graph.
 *
 * One [Scaffold] owns the top bar, the bottom bar and the FAB for every destination, rather than
 * each screen carrying its own. That is the difference between fifteen screens that each have to
 * remember to draw a back arrow and handle window insets, and fifteen screens that are only
 * content. The cost is this file knowing every route's title, which is a small and obvious
 * table rather than a duplicated pattern.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuptaApp() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val route = backStackEntry?.destination?.route
    val isTopLevel = route in Routes.bottomBar

    val container = LocalAppContainer.current
    val pendingCount by container.ledger.observePendingCount()
        .collectAsStateWithLifecycle(initialValue = 0)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(titleFor(route)) },
                navigationIcon = {
                    if (!isTopLevel && route != null) {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
                actions = {
                    if (route == Routes.HOME) {
                        IconButton(onClick = { navController.navigate(Routes.SETTINGS) }) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (isTopLevel) {
                BottomBar(
                    current = route,
                    pendingCount = pendingCount,
                    onSelect = { target -> navController.switchTab(target) },
                )
            }
        },
        floatingActionButton = {
            if (isTopLevel) {
                FloatingActionButton(onClick = { navController.navigate(Routes.add()) }) {
                    Icon(Icons.Default.Add, contentDescription = "Add an entry")
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    onOpenReview = { navController.switchTab(Routes.REVIEW) },
                    onOpenTxn = { navController.navigate(Routes.txn(it)) },
                    onOpenDues = { navController.navigate(Routes.DUES) },
                    onOpenAnalysis = { navController.switchTab(Routes.ANALYSIS) },
                    onOpenBudgets = { navController.navigate(Routes.BUDGETS) },
                    onOpenRecurring = { navController.navigate(Routes.RECURRING) },
                    onOpenSplit = { navController.navigate(Routes.SPLIT) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                )
            }

            composable(Routes.REVIEW) {
                ReviewScreen(onOpenTxn = { navController.navigate(Routes.txn(it)) })
            }

            composable(Routes.PEOPLE) {
                PeopleScreen(onOpenPerson = { navController.navigate(Routes.person(it)) })
            }

            composable(Routes.ANALYSIS) {
                AnalysisScreen(onOpenBudgets = { navController.navigate(Routes.BUDGETS) })
            }

            composable(Routes.DUES) {
                DuesScreen(onOpenPerson = { navController.navigate(Routes.person(it)) })
            }

            composable(Routes.CATEGORIES) { CategoriesScreen() }
            composable(Routes.BUDGETS) { BudgetsScreen() }
            composable(Routes.RECURRING) { RecurringScreen() }
            composable(Routes.SPLIT) { SplitScreen() }
            composable(Routes.MESSAGES) { MessagesScreen() }
            composable(Routes.RULES) { RulesScreen() }
            composable(Routes.ACCOUNTS) { AccountsScreen() }

            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onOpenCategories = { navController.navigate(Routes.CATEGORIES) },
                    onOpenAccounts = { navController.navigate(Routes.ACCOUNTS) },
                    onOpenMessages = { navController.navigate(Routes.MESSAGES) },
                    onOpenRules = { navController.navigate(Routes.RULES) },
                )
            }

            composable(
                route = Routes.ADD,
                arguments = listOf(navArgument(Routes.ARG_TXN_ID) { type = NavType.LongType }),
            ) { entry ->
                AddEditScreen(
                    txnId = entry.arguments?.getLong(Routes.ARG_TXN_ID) ?: Routes.NEW_ENTRY,
                    onDone = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.TXN,
                arguments = listOf(navArgument(Routes.ARG_TXN_ID) { type = NavType.LongType }),
            ) { entry ->
                val id = entry.arguments?.getLong(Routes.ARG_TXN_ID) ?: Routes.NEW_ENTRY
                TxnDetailScreen(
                    txnId = id,
                    onEdit = { navController.navigate(Routes.edit(id)) },
                    onDone = { navController.popBackStack() },
                    onOpenPerson = { navController.navigate(Routes.person(it)) },
                )
            }

            composable(
                route = Routes.PERSON,
                arguments = listOf(navArgument(Routes.ARG_PERSON_ID) { type = NavType.LongType }),
            ) { entry ->
                PersonDetailScreen(
                    personId = entry.arguments?.getLong(Routes.ARG_PERSON_ID) ?: 0L,
                    onOpenTxn = { navController.navigate(Routes.txn(it)) },
                    onDone = { navController.popBackStack() },
                )
            }
        }
    }
}

/**
 * Tab switching, as distinct from pushing a screen.
 *
 * Without `launchSingleTop` and the `popUpTo(startDestination)`, tapping Home → Review → Home
 * three times leaves six entries on the back stack and six presses of the system back button
 * before the app closes. `saveState`/`restoreState` is what keeps a half-scrolled review list
 * where it was when the user glances at Home and comes back.
 */
private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BottomBar(
    current: String?,
    pendingCount: Int,
    onSelect: (String) -> Unit,
) {
    NavigationBar {
        Routes.bottomBar.forEach { route ->
            NavigationBarItem(
                selected = current == route,
                onClick = { onSelect(route) },
                label = { Text(tabLabel(route)) },
                icon = {
                    if (route == Routes.REVIEW && pendingCount > 0) {
                        BadgedBox(badge = { Badge { Text(pendingCount.toString()) } }) {
                            Icon(tabIcon(route), contentDescription = null)
                        }
                    } else {
                        Icon(tabIcon(route), contentDescription = null)
                    }
                },
            )
        }
    }
}

private fun tabLabel(route: String): String = when (route) {
    Routes.HOME -> "Home"
    Routes.REVIEW -> "Review"
    Routes.PEOPLE -> "People"
    Routes.ANALYSIS -> "Analysis"
    else -> route
}

@Composable
private fun tabIcon(route: String) = when (route) {
    Routes.REVIEW -> Icons.Default.Inbox
    Routes.PEOPLE -> Icons.Default.People
    Routes.ANALYSIS -> Icons.Default.BarChart
    else -> Icons.Default.Home
}

private fun titleFor(route: String?): String = when (route) {
    Routes.HOME -> "Gupta Finance"
    Routes.REVIEW -> "Review"
    Routes.PEOPLE -> "People"
    Routes.ANALYSIS -> "Analysis"
    Routes.DUES -> "Who owes what"
    Routes.CATEGORIES -> "Categories"
    Routes.BUDGETS -> "Budgets"
    Routes.RECURRING -> "Bills & subscriptions"
    Routes.SPLIT -> "Split a bill"
    Routes.SETTINGS -> "Settings"
    Routes.MESSAGES -> "Captured messages"
    Routes.RULES -> "What the app has learned"
    Routes.ACCOUNTS -> "Accounts"
    Routes.ADD -> "Entry"
    Routes.TXN -> "Transaction"
    Routes.PERSON -> "Person"
    else -> "Gupta Finance"
}
