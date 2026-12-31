package id.personal.budget.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import id.personal.budget.budgetApp
import id.personal.budget.core.money.*
import id.personal.budget.data.Backup
import id.personal.budget.data.InvalidBackupException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate

@Composable
fun SettingsScreen() {
    val navigator = LocalNavigator.current
    FormColumn {
        listOf(
            Screen.Accounts to "Add, rename, reorder, archive or correct a balance",
            Screen.Budgets to "Add, rename, reorder or archive",
            Screen.BackupData to "Save or restore everything, or export a spreadsheet",
            Screen.Recorder to "Permissions and recorder status",
            Screen.MonitoredApps to "Which apps the recorder reads",
            Screen.Samples to "Review and export captured notifications",
        ).forEach { (screen, explanation) ->
            Column(Modifier.fillMaxWidth().clickable { navigator.open(screen) }.padding(vertical = 8.dp)) {
                Text(screen.title, style = MaterialTheme.typography.titleMedium)
                Text(explanation, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }
}

/** Swaps an item with its neighbour. */
private fun List<Long>.moved(id: Long, by: Int): List<Long> {
    val index = indexOf(id)
    val target = index + by
    return if (target !in indices) this else toMutableList().also { java.util.Collections.swap(it, index, target) }
}

@Composable
private fun ManageRow(name: String, detail: String, archived: Boolean, onEdit: () -> Unit, onMove: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(onClick = onEdit).padding(vertical = 8.dp)) {
            Text(if (archived) "$name (archived)" else name)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { onMove(-1) }) { Text("Up") }
        TextButton(onClick = { onMove(1) }) { Text("Down") }
    }
    HorizontalDivider()
}

@Composable
fun AccountsScreen() {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val accounts = book.accounts.values.sortedBy { it.position }
    FormColumn {
        Text("Tap an account to rename, archive or correct it.")
        accounts.forEach { account ->
            ManageRow(
                account.name, formatRupiah(book.balance(InAccount(account.id))), account.archived,
                { navigator.open(Screen.EditAccount(account.id)) },
            ) { by ->
                actions.change("Moved", undoable = false) { it.reorderAccounts(accounts.map { a -> a.id }.moved(account.id, by)) }
            }
        }
        Button(onClick = { navigator.open(Screen.EditAccount()) }) { Text("Add account") }
        Text("Credit card", style = MaterialTheme.typography.titleMedium)
        AmountRow("Card reserve", formatRupiah(book.balance(CardReserve)))
        OutlinedButton(onClick = { navigator.open(Screen.CorrectBalance()) }) { Text("Correct card reserve") }
    }
}

@Composable
fun EditAccountScreen(accountId: Long?) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val account = book.accounts[accountId]
    var name by rememberSaveable { mutableStateOf(account?.name.orEmpty()) }
    FormColumn {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
        Button(onClick = {
            actions.change("Saved", undoable = false, onSaved = { navigator.back() }) {
                if (account == null) it.addAccount(name.trim()) else it.update(account.copy(name = name.trim()))
            }
        }, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { Text("Save") }
        if (account == null) return@FormColumn
        OutlinedButton(onClick = { navigator.replace(Screen.CorrectBalance(account.id)) }, Modifier.fillMaxWidth()) {
            Text("Correct balance")
        }
        OutlinedButton(onClick = {
            actions.change(if (account.archived) "Restored" else "Archived", undoable = false, onSaved = { navigator.back() }) {
                it.update(account.copy(archived = !account.archived))
            }
        }, Modifier.fillMaxWidth()) { Text(if (account.archived) "Restore" else "Archive") }
    }
}

@Composable
fun CorrectBalanceScreen(accountId: Long?) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val bucket = accountId?.let(::InAccount) ?: CardReserve
    val current = book.balance(bucket)
    var actual by rememberSaveable { mutableStateOf(current.toString()) }
    FormColumn {
        Text(book.nameOf(bucket), style = MaterialTheme.typography.titleMedium)
        MoneyField("Real amount", actual, { actual = it }, allowNegative = true)
        Text("Difference: ${formatRupiah(actual.toAmount() - current)}. It will be balanced against Unassigned.")
        Button(onClick = {
            val at = timeFor(LocalDate.now())
            actions.change("Balance corrected", onSaved = { navigator.back() }) {
                if (accountId == null) it.correctReserve(actual.toAmount(), at) else it.correctAccount(accountId, actual.toAmount(), at)
            }
        }, Modifier.fillMaxWidth()) { Text("Correct") }
    }
}

private fun Behaviour.label() = when (this) {
    Behaviour.PER_PURCHASE -> "Tracked per purchase"
    Behaviour.SAVINGS -> "Savings"
    Behaviour.SENT_AWAY -> "Sent all at once"
}

