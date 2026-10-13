package com.harambee.tracker.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harambee.tracker.data.isShareOwner
import kotlinx.coroutines.launch

/** Live sharing for one Harambee: team code for co-treasurers and the live public link. */
@Composable
fun SharingScreen(campaignId: Long, onBack: () -> Unit, onSettings: () -> Unit) {
    val container = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val campaign by container.repository.campaign(campaignId).collectAsStateWithLifecycle(null)
    val server by container.settings.shareServer.value.collectAsStateWithLifecycle()
    val state by container.sync.state.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmStop by remember { mutableStateOf(false) }
    val c = campaign ?: return

    fun run(block: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try { block() } catch (e: Exception) { error = e.message ?: "Something went wrong" } finally { busy = false }
        }
    }

    Scaffold(topBar = { BackTopBar("Live sharing", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!c.isShared) {
                Text("Share ${c.name} with the other treasurers", style = MaterialTheme.typography.titleMedium)
                Text(
                    "• Each treasurer's phone adds the M-Pesa payments it receives; everyone sees one list and one total.\n" +
                        "• A live public link shows progress to the group and updates by itself (names follow your privacy setting; no phone numbers).\n" +
                        "• Photos, voice notes and payments still waiting for review stay on each phone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (server.isBlank()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Needs a sharing server", style = MaterialTheme.typography.titleSmall)
                            Text("Set it up once on a free Cloudflare account (see server/README.md in the app's source), then enter its address in Settings.", style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = onSettings) { Text("Open Settings") }
                        }
                    }
                } else {
                    Button(enabled = !busy, onClick = { run { container.sync.startSharing(c.id) } }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (busy) "Starting…" else "Start live sharing")
                    }
                }
            } else {
                val code = container.sync.teamCode(c)
                val link = container.sync.publicLink(c)
                Text(if (c.isShareOwner) "You organise this shared Harambee" else "You're a co-treasurer of this shared Harambee", style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        state.running -> "Syncing…"
                        c.lastSyncAt != null && c.lastSyncAt > 0 -> "Last synced ${Formats.dateTime(c.lastSyncAt)}"
                        else -> "Not synced yet"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                (error ?: state.lastError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(enabled = !busy, onClick = { run { container.sync.syncCampaign(c.id) } }, modifier = Modifier.fillMaxWidth()) { Text("Sync now") }

                if (code != null) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Team code — for co-treasurers only", style = MaterialTheme.typography.titleSmall)
                            Text("Anyone with this code can add and change records. Send it privately.", style = MaterialTheme.typography.bodySmall)
                            SelectionContainer { Text(code, style = MaterialTheme.typography.bodySmall) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { Sharing.copy(context, code) }) { Text("Copy") }
                                OutlinedButton(onClick = {
                                    Sharing.toWhatsApp(context, "Join me as co-treasurer of \"${c.name}\" in Harambee Tracker: Home → ⋮ → Join a shared Harambee, then paste this code:\n\n$code")
                                }) { Text("Send on WhatsApp") }
                            }
                        }
                    }
                }
                if (link != null) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Live public page", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (c.isShareOwner) "Updates each time your phone syncs. Safe to post in the group." else "Kept up to date by the organiser's phone.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            SelectionContainer { Text(link, style = MaterialTheme.typography.bodySmall) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }) { Text("Open") }
                                OutlinedButton(onClick = { Sharing.toWhatsApp(context, "Follow ${c.name} live: $link") }) { Text("Share") }
                            }
                        }
                    }
                }
                TextButton(onClick = { confirmStop = true }) { Text("Stop sharing on this phone", color = MaterialTheme.colorScheme.error) }
            }
            error?.takeIf { !c.isShared }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Stop sharing?") },
            text = { Text("This phone keeps its copy of the records but stops sending and receiving changes. The rest of the team is not affected.") },
            confirmButton = { TextButton(onClick = { confirmStop = false; run { container.sync.stopSharing(c.id) } }) { Text("Stop") } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Cancel") } },
        )
    }
}

/** Co-treasurer: join a Harambee someone else shares. */
@Composable
fun JoinScreen(onBack: () -> Unit, onJoined: (Long) -> Unit) {
    val container = appContainer()
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Scaffold(topBar = { BackTopBar("Join a shared Harambee", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Paste the team code the organiser sent you. The Harambee and its records are added to this phone and kept in sync.")
            OutlinedTextField(code, { code = it; error = null }, label = { Text("Team code") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(enabled = code.isNotBlank() && !busy, onClick = {
                busy = true
                scope.launch {
                    try { onJoined(container.sync.join(code)) } catch (e: Exception) { error = e.message ?: "Couldn't join" } finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Joining…" else "Join") }
        }
    }
}
