package id.personal.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.personal.budget.core.money.*
import java.time.LocalDate
import java.time.YearMonth

/** One running installment as typed. Java-serializable so Android can save it. */
private data class RunningForm(
    val name: String = "",
    val monthly: String = "",
    val months: String = "",
    val next: String,
    val budget: Long? = null,
) : java.io.Serializable {
    val total get() = Math.multiplyExact(monthly.toAmount(), months.toLongOrNull() ?: 0)
    val complete get() = monthly.toAmount() > 0 && (months.toIntOrNull() ?: 0) in 1..120 && budget != null
}

/** First launch: records what is already in each account and owed on the card. */
@Composable
fun OpeningScreen(modifier: Modifier) {
    val actions = LocalActions.current
    val book = remember { defaultBook() } // Not saved until the user presses Start.
    var balances by rememberSaveable { mutableStateOf(HashMap<Long, String>()) }
    var card by rememberSaveable { mutableStateOf("") }
    var running by rememberSaveable { mutableStateOf(ArrayList<RunningForm>()) }

    val cash = balances.values.sumOf { it.toAmount() }
    val toCome = running.sumOf { it.total }
    val owed = card.toAmount() - toCome

    FormColumn(modifier) {
        Text("Enter what you have right now. You can rename or add accounts and budgets later in Settings.")
        book.activeAccounts().forEach { account ->
            MoneyField("${account.name} balance", balances[account.id].orEmpty(), { balances = HashMap(balances + (account.id to it)) })
        }

        Text("Credit card", style = MaterialTheme.typography.titleMedium)
        MoneyField(
            "Total unpaid card balance", card, { card = it },
            supporting = "Include installments still to come. Leave empty if none.",
        )
        Text("Running installments", style = MaterialTheme.typography.titleMedium)
        Text("Add each purchase you are still paying off monthly, counting only the months not yet on a statement.")
        running.forEachIndexed { index, item ->
            fun update(new: RunningForm) { running = ArrayList(running).also { it[index] = new } }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(item.name, { update(item.copy(name = it)) }, Modifier.fillMaxWidth(), label = { Text("What was it?") }, singleLine = true)
                    MoneyField("Monthly amount", item.monthly, { update(item.copy(monthly = it)) })
                    OutlinedTextField(
                        item.months, { typed -> update(item.copy(months = typed.filter { it in '0'..'9' }.take(3))) },
                        Modifier.fillMaxWidth(), label = { Text("Months left") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Choice(
                        "Next statement it will be on", (0L..2L).map { YearMonth.now().plusMonths(it) }.map { it.toString() to it.label() },
                        item.next, { update(item.copy(next = it)) },
                    )
                    Choice("Budget that pays for it", book.activeBudgets().map { it.id to it.name }, item.budget, { update(item.copy(budget = it)) })
                    TextButton(onClick = { running = ArrayList(running).also { it.removeAt(index) } }) { Text("Remove") }
                }
            }
        }
        OutlinedButton(onClick = {
            val next = CardDates().statementMonth(LocalDate.now()).toString()
            running = ArrayList(running + RunningForm(next = next))
        }) { Text("Add an installment") }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AmountRow("In your accounts", formatRupiah(cash))
                AmountRow("Set aside for the card", formatRupiah(owed.coerceAtLeast(0)))
                if (toCome > 0) AmountRow("Installments still to come", formatRupiah(toCome))
                AmountRow("Unassigned, for you to budget", formatRupiah(cash - owed.coerceAtLeast(0)), bold = true)
            }
        }
        if (owed < 0) ErrorText("The card balance must be at least ${formatRupiah(toCome)}, the installments still to come.")
        if (running.any { !it.complete }) ErrorText("Complete or remove each installment.")
        Button(
            onClick = {
                val plans = running.map { form ->
                    form.name.trim() to InstallmentPlan(
                        form.total, months = form.months.toInt(), firstMonth = YearMonth.parse(form.next), source = InBudget(form.budget!!),
                    )
                }
                val amounts = balances.mapValues { it.value.toAmount() }
                actions.change("Ready. Tap Unassigned to fill your budgets.", undoable = false) { current ->
                    if (current.accounts.isNotEmpty()) current
                    else book.copy(nextId = maxOf(book.nextId, current.nextId))
                        .open(timeFor(LocalDate.now()), amounts, card.toAmount(), plans)
                }
            },
            Modifier.fillMaxWidth(),
            enabled = owed >= 0 && running.all { it.complete },
        ) { Text("Start") }
    }
}
