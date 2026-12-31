package id.personal.budget.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import id.personal.budget.BudgetApp
import id.personal.budget.R
import id.personal.budget.budgetApp
import id.personal.budget.core.money.Book
import id.personal.budget.core.money.Change
import id.personal.budget.core.money.MoneyException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Every place in the app. Android saves the list of open screens, so these must be serializable. */
@Serializable
sealed interface Screen : NavKey {
    val title: String

    @Serializable data object Home : Screen { override val title get() = "Budget" }
    @Serializable data class History(val budgetId: Long? = null) : Screen { override val title get() = "History" }
    @Serializable data object Settings : Screen { override val title get() = "Settings" }

    /** Adds a new entry, or edits [eventId]. */
    @Serializable data class EditEntry(val eventId: Long? = null) : Screen {
        override val title get() = if (eventId == null) "Add" else "Edit"
    }
    @Serializable data class SplitIncome(val incomeId: Long? = null, val splitId: Long? = null) : Screen {
        override val title get() = "Split income"
    }
    @Serializable data object Transfers : Screen { override val title get() = "Transfer checklist" }
    @Serializable data class CoverBudget(val budgetId: Long, val eventId: Long? = null) : Screen {
        override val title get() = "Cover overspend"
    }
    @Serializable data class EventDetails(val eventId: Long) : Screen { override val title get() = "Details" }
    @Serializable data class EditAmount(val eventId: Long) : Screen { override val title get() = "Edit" }
    @Serializable data class AddRefund(val originalId: Long) : Screen { override val title get() = "Refund" }
    @Serializable data object Accounts : Screen { override val title get() = "Accounts" }
    /** Edits an account, or adds one if [accountId] is null. */
    @Serializable data class EditAccount(val accountId: Long? = null) : Screen {
        override val title get() = if (accountId == null) "New account" else "Edit account"
    }

    /** Corrects an account, or the card reserve if [accountId] is null. */
    @Serializable data class CorrectBalance(val accountId: Long? = null) : Screen { override val title get() = "Correct balance" }
    @Serializable data class EditBudget(val budgetId: Long? = null) : Screen {
        override val title get() = if (budgetId == null) "New budget" else "Edit budget"
    }
    @Serializable data class RecordTransfer(val taskId: Long) : Screen { override val title get() = "Record transfer" }
    @Serializable data object Budgets : Screen { override val title get() = "Budgets" }
    @Serializable data object BackupData : Screen { override val title get() = "Backup and export" }
    @Serializable data object Recorder : Screen { override val title get() = "Notification access" }
    @Serializable data object MonitoredApps : Screen { override val title get() = "Apps to record" }
    @Serializable data object Samples : Screen { override val title get() = "Samples" }
}

class Navigator(private val stack: MutableList<NavKey>) {
    fun open(screen: Screen) { stack.add(screen) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replace(screen: Screen) {
        back()
        open(screen)
    }

    /** Switches tab. Back from any tab returns to Home. */
    fun tab(screen: Screen) {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        if (screen != Screen.Home) stack.add(screen)
    }
}

/** Runs changes to the money data, reports problems and offers undo. */
class Actions(
    private val app: BudgetApp,
    private val scope: CoroutineScope,
    private val snackbar: SnackbarHostState,
) {
    private var busy = false

    fun show(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    /** [onSaved] runs only if the change was saved. Taps made while one is being saved are ignored. */
    fun change(message: String, undoable: Boolean = true, onSaved: (Change) -> Unit = {}, operation: (Book) -> Book) {
        if (busy) return
        busy = true
        scope.launch {
            val change = try {
                // Saved in the app's own scope, so closing the screen cannot interrupt it.
                app.scope.async { app.money.update(operation) }.await()
            } catch (e: MoneyException) {
                show(e.problem.message)
                return@launch
            } catch (_: ArithmeticException) {
                show("That amount is too large.")
                return@launch
            } finally {
                busy = false
            }
            onSaved(change)
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                message, if (undoable) "Undo" else null, duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) {
                change("Undone", undoable = false) { change.undo(it) }
            }
        }
    }
}

val LocalBook = staticCompositionLocalOf<Book> { error("No book") }
val LocalActions = staticCompositionLocalOf<Actions> { error("No actions") }
val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator") }

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
        content = content,
    )
}

