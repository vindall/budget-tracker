package id.personal.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import id.personal.budget.core.money.*
import java.time.LocalDate

@Composable
fun SplitScreen(incomeId: Long?, splitId: Long?) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val original = splitId?.let { book.events[it] ?: return MissingEvent() }
    val old = original?.details as? Split
    val income = incomeId?.let { book.events[it]?.details as? Income }
    val type = old?.incomeType ?: income?.type

    val last = if (old == null && type != null) book.lastSplit(type) else emptyMap()
    var amounts by rememberSaveable {
        mutableStateOf(HashMap((old?.amounts ?: last).mapValues { it.value.toString() }))
    }
    var from by rememberSaveable {
        mutableStateOf(
            old?.fromAccount ?: income?.accountId
                ?: book.activeAccounts().maxByOrNull { book.balance(InAccount(it.id)) }?.id,
        )
    }
    val chosen = amounts.mapValues { it.value.toAmount() }.filterValues { it > 0 }
    val available = book.balance(Unassigned) + (old?.amounts?.values?.sum() ?: 0)
    val remaining = available - chosen.values.sum()

    FormColumn {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AmountRow("Available", formatRupiah(available))
                AmountRow(
                    "Left unassigned", formatRupiah(remaining),
                    if (remaining < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, bold = true,
                )
            }
        }
        if (last.isNotEmpty()) Text("Filled in from your last split. Change anything you like.")
        UpcomingInstallments(book)

        val budgets = (book.activeBudgets() + old?.amounts.orEmpty().keys.mapNotNull { book.budgets[it] }).distinct()
        budgets.forEach { budget ->
            MoneyField(
                budget.name, amounts[budget.id].orEmpty(),
                { amounts = HashMap(amounts + (budget.id to it)) },
                supporting = "${formatRupiah(book.balance(InBudget(budget.id)))} in this budget now",
                isError = remaining < 0,
            )
        }
        Choice("The money is in", book.accountOptions(from), from, { from = it })
        if (remaining < 0) ErrorText("You have assigned ${formatRupiah(-remaining)} more than is available.")
        Button(
            onClick = {
                val details = Split(chosen, type, from)
                actions.change(
                    "Split saved",
                    onSaved = { if (it.after.openTasks().isEmpty()) navigator.back() else navigator.replace(Screen.Transfers) },
                ) {
                    val today = LocalDate.now()
                    if (original == null) it.add(Entry(timeFor(today), details), today)
                    else it.edit(original.id, original.entry.copy(details = details), today)
                }
            },
            Modifier.fillMaxWidth(),
            enabled = remaining >= 0 && chosen.isNotEmpty(),
        ) { Text("Save split") }
        OutlinedButton(onClick = navigator::back, Modifier.fillMaxWidth()) { Text("Not now") }
    }
}

@Composable
private fun UpcomingInstallments(book: Book) {
    val months = book.upcomingInstallments().groupBy { it.month }.entries.sortedBy { it.key }.take(3)
    if (months.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Upcoming installments", fontWeight = FontWeight.Bold)
            months.forEach { (month, items) ->
                items.groupBy { it.source }.forEach { (source, charges) ->
                    AmountRow("${month.label()}, ${book.nameOf(source)}", formatRupiah(charges.sumOf { it.amount }))
                }
            }
        }
    }
}

