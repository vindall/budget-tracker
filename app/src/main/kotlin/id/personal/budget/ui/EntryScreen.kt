package id.personal.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.personal.budget.core.money.*
import kotlinx.serialization.json.Json
import java.time.LocalDate

private val formSaver = Saver<androidx.compose.runtime.MutableState<EntryForm>, String>(
    save = { Json.encodeToString(EntryForm.serializer(), it.value) },
    restore = { mutableStateOf(Json.decodeFromString(EntryForm.serializer(), it)) },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryScreen(eventId: Long?) {
    val book = LocalBook.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val original = eventId?.let { book.events[it] ?: return MissingEvent() }
    var form by rememberSaveable(saver = formSaver) {
        mutableStateOf(original?.let { EntryForm.from(it.entry) } ?: EntryForm())
    }

    fun save() {
        val entry = try {
            form.toEntry(book, original?.entry)
        } catch (e: FormException) {
            return actions.show(e.message!!)
        }
        val today = LocalDate.now()
        actions.change(
            if (original == null) "Saved" else "Updated",
            onSaved = { change ->
                val overspent = change.newlyOverspent.firstOrNull()
                val isNew = original == null
                when {
                    isNew && entry.details is Income ->
                        navigator.replace(Screen.SplitIncome(incomeId = (change.after.events.keys - change.before.events.keys).first()))
                    overspent != null -> navigator.replace(Screen.CoverBudget(overspent.id))
                    else -> navigator.back()
                }
            },
        ) { if (original == null) it.add(entry, today) else it.edit(original.id, entry, today) }
    }

    FormColumn {
        // An existing entry keeps its kind, except that card purchases can switch to and from installments.
        if (original == null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Kind.entries.forEach { kind ->
                    FilterChip(form.kind == kind, { form = form.copy(kind = kind) }, { Text(kind.label) })
                }
            }
        }
        MoneyField(if (form.installment && form.kind == Kind.CARD) "Total price" else "Amount", form.amount, { form = form.copy(amount = it) })

        when (form.kind) {
            Kind.SPEND, Kind.INCOME, Kind.BILL -> Choice(
                if (form.kind == Kind.INCOME) "Into account" else "From account",
                book.accountOptions(form.account), form.account,
                { id ->
                    val usual = if (form.kind == Kind.SPEND && form.budget == null) book.usualBudget(id)?.id else form.budget
                    form = form.copy(account = id, budget = usual)
                },
            )
            Kind.TRANSFER -> {
                Choice("From account", book.accountOptions(form.account), form.account, { form = form.copy(account = it) })
                Choice("To account", book.accountOptions(form.toAccount), form.toAccount, { form = form.copy(toAccount = it) })
            }
            Kind.CARD -> {}
        }
        if (form.kind == Kind.SPEND || form.kind == Kind.CARD) {
            Choice("Budget", book.sourceOptions(form.source), form.source, { form = form.with(it) })
            BudgetPreview(book, form, original)
        }
        if (form.kind == Kind.INCOME) {
            Choice(
                "Kind of income", IncomeType.entries.map { it to it.label() }, form.incomeType,
                { form = form.copy(incomeType = it) },
            )
        }
        if (form.kind == Kind.CARD) InstallmentFields(form) { form = it }

        DateField(form.day) { form = form.copy(date = it.toString()) }
        if (form.kind != Kind.TRANSFER && form.kind != Kind.BILL) {
            OutlinedTextField(
                form.merchant, { form = form.copy(merchant = it) }, Modifier.fillMaxWidth(),
                label = { Text(if (form.kind == Kind.INCOME) "From (optional)" else "Shop or person (optional)") },
                singleLine = true,
            )
        }
        OutlinedTextField(
            form.note, { form = form.copy(note = it) }, Modifier.fillMaxWidth(), label = { Text("Note (optional)") },
        )
        Button(onClick = ::save, Modifier.fillMaxWidth()) { Text("Save") }
    }
}

fun IncomeType.label() = when (this) {
    IncomeType.PAYCHECK -> "Paycheck"
    IncomeType.BONUS -> "Bonus"
    IncomeType.ALLOWANCE -> "Allowance"
    IncomeType.OTHER -> "Something else"
}

/** Says what will be left, before saving. */
@Composable
private fun BudgetPreview(book: Book, form: EntryForm, original: Event?) {
    val source = form.source ?: return
    val now = book.balance(source)
    if (original != null || form.amount.isEmpty() || form.installment && form.kind == Kind.CARD) {
        Text("${formatRupiah(now)} left now")
        return
    }
    val after = now - form.amount.toAmount()
    Text(
        "${formatRupiah(now)} left now, ${formatRupiah(after)} after this",
        color = if (after < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstallmentFields(form: EntryForm, onChange: (EntryForm) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!form.installment, { onChange(form.copy(installment = false)) }, { Text("Regular") })
        FilterChip(form.installment, { onChange(form.copy(installment = true)) }, { Text("Installment") })
    }
    if (!form.installment) return
    OutlinedTextField(
        form.months, { typed -> onChange(form.copy(months = typed.filter { it in '0'..'9' }.take(3))) }, Modifier.fillMaxWidth(),
        label = { Text("Number of months") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    MoneyField("Total fees and interest (optional)", form.fee, { onChange(form.copy(fee = it)) })
    val plan = form.plan()
    MoneyField(
        "Monthly amount", form.monthly, { onChange(form.copy(monthly = it)) },
        supporting = "Leave empty to divide evenly",
    )
    val start = form.dueMonth
    Choice(
        "First month on the card statement",
        (-1L..3L).map { CardDates().statementMonth(form.day).plusMonths(it) }.plus(start).distinct().sorted().map { it to it.label() },
        start, { onChange(form.copy(firstMonth = it.toString())) },
    )
    if (plan != null && plan.payable > 0 && plan.monthly in 1..plan.payable) {
        val last = plan.amount(plan.months)
        Text(
            if (last == plan.monthly || plan.months == 1) "${plan.months} × ${formatRupiah(plan.monthly)}"
            else "${plan.months - 1} × ${formatRupiah(plan.monthly)}, then ${formatRupiah(last)} in ${plan.month(plan.months).label()}",
        )
    }
}

@Composable
fun MissingEvent() = FormColumn { Text("This entry no longer exists.") }
