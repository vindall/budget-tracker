package id.personal.budget.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.personal.budget.budgetApp
import id.personal.budget.capture.NotificationRecorderService
import id.personal.budget.core.money.*
import id.personal.budget.data.Setting
import id.personal.budget.data.SettingNames
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun HomeScreen() {
    val book = LocalBook.current
    val navigator = LocalNavigator.current
    val today = LocalDate.now()
    val spent = book.spentIn(YearMonth.from(today))

    MonthEndQuestion(book, today)
    FormColumn {
        ListenerWarning()

        val overspent = book.overspentBudgets()
        val transfers = book.openTasks()
        if (overspent.isNotEmpty() || transfers.isNotEmpty()) {
            Text("Waiting for you", style = MaterialTheme.typography.titleMedium)
            overspent.forEach { budget ->
                Tile(
                    { navigator.open(Screen.CoverBudget(budget.id)) },
                    CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer),
                ) { Text("${budget.name} is overspent by ${formatRupiah(-book.balance(InBudget(budget.id)))}. Choose what covers it.") }
            }
            if (transfers.isNotEmpty()) {
                Tile(
                    { navigator.open(Screen.Transfers) },
                    CardDefaults.cardColors(MaterialTheme.colorScheme.tertiaryContainer),
                ) {
                    val count = if (transfers.size == 1) "1 transfer" else "${transfers.size} transfers"
                    Text("$count to make: ${formatRupiah(transfers.sumOf { it.amount })}")
                }
            }
        }

        Text("Left to spend", style = MaterialTheme.typography.titleMedium)
        book.activeBudgets().forEach { budget ->
            val left = book.balance(InBudget(budget.id))
            val waiting = book.waitingToTransfer(budget.id)
            Tile({ navigator.open(Screen.History(budget.id)) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(budget.name)
                        Text(
                            if (waiting > 0) "${formatRupiah(waiting)} waiting to transfer"
                            else "${formatRupiah(spent[InBudget(budget.id)] ?: 0)} spent this month",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        formatRupiah(left),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (left < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        val unassigned = book.balance(Unassigned)
        Tile({ navigator.open(Screen.SplitIncome()) }) {
            AmountRow(
                "Unassigned", formatRupiah(unassigned),
                if (unassigned < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, bold = true,
            )
            Text(
                if (unassigned < 0) "More is assigned than you have. Tap to see your budgets."
                else "Tap to assign to budgets",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AmountRow("Spent this month", formatRupiah(spent.values.sum()), bold = true)
                AmountRow("Card reserve", formatRupiah(book.balance(CardReserve)))
                val toCome = book.upcomingInstallments().sumOf { it.amount }
                if (toCome > 0) AmountRow("Installments still to come", formatRupiah(toCome))
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("In your accounts", fontWeight = FontWeight.Bold)
                book.activeAccounts().forEach { AmountRow(it.name, formatRupiah(book.balance(InAccount(it.id)))) }
            }
        }
        Spacer(Modifier.height(72.dp)) // Keeps the last card clear of the Add button.
    }
}

@Composable
private fun Tile(
    onClick: () -> Unit,
    colors: CardColors = CardDefaults.cardColors(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = colors) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

/** Once per month end, asks again about overspending the user chose to decide later. */
@Composable
private fun MonthEndQuestion(book: Book, today: LocalDate) {
    val app = LocalContext.current.budgetApp
    val navigator = LocalNavigator.current
    val dao = remember { app.database.recorder() }
    // "loading" until the setting has been read, so the question never flashes up by mistake.
    val asked by remember { dao.setting(SettingNames.MONTH_END_ASKED).map { it.orEmpty() } }
        .collectAsStateWithLifecycle("loading")
    if (asked == "loading") return
    val budgets = book.monthEndOverspends(today, asked.ifEmpty { null }?.let(YearMonth::parse))
    if (budgets.isEmpty()) return

    fun answered() {
        app.scope.launch { dao.put(Setting(SettingNames.MONTH_END_ASKED, closingMonth(today).toString())) }
    }
    AlertDialog(
        onDismissRequest = ::answered,
        title = { Text("Still overspent at month end") },
        text = {
            Text(budgets.joinToString("\n") { "${it.name}: ${formatRupiah(book.balance(InBudget(it.id)))}" })
        },
        confirmButton = {
            TextButton(onClick = {
                answered()
                navigator.open(Screen.CoverBudget(budgets.first().id))
            }) { Text("Choose what covers it") }
        },
        dismissButton = { TextButton(onClick = ::answered) { Text("Decide later") } },
    )
}

@Composable
private fun ListenerWarning() {
    val app = LocalContext.current.budgetApp
    val navigator = LocalNavigator.current
    val monitored by remember { app.database.recorder().monitoredApps() }.collectAsStateWithLifecycle(emptyList())
    val connected by NotificationRecorderService.connected.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(hasNotificationAccess(app)) }
    var waitedLongEnough by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        access = hasNotificationAccess(app)
        onPauseOrDispose { }
    }
    LaunchedEffect(access, connected) {
        waitedLongEnough = false
        if (access && !connected) {
            NotificationRecorderService.requestReconnect(app)
            delay(5_000)
            waitedLongEnough = true
        }
    }
    if (monitored.isEmpty() || connected || (access && !waitedLongEnough)) return
    Tile({ navigator.open(Screen.Recorder) }, CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
        Text(if (access) "The notification recorder is disconnected. Tap to fix it." else "Notification access is off. Tap to fix it.")
    }
}
