package com.harambee.tracker.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.harambee.tracker.core.Money
import com.harambee.tracker.core.Reconciler
import com.harambee.tracker.core.Reconciliation
import com.harambee.tracker.core.StatementParser
import com.harambee.tracker.core.StatementRow
import com.harambee.tracker.data.Campaign
import com.harambee.tracker.data.Expense
import com.harambee.tracker.data.ExpenseKind
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Text of an M-Pesa statement PDF. Safaricom protects them with a password sent by SMS (often your ID number). */
object StatementPdf {
    class NeedsPassword : Exception()

    suspend fun text(context: Context, uri: Uri, password: String): String = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(context.applicationContext)
        val stream = context.contentResolver.openInputStream(uri) ?: error("Could not open the file")
        try {
            stream.use { input ->
                PDDocument.load(input, password).use { doc -> PDFTextStripper().apply { sortByPosition = true }.getText(doc) }
            }
        } catch (e: InvalidPasswordException) {
            throw NeedsPassword()
        }
    }
}

/** Import section: compare the app with Safaricom's own statement and fill any gaps. */
@Composable
fun StatementSection(campaign: Campaign?, onReview: () -> Unit) {
    val container = appContainer()
    val repository = container.repository
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf<Uri?>(null) }
    var askPassword by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf<List<StatementRow>>(emptyList()) }
    var result by remember { mutableStateOf<Reconciliation?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun read(target: Uri, pw: String) {
        val c = campaign ?: return
        busy = true
        error = null
        scope.launch {
            try {
                val parsed = StatementParser.parse(StatementPdf.text(context, target, pw))
                if (parsed.isEmpty()) {
                    error = "No M-Pesa transactions found in this file. Is it the full M-Pesa statement?"
                } else {
                    rows = parsed
                    val (all, countedSms) = repository.appCodes(c.id)
                    result = Reconciler.compare(parsed, c.startAt, c.endAt ?: System.currentTimeMillis(), all, countedSms)
                }
            } catch (e: StatementPdf.NeedsPassword) {
                askPassword = true
                if (pw.isNotEmpty()) error = "That password didn't open the statement"
            } catch (e: Exception) {
                error = e.message ?: "Couldn't read the statement"
            } finally {
                busy = false
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked != null) {
            uri = picked
            result = null
            message = null
            read(picked, "")
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("3. M-Pesa statement (PDF)", style = MaterialTheme.typography.titleMedium)
        Text(
            "Get your full statement from the M-PESA app or *334# → My Account → M-PESA Statement. The app checks it against its records for this " +
                "Harambee's dates: payments it missed (e.g. deleted SMS) can be added for review, and M-Pesa charges can be recorded.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(enabled = campaign != null && !busy, onClick = { pick.launch(arrayOf("application/pdf")) }, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "Reading statement…" else "Choose statement PDF")
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        val r = result
        if (r != null && campaign != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Statement vs app (${Formats.date(campaign.startAt)} → ${Formats.date(campaign.endAt ?: System.currentTimeMillis())})", style = MaterialTheme.typography.titleSmall)
                    LabelValue("Received on the statement", Money.formatKes(r.statementReceivedCents))
                    LabelValue("Already in the app", "${r.matched} payments")
                    LabelValue("Missing from the app", "${r.missing.size} payments (${Money.formatKes(r.missing.sumOf { it.amountCents })})")
                    if (r.missing.isNotEmpty()) {
                        Button(onClick = {
                            scope.launch {
                                val n = repository.addFromStatement(campaign.id, r.missing)
                                message = "$n payments added to Review — confirm the ones that are contributions."
                                val (all, countedSms) = repository.appCodes(campaign.id)
                                result = Reconciler.compare(rows, campaign.startAt, campaign.endAt ?: System.currentTimeMillis(), all, countedSms)
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Add ${r.missing.size} missing payments to Review") }
                        TextButton(onClick = onReview) { Text("Open Review") }
                    }
                    if (r.chargesCents > 0) {
                        LabelValue("M-Pesa charges in this period", Money.formatKes(r.chargesCents))
                        OutlinedButton(onClick = {
                            scope.launch {
                                repository.saveExpense(
                                    Expense(
                                        campaignId = campaign.id, kind = ExpenseKind.FEE, category = "M-Pesa charges",
                                        description = "Charges from the M-Pesa statement", amountCents = r.chargesCents,
                                        paidAt = System.currentTimeMillis(), paidTo = "Safaricom",
                                    ),
                                )
                                message = "Recorded ${Money.formatKes(r.chargesCents)} of M-Pesa charges under Money out."
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Record charges as money out") }
                        Text("Only if all charges in this period were for the Harambee (not personal use).", style = MaterialTheme.typography.bodySmall)
                    }
                    if (r.notOnStatement.isNotEmpty()) {
                        Text(
                            "⚠️ ${r.notOnStatement.size} M-Pesa code(s) counted in the app are not on this statement: ${r.notOnStatement.take(8).joinToString()}" +
                                (if (r.notOnStatement.size > 8) "…" else "") + ". They may be from another phone, outside the statement's dates, or not genuine — check them.",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        )
                    } else if (r.matched > 0) {
                        Text("✅ Every M-Pesa payment counted in the app is on the statement.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    if (askPassword) {
        AlertDialog(
            onDismissRequest = { askPassword = false },
            title = { Text("Statement password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Safaricom sends the password by SMS with the statement (often your ID number).")
                    OutlinedTextField(password, { password = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text("Password") })
                }
            },
            confirmButton = { TextButton(onClick = { askPassword = false; uri?.let { read(it, password) } }) { Text("Open") } },
            dismissButton = { TextButton(onClick = { askPassword = false }) { Text("Cancel") } },
        )
    }
}
