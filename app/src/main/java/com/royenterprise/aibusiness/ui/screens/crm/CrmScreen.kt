package com.royenterprise.aibusiness.ui.screens.crm

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.royenterprise.aibusiness.data.local.db.entity.DueCustomerEntity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrmScreen(viewModel: CrmViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    var partialPayment by remember { mutableStateOf("") }

    if (state.showDuplicateDialog) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDuplicateDialog,
            title = { Text("Multiple contacts found") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Select the correct contact before sending a message.")
                    state.duplicateMatches.forEach { match ->
                        OutlinedCard(modifier = Modifier.fillMaxWidth().clickable { viewModel.confirmMatchedContact(match) }) {
                            Column(Modifier.padding(12.dp)) {
                                Text(match.displayName, fontWeight = FontWeight.SemiBold)
                                Text(match.phoneNumber, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::dismissDuplicateDialog) { Text("Cancel") } }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("CRM & Dues", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(state.workspace?.let { "Workspace: ${it.name} • Sheet tab: ${it.dueLedgerTab}" } ?: "No active workspace", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = viewModel::syncFromSheet, enabled = !state.isLoading) {
                    Text(if (state.isLoading) "Syncing..." else "Sync Sheet")
                }
                OutlinedButton(onClick = { state.selectedCustomer?.let { viewModel.matchContact(it) } }, enabled = state.selectedCustomer != null) {
                    Text("Match Contact")
                }
            }
        }

        if (state.message.isNotBlank()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text(state.message, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        item { Text("Due Customers", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        if (state.dues.isEmpty()) {
            item { Text("No due records yet. Configure the Sheet in Settings and tap Sync Sheet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(state.dues, key = { it.id }) { due ->
                DueRow(due = due, selected = state.selectedCustomer?.id == due.id, onClick = { viewModel.selectCustomer(due) })
            }
        }

        item {
            val selected = state.selectedCustomer
            if (selected != null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Reminder / Follow-up", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("${selected.customerName} • Due ৳${formatAmount(selected.remainingAmount)} • ${selected.status}")
                        Text("Phone: ${selected.matchedPhone.ifBlank { selected.phone.ifBlank { "Not matched" } }}", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = state.draftMessage,
                            onValueChange = viewModel::updateDraftMessage,
                            label = { Text("WhatsApp reminder message (Bengali/English)") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 4
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = partialPayment,
                                onValueChange = { partialPayment = it },
                                label = { Text("Partial payment") },
                                modifier = Modifier.weight(1f)
                            )
                            Button(onClick = { viewModel.applyPartialPayment(partialPayment); partialPayment = "" }, modifier = Modifier.align(Alignment.CenterVertically)) {
                                Text("Apply")
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val payload = viewModel.buildWhatsAppIntentMessage()
                                if (payload != null) {
                                    val (phone, msg) = payload
                                    val url = "https://wa.me/$phone?text=" + Uri.encode(msg)
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    context.startActivity(intent)
                                    viewModel.markReminderPrepared()
                                }
                            }) { Text("Send via WhatsApp") }

                            OutlinedButton(onClick = viewModel::createCalendarFollowUp) { Text("Calendar Follow-up") }
                        }
                        OutlinedButton(onClick = { viewModel.matchContact(selected) }) { Text("Re-match Contact") }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun DueRow(due: DueCustomerEntity, selected: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(due.customerName, fontWeight = FontWeight.SemiBold)
                Text(due.workDescription.ifBlank { "No description" }, style = MaterialTheme.typography.bodySmall)
                Text("Due: ${due.dueDate.ifBlank { "N/A" }} • Last reminder: ${due.lastReminderDate.ifBlank { "Never" }}", style = MaterialTheme.typography.bodySmall)
                if (due.matchedPhone.isNotBlank()) {
                    Text("Matched: ${due.matchedPhone}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("৳${formatAmount(due.remainingAmount)}", fontWeight = FontWeight.Bold)
                Text(due.status, style = MaterialTheme.typography.labelSmall)
                Text(reminderToneLabel(due.dueDate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

private fun reminderToneLabel(dueDate: String): String {
    if (dueDate.isBlank()) return "Gentle"
    val formats = listOf("yyyy-MM-dd", "dd/MM/yyyy", "MM/dd/yyyy", "dd-MM-yyyy")
    val due = formats.firstNotNullOfOrNull { fmt ->
        runCatching { java.text.SimpleDateFormat(fmt, java.util.Locale.US).apply { isLenient = false }.parse(dueDate.trim()) }.getOrNull()
    } ?: return "Gentle"
    val days = ((java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis - java.util.Calendar.getInstance().apply {
        time = due; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis) / (24 * 60 * 60 * 1000)).toInt()
    return when {
        days >= 7 -> "Urgent (${days}d)"
        days >= 1 -> "Firm (${days}d)"
        else -> "Gentle"
    }
}

private fun formatAmount(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else String.format("%.2f", value)
