package com.harambee.tracker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harambee.tracker.core.FundraiserTemplates
import com.harambee.tracker.core.Money
import com.harambee.tracker.core.OutgoingParser
import com.harambee.tracker.data.Expense
import com.harambee.tracker.data.ExpenseKind
import com.harambee.tracker.data.HarambeeRepository
import com.harambee.tracker.data.Status
import kotlinx.coroutines.launch

/** Money out of a Harambee and the cash still in hand. */
@Composable
fun ExpensesScreen(campaignId: Long, onBack: () -> Unit, onAdd: () -> Unit, onOpen: (Long) -> Unit) {
    val repository = appContainer().repository
    val campaign by repository.campaign(campaignId).collectAsStateWithLifecycle(null)
    val rows by repository.contributions(campaignId).collectAsStateWithLifecycle(emptyList())
    val expenses by repository.expenses(campaignId).collectAsStateWithLifecycle(emptyList())
    val received = rows.filter { it.contribution.status == Status.COUNTED }.sumOf { it.contribution.amountCents }
    val spending = CampaignData.spending(expenses)

    Scaffold(
        topBar = { BackTopBar("Money out" + (campaign?.let { " · ${it.name}" } ?: ""), onBack) },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = onAdd, icon = { Icon(Icons.Default.Add, null) }, text = { Text("Add money out") }) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LabelValue("Received", Money.formatKes(received))
                        LabelValue("Spent", Money.formatKes(spending.spentCents))
                        if (spending.handedOverCents > 0) LabelValue("Handed over", Money.formatKes(spending.handedOverCents))
                        if (spending.chargesCents > 0) LabelValue("M-Pesa charges", Money.formatKes(spending.chargesCents))
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        Row {
                            Text("Cash in hand", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Text(Money.formatKes(spending.balance(received)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                        if (spending.balance(received) < 0) {
                            Text("More has gone out than came in — check the entries.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (spending.byCategory.size > 1) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("By category", style = MaterialTheme.typography.titleSmall)
                            spending.byCategory.forEach { (k, v) -> LabelValue(k, Money.formatKes(v)) }
                        }
                    }
                }
            }
            item {
                Text(
                    "Shown in WhatsApp updates and the final report as Spent / Handed over / Cash in hand (turn off on the update screen).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expenses.isEmpty()) item { Text("Nothing recorded yet. Add hospital bills, transport, money handed to the family, and M-Pesa charges.", Modifier.padding(top = 16.dp)) }
            items(expenses, key = { it.id }) { e ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(e.id) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            (when (e.kind) { ExpenseKind.HANDOVER -> "🤝 "; ExpenseKind.FEE -> "📲 "; else -> "🧾 " }) +
                                e.category.ifBlank { ExpenseKind.label(e.kind) } + (if (e.photoPath != null) " 📎" else "") + (if (e.voicePath != null) " 🎙" else ""),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            listOfNotNull(e.paidTo.ifBlank { null }, e.description.ifBlank { null }, e.mpesaCode, Formats.date(e.paidAt)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(Money.format(e.amountCents), style = MaterialTheme.typography.titleMedium)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun ExpenseEditScreen(campaignId: Long, expenseId: Long?, prefillSms: String, onBack: () -> Unit) {
    val repository = appContainer().repository
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val campaign by repository.campaign(campaignId).collectAsStateWithLifecycle(null)
    var loaded by remember { mutableStateOf<Expense?>(null) }
    var kind by remember { mutableStateOf(ExpenseKind.EXPENSE) }
    var category by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var paidTo by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var paidAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var photo by remember { mutableStateOf<String?>(null) }
    var voice by remember { mutableStateOf<String?>(null) }
    var sms by remember { mutableStateOf(prefillSms) }
    var feeCents by remember { mutableLongStateOf(0L) }
    var recordFee by remember { mutableStateOf(true) }
    var reason by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(expenseId) {
        if (expenseId != null) repository.getExpense(expenseId)?.let { e ->
            loaded = e; kind = e.kind; category = e.category; amount = Money.format(e.amountCents); paidTo = e.paidTo
            code = e.mpesaCode.orEmpty(); description = e.description; paidAt = e.paidAt; photo = e.photoPath; voice = e.voicePath
        }
    }
    // A pasted (or notified) M-Pesa "sent / paid" message fills the form.
    LaunchedEffect(sms) {
        OutgoingParser.parse(sms)?.let { p ->
            amount = Money.format(p.amountCents)
            paidTo = p.recipient + (p.account?.let { " (acc $it)" } ?: "")
            code = p.code
            p.time?.let { paidAt = it }
            feeCents = p.costCents
            if (kind == ExpenseKind.FEE) kind = ExpenseKind.EXPENSE
        }
    }
    val categories = FundraiserTemplates.byId(campaign?.template)?.expenseCategories ?: FundraiserTemplates.defaultCategories

    Scaffold(topBar = { BackTopBar(if (expenseId == null) "Add money out" else "Money out", onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ExpenseKind.EXPENSE to "Expense", ExpenseKind.HANDOVER to "Handed over (e.g. to family)", ExpenseKind.FEE to "M-Pesa charge").forEach { (k, label) ->
                    FilterChip(kind == k, { kind = k }, label = { Text(label) })
                }
            }
            if (expenseId == null) {
                OutlinedTextField(
                    sms, { sms = it },
                    label = { Text("Paste the M-Pesa message (optional)") },
                    supportingText = { Text("\"…Confirmed. Ksh5,000.00 sent to / paid to…\" fills in the details") },
                    minLines = 2, modifier = Modifier.fillMaxWidth(),
                )
            }
            if (kind == ExpenseKind.EXPENSE) {
                Text("Category", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.forEach { c -> FilterChip(category == c, { category = c }, label = { Text(c) }) }
                }
            }
            OutlinedTextField(
                amount, { amount = it }, label = { Text("Amount (KES) *") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(paidTo, { paidTo = it }, label = { Text(if (kind == ExpenseKind.HANDOVER) "Handed to" else "Paid to") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(code, { code = it.uppercase() }, label = { Text("M-Pesa code (optional)") }, supportingText = { Text("Stops the same payment being recorded twice") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
            Text("Date: ${Formats.dateTime(paidAt)}", style = MaterialTheme.typography.bodySmall)
            if (feeCents > 0 && expenseId == null && kind != ExpenseKind.FEE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(recordFee, { recordFee = it })
                    Text("Also record the M-Pesa charge of ${Money.formatKes(feeCents)}")
                }
            }
            AttachmentsEditor(photo, voice, { photo = it }, { voice = it })
            if (loaded != null) {
                OutlinedTextField(reason, { reason = it }, label = { Text("Reason for change (kept in history)") }, modifier = Modifier.fillMaxWidth())
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    val cents = Money.parseToCents(amount)
                    when {
                        cents == null || cents <= 0 -> error = "Enter the amount"
                        loaded != null && cents != loaded!!.amountCents && reason.isBlank() -> error = "Give a reason for changing the amount"
                        else -> scope.launch {
                            val e = (loaded ?: Expense(campaignId = campaignId, amountCents = cents, paidAt = paidAt)).copy(
                                kind = kind,
                                category = when (kind) { ExpenseKind.FEE -> "M-Pesa charges"; ExpenseKind.HANDOVER -> "Handed over"; else -> category },
                                amountCents = cents, paidTo = paidTo.trim(), mpesaCode = code.trim().ifBlank { null }, description = description.trim(),
                                paidAt = paidAt, photoPath = photo, voicePath = voice,
                            )
                            when (repository.saveExpense(e, reason)) {
                                is HarambeeRepository.ExpenseResult.Saved -> {
                                    if (loaded == null && recordFee && feeCents > 0 && kind != ExpenseKind.FEE) {
                                        repository.saveExpense(
                                            Expense(
                                                campaignId = campaignId, kind = ExpenseKind.FEE, category = "M-Pesa charges",
                                                description = "Charge for ${e.mpesaCode ?: "payment"}", amountCents = feeCents, paidAt = paidAt, paidTo = "Safaricom",
                                            ),
                                        )
                                    }
                                    onBack()
                                }
                                HarambeeRepository.ExpenseResult.DuplicateCode -> error = "M-Pesa code ${e.mpesaCode} is already recorded"
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }
            if (loaded != null) {
                TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this entry?") },
            text = { Text(if (reason.isBlank()) "Tip: write a reason first; it's kept in the activity history." else "Reason: $reason") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        loaded?.let {
                            repository.deleteExpense(it, reason)
                            AttachmentFiles.delete(context, it.photoPath)
                            AttachmentFiles.delete(context, it.voicePath)
                        }
                        onBack()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
