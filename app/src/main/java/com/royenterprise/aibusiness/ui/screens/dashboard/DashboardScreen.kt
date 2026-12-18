package com.royenterprise.aibusiness.ui.screens.dashboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.royenterprise.aibusiness.ui.theme.DangerRed
import com.royenterprise.aibusiness.ui.theme.SuccessGreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    onNavigate: (String) -> Unit = {},
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("AI Business Command Center", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                state.activeWorkspace?.let { "Active workspace: ${it.name} (${it.type})" } ?: "No workspace selected",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            WorkspaceSwitcher(
                workspaces = state.workspaces,
                activeId = state.activeWorkspace?.id,
                onSelect = viewModel::switchWorkspace
            )
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Main Brain (Command Center)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Talk only to Main Brain. It will delegate to CRM, Product/Media Studio, Social/Growth, and Quality/Safety sub-brains.", style = MaterialTheme.typography.bodySmall)
                    state.brainMessages.takeLast(4).forEach { msg ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (msg.role == "user") MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                            )
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text(if (msg.role == "user") "You" else "Main Brain", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                Text(msg.text, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = state.brainInput,
                        onValueChange = viewModel::updateBrainInput,
                        label = { Text("Command (Bangla/English)") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                    Button(onClick = viewModel::sendBrainCommand, enabled = !state.brainIsThinking) {
                        Text(if (state.brainIsThinking) "Thinking..." else "Send to Main Brain")
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Sub-Brains Status & History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Main Brain monitors every sub-brain's last action, run time, and health.", style = MaterialTheme.typography.bodySmall)
                    val statuses = if (state.subBrainStatuses.isEmpty()) listOf(
                        "CRM & Due Reminder Sub-Brain" to "IDLE",
                        "Product & Media Studio Sub-Brain" to "IDLE",
                        "Social & Growth Sub-Brain" to "IDLE",
                        "Quality & Safety Guard Sub-Brain" to "IDLE"
                    ) else state.subBrainStatuses.map { it.subBrainName to it.status }
                    statuses.forEach { (name, status) ->
                        val detail = state.subBrainStatuses.firstOrNull { it.subBrainName == name }
                        Card {
                            Column(Modifier.padding(10.dp)) {
                                Text("$name — ${detail?.status ?: status}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                Text("Last action: ${detail?.lastAction?.ifBlank { "No action yet" } ?: "No action yet"}", style = MaterialTheme.typography.bodySmall)
                                Text("Last run: ${detail?.lastRunAt?.takeIf { it > 0 }?.let { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(it)) } ?: "Never"}", style = MaterialTheme.typography.bodySmall)
                                if (!detail?.lastError.isNullOrBlank()) Text("Error: ${detail?.lastError}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (state.brainHistory.isNotEmpty()) {
                        Text("Recent Main Brain Decisions", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                        state.brainHistory.take(5).forEach { event ->
                            Text("• ${event.userCommand.take(60)} → ${event.delegatedSubBrains} (${event.status})", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Morning Briefing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(state.briefing, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = viewModel::runDailySchedulerNow) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Run Now")
                        }
                        OutlinedButton(onClick = viewModel::scheduleDailyAutomation) {
                            Icon(Icons.Default.Schedule, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Schedule Daily")
                        }
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                StatCard("Outstanding", "৳${formatAmount(state.outstandingTotal)}", "${state.outstandingCount} customers", Modifier.weight(1f), DangerRed)
                StatCard("Products", "${state.productCount}", "In catalog", Modifier.weight(1f), MaterialTheme.colorScheme.primary)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                StatCard("Pending Posts", "${state.pendingPosts}", "Need review/schedule", Modifier.weight(1f), MaterialTheme.colorScheme.tertiary)
                StatCard("Workspaces", "${state.workspaces.size}", "Profiles configured", Modifier.weight(1f), SuccessGreen)
            }
        }

        item {
            Text("Top Due Follow-ups", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        if (state.topDues.isEmpty()) {
            item { Text("No outstanding dues. Sync your Google Sheet in CRM & Dues.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(state.topDues, key = { it.id }) { due ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(due.customerName, fontWeight = FontWeight.SemiBold)
                            Text(due.workDescription.ifBlank { "No description" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Due: ${due.dueDate.ifBlank { "N/A" }} • ${due.status}", style = MaterialTheme.typography.bodySmall)
                        }
                        Text("৳${formatAmount(due.remainingAmount)}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        item {
            Text("Scheduled / Pending Content", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        if (state.recentPosts.isEmpty()) {
            item { Text("No scheduled posts yet. Use Products & Studio or Social & Auto.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(state.recentPosts, key = { it.id }) { post ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(post.title.ifBlank { post.platform }, fontWeight = FontWeight.SemiBold)
                        Text("${post.platform} • ${post.status}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun WorkspaceSwitcher(
    workspaces: List<com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity>,
    activeId: Long?,
    onSelect: (Long) -> Unit
) {
    if (workspaces.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val activeName = workspaces.firstOrNull { it.id == activeId }?.name ?: "Select workspace"
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            OutlinedButton(onClick = { expanded = true }) {
                Text("Workspace: $activeName")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                workspaces.forEach { ws ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(ws.name)
                                Text(
                                    "${if (ws.id == activeId) "Active now" else "Background"} • ${ws.lastBackgroundStatus}" +
                                        (if (ws.lastBackgroundRunAt > 0) " • ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(ws.lastBackgroundRunAt))}" else ""),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelect(ws.id)
                        }
                    )
                }
            }
        }
        workspaces.forEach { ws ->
            val isActive = ws.id == activeId
            Text(
                text = "${ws.name}: ${if (isActive) "Active (foreground)" else "Background"} • ${ws.lastBackgroundStatus}" +
                    (if (ws.lastBackgroundRunAt > 0) " • last ${java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(ws.lastBackgroundRunAt))}" else " • never run") +
                    (if (ws.lastBackgroundSummary.isNotBlank()) " • ${ws.lastBackgroundSummary.take(60)}" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StatCard(title: String, value: String, subtitle: String, modifier: Modifier = Modifier, accent: androidx.compose.ui.graphics.Color) {
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = accent)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatAmount(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else String.format("%.2f", value)