private val tabs = listOf(
    Triple(Screen.Home, "Home", R.drawable.ic_home),
    Triple(Screen.History(), "History", R.drawable.ic_history),
    Triple(Screen.Settings, "Settings", R.drawable.ic_settings),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell() {
    val app = LocalContext.current.budgetApp
    val current by app.money.book.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        app.scope.launch { app.money.refresh() }
        onPauseOrDispose { }
    }
    val book = current ?: return // The database is still being opened; this takes a moment at most.

    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val actions = remember { Actions(app, scope, snackbar) }
    val stack = rememberNavBackStack(Screen.Home)
    val navigator = remember(stack) { Navigator(stack) }
    val screen = stack.last() as Screen
    val tab = tabs.find { it.first::class == screen::class }
    val settingUp = book.accounts.isEmpty()

    CompositionLocalProvider(LocalBook provides book, LocalActions provides actions, LocalNavigator provides navigator) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (settingUp) "Welcome" else screen.title) },
                    navigationIcon = {
                        if (tab == null) {
                            IconButton(onClick = navigator::back) {
                                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back")
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (tab != null && !settingUp) {
                    NavigationBar {
                        tabs.forEach { (target, name, icon) ->
                            NavigationBarItem(
                                selected = target::class == screen::class,
                                onClick = { navigator.tab(target) },
                                icon = { Icon(painterResource(icon), contentDescription = null) },
                                label = { Text(name) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            val modifier = Modifier.padding(padding).consumeWindowInsets(padding).imePadding()
            if (settingUp) {
                OpeningScreen(modifier)
                return@Scaffold
            }
            Column(modifier) {
                Box(Modifier.weight(1f)) {
                    NavDisplay(
                        backStack = stack,
                        onBack = navigator::back,
                        entryProvider = entryProvider {
                            entry<Screen.Home> { HomeScreen() }
                            entry<Screen.History> { HistoryScreen(it.budgetId) }
                            entry<Screen.Settings> { SettingsScreen() }
                            entry<Screen.EditEntry> { EntryScreen(it.eventId) }
                            entry<Screen.SplitIncome> { SplitScreen(it.incomeId, it.splitId) }
                            entry<Screen.Transfers> { TransfersScreen() }
                            entry<Screen.CoverBudget> { CoverScreen(it.budgetId, it.eventId) }
                            entry<Screen.EventDetails> { EventDetailsScreen(it.eventId) }
                            entry<Screen.EditAmount> { AmountScreen(it.eventId) }
                            entry<Screen.AddRefund> { RefundScreen(it.originalId) }
                            entry<Screen.Accounts> { AccountsScreen() }
                            entry<Screen.EditAccount> { EditAccountScreen(it.accountId) }
                            entry<Screen.CorrectBalance> { CorrectBalanceScreen(it.accountId) }
                            entry<Screen.Budgets> { BudgetsScreen() }
                            entry<Screen.EditBudget> { EditBudgetScreen(it.budgetId) }
                            entry<Screen.RecordTransfer> { RecordTransferScreen(it.taskId) }
                            entry<Screen.BackupData> { BackupScreen() }
                            entry<Screen.Recorder> { SetupScreen() }
                            entry<Screen.MonitoredApps> { AppsScreen() }
                            entry<Screen.Samples> { SamplesScreen() }
                        },
                    )
                    if (screen is Screen.Home || screen is Screen.History) {
                        ExtendedFloatingActionButton(
                            onClick = { navigator.open(Screen.EditEntry()) },
                            Modifier.align(Alignment.BottomEnd).padding(16.dp),
                        ) { Text("+  Add") }
                    }
                }
                // Below the screen rather than on top of it, so it never hides a button and none hides it.
                SnackbarHost(snackbar)
            }
        }
    }
}
