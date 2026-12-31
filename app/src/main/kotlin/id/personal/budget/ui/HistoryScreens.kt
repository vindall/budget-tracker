package id.personal.budget.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.personal.budget.core.money.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private const val ANY = -1L

@Composable
fun HistoryScreen(budgetId: Long?) {
    val book = LocalBook.current
    val navigator = LocalNavigator.current
    var text by rememberSaveable { mutableStateOf("") }
    var budget by rememberSaveable { mutableStateOf(budgetId ?: ANY) } // 0 is Unassigned
    var account by rememberSaveable { mutableStateOf(ANY) }
    var month by rememberSaveable { mutableStateOf("") }

    val source = if (budget == ANY) null else if (budget == 0L) Unassigned else InBudget(budget)
    val filter = HistoryFilter(text, source, account.takeIf { it != ANY }, month.ifEmpty { null }?.let(YearMonth::parse))
    val events = remember(book, filter) { book.history(filter) }
    val months = remember(book) { book.events.values.map { YearMonth.from(it.at) }.distinct().sortedDescending() }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Search") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(
                "Budget",
                listOf(ANY to "All") + book.budgets.values.sortedBy { it.position }.map { it.id to it.name } + (0L to "Unassigned"),
                budget, { budget = it }, Modifier.weight(1f),
            )
            Choice(
                "Account", listOf(ANY to "All") + book.accounts.values.sortedBy { it.position }.map { it.id to it.name },
                account, { account = it }, Modifier.weight(1f),
            )
        }
        Choice("Month", listOf("" to "All") + months.map { it.toString() to it.label() }, month, { month = it })
        if (events.isEmpty()) Text("Nothing found.")
        LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
            items(events, key = { it.id }) { event ->
                Row(
                    Modifier.fillMaxWidth().clickable { navigator.open(Screen.EventDetails(event.id)) }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(event.entry.merchant.ifEmpty { typeName(event.details) })
                        Text(
                            "${event.at.format(dateFormat)} · ${typeName(event.details)} · ${book.placesOf(event)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(formatRupiah(book.amountOf(event)))
                }
                HorizontalDivider()
            }
        }
    }
}

private fun Book.placesOf(event: Event): String {
    val names = bucketsOf(event).filter { it != CardReserve }.map(::nameOf)
    return if (names.size > 3) "${names.size} places" else names.joinToString()
}

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun EventDetailsScreen(eventId: Long) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    var deleting by rememberSaveable { mutableStateOf(false) }
    val event = book.events[eventId] ?: return MissingEvent()
    val details = event.details

    FormColumn {
        Text(formatRupiah(book.amountOf(event)), style = MaterialTheme.typography.headlineMedium)
        Text(typeName(details), style = MaterialTheme.typography.titleMedium)
        Text("${event.at.format(dateFormat)}, ${event.at.format(timeFormat)}")
        if (event.entry.merchant.isNotEmpty()) Text(event.entry.merchant)
        if (event.entry.note.isNotEmpty()) Text(event.entry.note)

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (details is InstallmentPurchase) {
                    val plan = details.plan
                    Text("${book.chargesOf(eventId).size} of ${plan.months} months charged to ${book.nameOf(plan.source)}")
                    Text("Starts ${plan.firstMonth.label()}, ${formatRupiah(plan.monthly)} a month")
                }
                book.postingsOf(event).forEach { (bucket, change) ->
                    AmountRow(book.nameOf(bucket), (if (change > 0) "+" else "") + formatRupiah(change))
                }
            }
        }

        val editor = when (details) {
            is Purchase, is SendAway, is Income, is Transfer, is CardPurchase, is InstallmentPurchase, is CardPayment ->
                Screen.EditEntry(eventId)
            is Split -> Screen.SplitIncome(splitId = eventId)
            is Cover -> Screen.CoverBudget(details.budgetId, eventId)
            is OpeningBalance, is OpeningCardDebt, is InstallmentCharge, is Refund, is AccountAdjustment, is ReserveAdjustment ->
                Screen.EditAmount(eventId)
            is InstallmentRefund -> null
        }
        if (editor != null) {
            Button(onClick = { navigator.open(editor) }, Modifier.fillMaxWidth()) {
                Text(if (details is CardPurchase) "Edit or change to installments" else "Edit")
            }
        }
        when (details) {
            is Purchase, is SendAway, is CardPurchase ->
                OutlinedButton(onClick = { navigator.open(Screen.AddRefund(eventId)) }, Modifier.fillMaxWidth()) { Text("Add refund") }
            is InstallmentPurchase -> if (book.upcomingInstallments().any { it.purchaseId == eventId } || book.chargesOf(eventId).isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        actions.change("Installments cancelled and refunded") {
                            val today = LocalDate.now()
                            it.add(Entry(timeFor(today), InstallmentRefund(eventId), event.entry.merchant), today)
                        }
                    },
                    Modifier.fillMaxWidth(),
                ) { Text("Refund and cancel installments") }
            }
            else -> {}
        }
        TextButton(onClick = { deleting = true }, Modifier.fillMaxWidth()) { Text("Delete") }
    }
    if (deleting) {
        // Deleting some entries takes others with them, so say exactly what will go.
        val also = remember(book) {
            try {
                book.events.size - book.delete(eventId).events.size - 1
            } catch (_: MoneyException) {
                0 // Deleting will be refused, and the reason shown, when the user confirms.
            }
        }
        ConfirmDialog(
            "Delete this entry?",
            if (also > 0) "$also linked refunds or monthly charges will be deleted too. Balances will be recalculated."
            else "Balances will be recalculated.",
            "Delete",
            onConfirm = { actions.change("Deleted", onSaved = { navigator.back() }) { it.delete(eventId) } },
            onDismiss = { deleting = false },
        )
    }
}