@Composable
fun TransfersScreen() {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val tasks = book.openTasks()
    FormColumn {
        if (tasks.isEmpty()) {
            Text("All transfers are done.", style = MaterialTheme.typography.titleMedium)
            return@FormColumn
        }
        Text("Make each transfer in your bank app, then record it here.")
        tasks.forEach { task ->
            val budget = book.budgets.getValue(task.budgetId).name
            val destination = task.to?.let { book.nameOf(InAccount(it)) }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AmountRow(budget, formatRupiah(task.amount), bold = true)
                    Text(
                        if (destination != null) "${book.nameOf(InAccount(task.from))} to $destination"
                        else "Send from ${book.nameOf(InAccount(task.from))}. Counts as spent once sent.",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { navigator.open(Screen.RecordTransfer(task.id)) }) { Text("Done") }
                        TextButton(onClick = { actions.change("Skipped. No money was moved.") { it.skipTask(task.id) } }) {
                            Text("Not needed")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RecordTransferScreen(taskId: Long) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val task = book.tasks[taskId] ?: return MissingEvent()
    var amount by rememberSaveable { mutableStateOf(task.amount.toString()) }
    var from by rememberSaveable { mutableStateOf(task.from) }
    FormColumn {
        Text(
            "${book.nameOf(InBudget(task.budgetId))}: " + (task.to?.let { "to ${book.nameOf(InAccount(it))}" } ?: "sent away"),
            style = MaterialTheme.typography.titleMedium,
        )
        MoneyField("Amount sent", amount, { amount = it })
        Choice("From account", book.accountOptions(from), from, { from = it })
        Button(onClick = {
            actions.change("Transfer recorded", onSaved = { navigator.back() }) {
                it.completeTask(taskId, amount.toAmount(), from, timeFor(LocalDate.now()))
            }
        }, Modifier.fillMaxWidth(), enabled = amount.toAmount() > 0) { Text("Record") }
    }
}

@Composable
fun CoverScreen(budgetId: Long, eventId: Long?) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val original = eventId?.let { book.events[it] ?: return MissingEvent() }
    val old = (original?.details as? Cover)?.from.orEmpty()
    // Keyed by budget id, with 0 for Unassigned, so Android can save it.
    var amounts by rememberSaveable {
        mutableStateOf(HashMap(old.entries.associate { (source, amount) -> ((source as? InBudget)?.budgetId ?: 0L) to amount.toString() }))
    }
    val name = book.nameOf(InBudget(budgetId))
    val needed = (old.values.sum() - book.balance(InBudget(budgetId))).coerceAtLeast(0)
    val chosen = amounts.mapValues { it.value.toAmount() }.filterValues { it > 0 }
        .mapKeys { (id, _) -> if (id == 0L) Unassigned else InBudget(id) }
    val total = chosen.values.sum()
    fun available(source: Source) = (book.balance(source) + (old[source] ?: 0)).coerceAtLeast(0)
    val tooMuch = chosen.any { (source, amount) -> amount > available(source) }

    FormColumn {
        if (needed == 0L && original == null) {
            Text("$name is no longer overspent.")
            Button(onClick = navigator::back) { Text("Back") }
            return@FormColumn
        }
        Text("$name needs ${formatRupiah(needed)}. What should cover it?", style = MaterialTheme.typography.titleMedium)
        Text("You can use more than one.")
        AmountRow("Still to cover", formatRupiah((needed - total).coerceAtLeast(0)), bold = true)
        book.sourceOptions().map { it.first }.plus(old.keys).distinct()
            .filter { it != InBudget(budgetId) && available(it) > 0 }
            .forEach { source ->
                val id = (source as? InBudget)?.budgetId ?: 0L
                val typed = amounts[id].orEmpty()
                MoneyField(
                    book.nameOf(source), typed, { amounts = HashMap(amounts + (id to it)) },
                    supporting = "${formatRupiah(available(source))} available",
                    isError = typed.toAmount() > available(source),
                )
                val rest = needed - (total - typed.toAmount())
                if (rest > 0 && typed.isEmpty()) {
                    TextButton(onClick = { amounts = HashMap(amounts + (id to minOf(rest, available(source)).toString())) }) {
                        Text("Use ${formatRupiah(minOf(rest, available(source)))} from ${book.nameOf(source)}")
                    }
                }
            }
        if (total > needed) ErrorText("That is ${formatRupiah(total - needed)} more than needed.")
        Button(
            onClick = {
                actions.change("Overspend covered", onSaved = { navigator.back() }) {
                    val today = LocalDate.now()
                    val details = Cover(budgetId, chosen)
                    if (original == null) it.add(Entry(timeFor(today), details), today)
                    else it.edit(original.id, original.entry.copy(details = details), today)
                }
            },
            Modifier.fillMaxWidth(),
            enabled = total in 1..needed && !tooMuch,
        ) { Text("Save") }
        OutlinedButton(onClick = navigator::back, Modifier.fillMaxWidth()) {
            Text(if (original == null) "Decide later" else "Cancel")
        }
    }
}