@Composable
fun BudgetsScreen() {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val budgets = book.budgets.values.sortedBy { it.position }
    FormColumn {
        Text("Tap a budget to change it.")
        budgets.forEach { budget ->
            ManageRow(
                budget.name, "${formatRupiah(book.balance(InBudget(budget.id)))} · ${budget.behaviour.label()}", budget.archived,
                { navigator.open(Screen.EditBudget(budget.id)) },
            ) { by ->
                actions.change("Moved", undoable = false) { it.reorderBudgets(budgets.map { b -> b.id }.moved(budget.id, by)) }
            }
        }
        Button(onClick = { navigator.open(Screen.EditBudget()) }) { Text("Add budget") }
    }
}

@Composable
fun EditBudgetScreen(budgetId: Long?) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val budget = book.budgets[budgetId]
    var name by rememberSaveable { mutableStateOf(budget?.name.orEmpty()) }
    var keptIn by rememberSaveable { mutableStateOf(budget?.keptIn ?: 0L) } // 0 means nowhere in particular
    var behaviour by rememberSaveable { mutableStateOf(budget?.behaviour ?: Behaviour.PER_PURCHASE) }
    FormColumn {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
        Choice("Behaviour", Behaviour.entries.map { it to it.label() }, behaviour, { behaviour = it })
        Choice("Usually kept in", listOf(0L to "Nowhere in particular") + book.accountOptions(keptIn), keptIn, { keptIn = it })
        Button(onClick = {
            val account = keptIn.takeIf { it != 0L }
            actions.change("Saved", undoable = false, onSaved = { navigator.back() }) {
                if (budget == null) it.addBudget(name.trim(), account, behaviour)
                else it.update(budget.copy(name = name.trim(), keptIn = account, behaviour = behaviour))
            }
        }, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { Text("Save") }
        if (budget == null) return@FormColumn
        OutlinedButton(onClick = {
            actions.change(if (budget.archived) "Restored" else "Archived", undoable = false, onSaved = { navigator.back() }) {
                it.update(budget.copy(archived = !budget.archived))
            }
        }, Modifier.fillMaxWidth()) { Text(if (budget.archived) "Restore" else "Archive") }
    }
}

@Composable
fun BackupScreen() {
    val app = LocalContext.current.budgetApp
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    var warning by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Pair<Backup, Book>?>(null) }

    fun save(uri: android.net.Uri?, content: suspend () -> String) {
        if (uri == null) return
        scope.launch {
            val saved = app.scope.async(Dispatchers.IO) {
                try {
                    val text = content()
                    val output = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                    output.use { it.write(text.toByteArray()) }
                    true
                } catch (_: IOException) {
                    false
                }
            }.await()
            actions.show(if (saved) "Exported" else "Export failed: the file could not be written.")
        }
    }
    val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { save(it) { app.money.export() } }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        save(uri) { app.money.book.value!!.toCsv() }
    }
    val openJson = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                pending = app.scope.async(Dispatchers.IO) {
                    val input = app.contentResolver.openInputStream(uri) ?: throw IOException()
                    app.money.read(input.use { it.readBytes().decodeToString() })
                }.await()
            } catch (_: InvalidBackupException) {
                actions.show("This is not a valid Budget backup. Nothing was changed.")
            } catch (_: IOException) {
                actions.show("The file could not be read. Nothing was changed.")
            }
        }
    }

    FormColumn {
        Card(Modifier.fillMaxWidth()) {
            Text(
                "Your data is only on this phone. If the phone is lost or the app is uninstalled, a backup file is the only way to get it back.",
                Modifier.padding(16.dp),
            )
        }
        Button(onClick = { warning = "json" }, Modifier.fillMaxWidth()) { Text("Export full backup (JSON)") }
        OutlinedButton(onClick = { warning = "csv" }, Modifier.fillMaxWidth()) { Text("Export spreadsheet (CSV)") }
        OutlinedButton(onClick = { openJson.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) { Text("Restore from backup") }
        Text("Backups do not include captured notification samples.", style = MaterialTheme.typography.bodySmall)
    }
    warning?.let { kind ->
        ConfirmDialog(
            "This file is not encrypted",
            "Anyone who opens it can read your balances and transactions. Save it somewhere private.",
            "Choose where to save",
            onConfirm = {
                val date = LocalDate.now()
                if (kind == "json") saveJson.launch("budget-backup-$date.json") else saveCsv.launch("budget-$date.csv")
            },
            onDismiss = { warning = null },
        )
    }
    pending?.let { (backup, imported) ->
        ConfirmDialog(
            "Replace everything?",
            "The backup has ${imported.accounts.size} accounts, ${imported.budgets.size} budgets and ${imported.events.size} entries. " +
                "It will replace all money data in the app now. This cannot be undone.",
            "Replace",
            onConfirm = {
                scope.launch {
                    app.scope.async { app.money.import(backup, imported) }.await()
                    actions.show("Backup restored")
                }
            },
            onDismiss = { pending = null },
        )
    }
}