/** Edits the simple entries that have little more than an amount. */
@Composable
fun AmountScreen(eventId: Long) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val event = book.events[eventId] ?: return MissingEvent()
    val details = event.details
    var amount by rememberSaveable { mutableStateOf(book.amountOf(event).toString()) }
    var date by rememberSaveable { mutableStateOf(event.at.toLocalDate().toString()) }
    var note by rememberSaveable { mutableStateOf(event.entry.note) }
    var budget by rememberSaveable { mutableStateOf(((details as? InstallmentCharge)?.source as? InBudget)?.budgetId ?: 0L) }

    FormColumn {
        Text(typeName(details), style = MaterialTheme.typography.titleMedium)
        MoneyField(
            "Amount", amount, { amount = it },
            allowNegative = details is OpeningBalance || details is AccountAdjustment || details is ReserveAdjustment,
        )
        val source = if (budget == 0L) Unassigned else InBudget(budget)
        if (details is InstallmentCharge) {
            Choice("Budget", book.sourceOptions(source), source, { budget = (it as? InBudget)?.budgetId ?: 0L })
        }
        DateField(LocalDate.parse(date)) { date = it.toString() }
        OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Note (optional)") })
        Button(onClick = {
            val value = amount.toAmount()
            val changed = when (details) {
                is OpeningBalance -> details.copy(amount = value)
                is OpeningCardDebt -> details.copy(amount = value)
                is InstallmentCharge -> details.copy(amount = value, source = source)
                is Refund -> details.copy(amount = value)
                is AccountAdjustment -> details.copy(change = value)
                is ReserveAdjustment -> details.copy(change = value)
                else -> return@Button
            }
            actions.change("Updated", onSaved = { navigator.back() }) {
                val entry = event.entry.copy(at = timeFor(LocalDate.parse(date), event.at), details = changed, note = note.trim())
                it.edit(eventId, entry, LocalDate.now())
            }
        }, Modifier.fillMaxWidth()) { Text("Save") }
    }
}

@Composable
fun RefundScreen(originalId: Long) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val original = book.events[originalId] ?: return MissingEvent()
    val refunded = book.events.values.sumOf { (it.details as? Refund)?.takeIf { r -> r.originalId == originalId }?.amount ?: 0 }
    val left = book.amountOf(original) - refunded
    val paidFrom = when (val d = original.details) {
        is Purchase -> d.accountId
        is SendAway -> d.accountId
        else -> null
    }
    var amount by rememberSaveable { mutableStateOf(left.toString()) }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var account by rememberSaveable { mutableStateOf(paidFrom) }

    FormColumn {
        Text("Refund for ${original.entry.merchant.ifEmpty { typeName(original.details) }}", style = MaterialTheme.typography.titleMedium)
        Text("Up to ${formatRupiah(left)}. The money goes back to the budget it came from.")
        MoneyField("Amount", amount, { amount = it }, isError = amount.toAmount() > left)
        if (paidFrom != null) Choice("Received in", book.accountOptions(account), account, { account = it })
        DateField(LocalDate.parse(date)) { date = it.toString() }
        Button(onClick = {
            actions.change("Refund saved", onSaved = { navigator.back() }) {
                val details = Refund(originalId, amount.toAmount(), account.takeIf { it != paidFrom })
                it.add(Entry(timeFor(LocalDate.parse(date)), details, original.entry.merchant), LocalDate.now())
            }
        }, Modifier.fillMaxWidth(), enabled = amount.toAmount() in 1..left) { Text("Save") }
    }
}
