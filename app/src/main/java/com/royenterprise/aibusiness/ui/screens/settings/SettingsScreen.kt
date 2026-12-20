package com.royenterprise.aibusiness.ui.screens.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.security.ApiKeyVault

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel(), onBack: (() -> Unit)? = null) {
    val state by viewModel.state.collectAsState()
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Settings / Vault", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("API vault, workspaces, sheets, brain rules, safety controls, and logs.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (onBack != null) TextButton(onClick = onBack) { Text("Close") }
            }
        }

        if (state.message.isNotBlank()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text(state.message, modifier = Modifier.padding(12.dp))
                }
            }
        }

        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Grant contacts, calendar, notifications, and media access for full functionality.", style = MaterialTheme.typography.bodySmall)
                    Button(onClick = {
                        val perms = mutableListOf(
                            Manifest.permission.READ_CONTACTS,
                            Manifest.permission.WRITE_CONTACTS,
                            Manifest.permission.READ_CALENDAR,
                            Manifest.permission.WRITE_CALENDAR,
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            perms += Manifest.permission.POST_NOTIFICATIONS
                            perms += Manifest.permission.READ_MEDIA_IMAGES
                        } else {
                            perms += Manifest.permission.READ_EXTERNAL_STORAGE
                        }
                        permissionLauncher.launch(perms.toTypedArray())
                    }) { Text("Grant Permissions") }
                }
            }
        }

        item { Text("API Key Vault (BYOK)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.providerSummaries.forEach { (name, status) ->
                        Text("$name: $status", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item { ApiKeyEditor(vaultSummaries = state.providerSummaries, onSave = viewModel::saveApiKey, onClear = viewModel::clearApiKey) }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Workspaces", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = viewModel::createNewWorkspace) { Text("Add Workspace") }
            }
        }
        items(state.workspaces, key = { it.id }) { ws ->
            WorkspaceEditor(
                workspace = ws,
                isActive = state.activeWorkspace?.id == ws.id,
                onSave = viewModel::saveWorkspace,
                onActivate = { viewModel.setActiveWorkspace(ws.id) },
                onDelete = { viewModel.deleteWorkspace(ws) }
            )
        }

        item { Text("Audit / Activity Log (Active Workspace)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        if (state.logs.isEmpty()) {
            item { Text("No logs yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(state.logs.take(30), key = { it.id }) { log ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Text("${log.type} • ${log.status}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                        Text(log.message, style = MaterialTheme.typography.bodySmall)
                        Text(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(log.createdAt)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun ApiKeyEditor(
    vaultSummaries: Map<String, String>,
    onSave: (ApiKeyVault.Provider, String, String, String, Map<String, String>) -> Unit,
    onClear: (ApiKeyVault.Provider) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(ApiKeyVault.Provider.GEMINI) }
    var key by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf(selected.defaultBaseUrl) }
    var model by remember { mutableStateOf("") }
    var extraVoiceId by remember { mutableStateOf("") }

    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Configure provider keys", fontWeight = FontWeight.SemiBold)
            Text("Supports LLM/Vision (Gemini/OpenAI/Custom), Image, Video, ElevenLabs voice, Sheets token/webhook, and WhatsApp bridge.", style = MaterialTheme.typography.bodySmall)
            Box {
                OutlinedButton(onClick = { expanded = true }) { Text(selected.displayName) }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    ApiKeyVault.Provider.entries.forEach { provider ->
                        DropdownMenuItem(text = { Text(provider.displayName) }, onClick = {
                            selected = provider
                            baseUrl = provider.defaultBaseUrl
                            expanded = false
                        })
                    }
                }
            }
            Text("Status: ${vaultSummaries[selected.displayName] ?: "Not configured"}", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(key, { key = it }, label = { Text("API key / token") }, modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Base URL (optional)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(model, { model = it }, label = { Text("Model (optional)") }, modifier = Modifier.fillMaxWidth())
            if (selected == ApiKeyVault.Provider.ELEVENLABS) {
                OutlinedTextField(extraVoiceId, { extraVoiceId = it }, label = { Text("Voice ID (optional)") }, modifier = Modifier.fillMaxWidth())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val extra = if (selected == ApiKeyVault.Provider.ELEVENLABS && extraVoiceId.isNotBlank()) mapOf("voiceId" to extraVoiceId.trim()) else emptyMap()
                    onSave(selected, key, baseUrl, model, extra)
                    key = ""
                }) { Text("Save") }
                OutlinedButton(onClick = { onClear(selected) }) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun WorkspaceEditor(
    workspace: WorkspaceEntity,
    isActive: Boolean,
    onSave: (WorkspaceEntity) -> Unit,
    onActivate: () -> Unit,
    onDelete: () -> Unit
) {
    var name by remember(workspace.id) { mutableStateOf(workspace.name) }
    var sheetUrl by remember(workspace.id) { mutableStateOf(workspace.googleSheetUrl.ifBlank { workspace.googleSheetId }) }
    var brainRules by remember(workspace.id) { mutableStateOf(workspace.brandIdentity.ifBlank { workspace.writingStyleRules }) }
    var approval by remember(workspace.id) { mutableStateOf(workspace.approvalBeforeSendEnabled) }
    var bgAutomation by remember(workspace.id) { mutableStateOf(workspace.backgroundAutomationEnabled) }
    var showAdvanced by remember(workspace.id) { mutableStateOf(false) }

    // advanced (optional)
    var dueTab by remember(workspace.id) { mutableStateOf(workspace.dueLedgerTab) }
    var productTab by remember(workspace.id) { mutableStateOf(workspace.productCatalogTab) }
    var webhook by remember(workspace.id) { mutableStateOf(workspace.appsScriptWebhookUrl) }
    var token by remember(workspace.id) { mutableStateOf(workspace.googleAccessToken) }
    var whatsappBridge by remember(workspace.id) { mutableStateOf(workspace.whatsappBridgeUrl) }
    var targetAudience by remember(workspace.id) { mutableStateOf(workspace.targetAudience) }
    var keyOffers by remember(workspace.id) { mutableStateOf(workspace.keyProductsAndOffers) }
    var allowedTopics by remember(workspace.id) { mutableStateOf(workspace.allowedTopics) }
    var forbiddenTopics by remember(workspace.id) { mutableStateOf(workspace.forbiddenTopics) }
    var competitorNotes by remember(workspace.id) { mutableStateOf(workspace.competitorNotes) }
    var dailyCap by remember(workspace.id) { mutableStateOf(workspace.dailyMessageCap.toString()) }
    var autoPost by remember(workspace.id) { mutableStateOf(workspace.autoPostEnabled) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(if (isActive) "${workspace.name} (Active)" else workspace.name, fontWeight = FontWeight.SemiBold)
                if (!isActive) TextButton(onClick = onActivate) { Text("Set Active") }
            }
            OutlinedTextField(name, { name = it }, label = { Text("Workspace Name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(sheetUrl, { sheetUrl = it }, label = { Text("Google Sheet URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(brainRules, { brainRules = it }, label = { Text("Brand / Memory Rules (short)") }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = approval, onCheckedChange = { approval = it })
                Text("Approval before send")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = bgAutomation, onCheckedChange = { bgAutomation = it })
                Text("Background run")
            }

            TextButton(onClick = { showAdvanced = !showAdvanced }) {
                Text(if (showAdvanced) "Hide Advanced (Optional)" else "Advanced (Optional)")
            }
            if (showAdvanced) {
                OutlinedTextField(dueTab, { dueTab = it }, label = { Text("Due Ledger tab name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(productTab, { productTab = it }, label = { Text("Product Catalog tab name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(webhook, { webhook = it }, label = { Text("Apps Script webhook URL (fallback)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(token, { token = it }, label = { Text("Google Sheets OAuth access token (optional)") }, modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(whatsappBridge, { whatsappBridge = it }, label = { Text("WhatsApp bridge URL (optional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(dailyCap, { dailyCap = it.filter(Char::isDigit) }, label = { Text("Daily WhatsApp message cap") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(targetAudience, { targetAudience = it }, label = { Text("Target audience (optional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(keyOffers, { keyOffers = it }, label = { Text("Key products/offers (optional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(allowedTopics, { allowedTopics = it }, label = { Text("Allowed topics/claims (optional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(forbiddenTopics, { forbiddenTopics = it }, label = { Text("Forbidden topics/claims (optional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(competitorNotes, { competitorNotes = it }, label = { Text("Competitor notes (optional)") }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autoPost, onCheckedChange = { autoPost = it })
                    Text("Auto-post (when approval off)")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    onSave(
                        workspace.copy(
                            name = name.trim(),
                            googleSheetUrl = sheetUrl.trim(),
                            googleSheetId = extractSheetId(sheetUrl.trim()).ifBlank { workspace.googleSheetId },
                            dueLedgerTab = dueTab.trim().ifBlank { "Due Ledger" },
                            productCatalogTab = productTab.trim().ifBlank { "Product Catalog" },
                            appsScriptWebhookUrl = webhook.trim(),
                            googleAccessToken = token.trim(),
                            whatsappBridgeUrl = whatsappBridge.trim(),
                            brandIdentity = brainRules.trim(),
                            writingStyleRules = brainRules.trim(),
                            allowedTopics = allowedTopics.trim(),
                            forbiddenTopics = forbiddenTopics.trim(),
                            targetAudience = targetAudience.trim(),
                            keyProductsAndOffers = keyOffers.trim(),
                            competitorNotes = competitorNotes.trim(),
                            approvalBeforeSendEnabled = approval,
                            autoPostEnabled = autoPost,
                            backgroundAutomationEnabled = bgAutomation,
                            dailyMessageCap = dailyCap.toIntOrNull() ?: 30
                        )
                    )
                }) { Text("Save Workspace") }
                OutlinedButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

private fun extractSheetId(url: String): String {
    val marker = "/spreadsheets/d/"
    if (!url.contains(marker)) return url.trim()
    return url.substringAfter(marker).substringBefore("/").trim()
}
