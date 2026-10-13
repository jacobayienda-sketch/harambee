package com.harambee.tracker.ui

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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harambee.tracker.core.Dues
import com.harambee.tracker.core.Money
import com.harambee.tracker.core.Templates
import com.harambee.tracker.data.Campaign
import com.harambee.tracker.data.ContributionRow
import com.harambee.tracker.data.Member

/** Regular dues: each member's expected total to date, what they've paid, and arrears or credit. */
@Composable
fun DuesStatus(
    c: Campaign,
    members: List<Member>,
    rows: List<ContributionRow>,
    payTo: String,
    reminderTemplate: String,
    onBack: () -> Unit,
    onManageMembers: () -> Unit,
) {
    val context = LocalContext.current
    var showBehind by remember { mutableStateOf(true) }
    val dues = c.expectedCents ?: 0L
    val period = c.duesPeriod ?: Dues.MONTHLY
    val due = Dues.periodsDue(c.startAt, System.currentTimeMillis(), period)
    val paid = memberPayments(members, rows)
    val status = members.associateWith { Dues.status(paid[it.id] ?: 0, dues, due) }
    val behind = members.filter { status.getValue(it).inArrears }.sortedBy { status.getValue(it).balanceCents }
    val upToDate = members.filter { !status.getValue(it).inArrears }
    val arrears = -behind.sumOf { status.getValue(it).balanceCents }

    Scaffold(topBar = { BackTopBar("Dues · ${c.memberGroup}", onBack) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Card(Modifier.fillMaxWidth().padding(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${Money.formatKes(dues)} per member each ${Dues.periodLabel(period)} · $due ${Dues.periodLabel(period)}${if (due == 1) "" else "s"} so far", style = MaterialTheme.typography.bodyMedium)
                        LabelValue("Members up to date", "${upToDate.size} of ${members.size}")
                        LabelValue("Expected to date", Money.formatKes(dues * due * members.size))
                        LabelValue("Collected from members", Money.formatKes(paid.values.sum()))
                        Row {
                            Text("Arrears", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Text(Money.formatKes(arrears), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(showBehind, { showBehind = true }, label = { Text("Behind (${behind.size})") })
                        FilterChip(!showBehind, { showBehind = false }, label = { Text("Up to date (${upToDate.size})") })
                    }
                    if (showBehind && behind.isNotEmpty()) {
                        Button(onClick = {
                            Sharing.toWhatsApp(
                                context,
                                Templates.pendingList("Dues outstanding — ${c.name}", behind.map { it.name to -status.getValue(it).balanceCents }, payTo),
                            )
                        }, modifier = Modifier.fillMaxWidth()) { Text("Share arrears list to the group") }
                    }
                    if (members.isEmpty()) Text("The group has no members yet.")
                    TextButton(onClick = onManageMembers) { Text("Edit members list") }
                }
            }
            items(if (showBehind) behind else upToDate, key = { it.id }) { m ->
                val s = status.getValue(m)
                val upTo = Dues.paidUpTo(c.startAt, s.paidCents, dues, period)
                if (showBehind) {
                    PersonRow(
                        m.name,
                        "Owes ${Money.formatKes(-s.balanceCents)}" + (upTo?.let { " · paid up to $it" } ?: " · nothing paid yet"),
                        "Remind",
                        { Sharing.messagePerson(context, m.phone, Templates.fill(reminderTemplate, m.name, -s.balanceCents, c.name, payTo)) },
                    )
                } else {
                    PersonRow(
                        m.name,
                        "Paid ${Money.formatKes(s.paidCents)}" + (upTo?.let { " · up to $it" } ?: "") + (if (s.balanceCents > 0) " · ${Money.formatKes(s.balanceCents)} ahead" else " ✅"),
                        null, {},
                    )
                }
            }
        }
    }
}
